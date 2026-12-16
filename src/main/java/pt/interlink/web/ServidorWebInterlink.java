package pt.interlink.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executors;

/**
 * Servidor HTTP leve baseado em {@link HttpServer} nativo do JDK 21 (com Virtual Threads)
 * para servir a aplicação Vue.js e os endpoints REST de {@code COMP01} e {@code COMP06}
 * (tarefa 28), sem introduzir frameworks web pesadas na pipeline Apache Camel.
 */
public final class ServidorWebInterlink implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ServidorWebInterlink.class);
    private final java.util.concurrent.Semaphore comparacao = new java.util.concurrent.Semaphore(1);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpServer server;
    private final ServicoDemonstracaoWeb servico;
    private final Path pastaAssets;

    public ServidorWebInterlink(
            InetSocketAddress endereco,
            ServicoDemonstracaoWeb servico,
            Path pastaAssets
    ) throws IOException {
        this.servico = Objects.requireNonNull(servico, "servico é obrigatório");
        this.pastaAssets = Objects.requireNonNull(pastaAssets, "pastaAssets é obrigatória");

        this.server = HttpServer.create(endereco, 0);
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        this.server.createContext("/api/", this::tratarApi);
        this.server.createContext("/assets/", this::tratarAssetsDisco);
        this.server.createContext("/", this::tratarFrontendSpa);
    }

    public void iniciar() {
        server.start();
    }

    public int porta() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void tratarApi(HttpExchange exchange) throws IOException {
        adicionarCabecalhosCors(exchange);
        String metodo = exchange.getRequestMethod();
        if ("OPTIONS".equalsIgnoreCase(metodo)) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }

        URI uri = exchange.getRequestURI();
        String caminho = normalizarCaminho(uri.getPath());
        Map<String, String> query = parseQuery(uri.getRawQuery());

        try {
            if ("POST".equals(metodo) && "/api/gtfs/comparar".equals(caminho)) {
                if (!comparacao.tryAcquire()) {
                    responderErro(exchange, 409, "Já está a decorrer uma comparação de ZIP.");
                    return;
                }
                try {
                    int limite = 32 * 1024 * 1024;
                    byte[] zip = exchange.getRequestBody().readNBytes(limite + 1);
                    if (zip.length > limite) {
                        responderErro(exchange, 413, "O ZIP excede 32 MiB.");
                        return;
                    }
                    ObjectNode relatorio;
                    try {
                        relatorio = servico.analisarZip(zip);
                    } catch (IOException | IllegalArgumentException e) {
                        responderErro(exchange, 400, "Não foi possível ler o ZIP GTFS. Verifique a estrutura e os limites.");
                        return;
                    }
                    responderJson(exchange, 200, relatorio);
                } finally {
                    comparacao.release();
                }
                return;
            }
            if ("GET".equals(metodo) && "/api/gtfs".equals(caminho)) {
                responderJson(exchange, 200, servico.painelGtfs(query.get("comparar")));
                return;
            }
            if ("GET".equals(metodo) && "/api/gtfs/avaliacao".equals(caminho)) {
                responderJson(exchange, 200, servico.atualidadeAnalise(query.get("id")));
                return;
            }
            if ("POST".equals(metodo) && "/api/gtfs/reavaliar".equals(caminho)) {
                responderJson(exchange, 201, servico.reavaliarOferta(lerJsonCorpo(exchange).path("id").asText()));
                return;
            }
            if ("POST".equals(metodo) && "/api/gtfs/verificar".equals(caminho)) {
                var resultado = servico.verificarAgora();
                switch (resultado) {
                    case SEM_FONTE -> responderErro(exchange, 503, "Fonte GTFS por configurar.");
                    case EM_CURSO -> responderErro(exchange, 409, "Já existe uma verificação em curso.");
                    case FALHA -> responderErro(exchange, 502, "Falha na atualização. Oferta anterior mantida.");
                    default -> responderJson(exchange, 200, MAPPER.createObjectNode().put("resultado", resultado.name()));
                }
                return;
            }

            if ("GET".equals(metodo) && "/api/estado".equals(caminho)) {
                responderJson(exchange, 200, servico.obterEstadoSistema());
                return;
            }

            if ("GET".equals(metodo) && "/api/paragens".equals(caminho)) {
                int limite = parseIntOpcional(query.get("limit"), 2500);
                responderJson(exchange, 200, servico.listarParagens(query.get("q"), limite));
                return;
            }

            if ("/api/analises".equals(caminho)) {
                if ("GET".equals(metodo)) {
                    responderJson(exchange, 200, servico.listarAnalises());
                    return;
                }
                if ("POST".equals(metodo)) {
                    JsonNode body = lerJsonCorpo(exchange);
                    responderJson(exchange, 201, servico.submeterAnalise(body));
                    return;
                }
            }

            if (caminho.startsWith("/api/analises/") && caminho.endsWith("/mapa") && "GET".equals(metodo)) {
                String trecho = caminho.substring("/api/analises/".length(), caminho.length() - "/mapa".length());
                String analysisId = URLDecoder.decode(trecho, StandardCharsets.UTF_8);
                Optional<ObjectNode> mapa = servico.obterMapaAnalise(analysisId, query.get("alternativa"));
                if (mapa.isPresent()) {
                    responderJson(exchange, 200, mapa.get());
                } else {
                    responderErro(exchange, 404, "Resultado não encontrado para mapa: " + analysisId);
                }
                return;
            }

            if (caminho.startsWith("/api/analises/") && "GET".equals(metodo)) {
                String analysisId = URLDecoder.decode(
                        caminho.substring("/api/analises/".length()), StandardCharsets.UTF_8
                );
                Optional<ObjectNode> det = servico.obterDetalheAnalise(analysisId);
                if (det.isPresent()) {
                    responderJson(exchange, 200, det.get());
                } else {
                    responderErro(exchange, 404, "Análise não encontrada: " + analysisId);
                }
                return;
            }

            if ("GET".equals(metodo) && "/api/realtime".equals(caminho)) {
                responderJson(exchange, 200, servico.obterDadosRealtime());
                return;
            }

            if ("POST".equals(metodo) && "/api/realtime/reavaliar".equals(caminho)) {
                JsonNode body = lerJsonCorpoOpcional(exchange);
                responderJson(exchange, 200, servico.executarReavaliacaoRealtime(body));
                return;
            }

            if ("GET".equals(metodo) && "/api/diagnostico".equals(caminho)) {
                responderJson(exchange, 200, servico.obterDiagnostico());
                return;
            }

            if ("POST".equals(metodo) && "/api/diagnostico/simular-t03".equals(caminho)) {
                JsonNode body = lerJsonCorpoOpcional(exchange);
                responderJson(exchange, 200, servico.simularDuplicacaoT03(body));
                return;
            }

            if ("POST".equals(metodo) && "/api/diagnostico/simular-t05".equals(caminho)) {
                responderJson(exchange, 200, servico.simularExpiracaoT05());
                return;
            }

            if ("POST".equals(metodo) && "/api/diagnostico/simular-danificado".equals(caminho)) {
                responderJson(exchange, 200, servico.simularEnvelopeDanificado());
                return;
            }

            responderErro(exchange, 404, "Endpoint API não encontrado: " + metodo + " " + caminho);
        } catch (IllegalArgumentException e) {
            responderErro(exchange, 400, e.getMessage());
        } catch (Exception e) {
            LOG.error("[WEB] Erro interno em {} {}: {}", metodo, caminho, e.getMessage(), e);
            responderErro(exchange, 500, "Erro interno no servidor: " + e.getMessage());
        }
    }

    private void tratarAssetsDisco(HttpExchange exchange) throws IOException {
        String caminho = exchange.getRequestURI().getPath();
        String nomeRelativo = caminho.substring("/assets/".length());
        if (nomeRelativo.contains("..") || nomeRelativo.isBlank()) {
            responderErro(exchange, 400, "Caminho de recurso inválido.");
            return;
        }

        // 1. Tenta ler da pasta assets/ do projeto/contentor (ex.: assets/pentagono-urbano-logo.png)
        Path ficheiroDisco = pastaAssets.resolve(nomeRelativo).normalize();
        if (ficheiroDisco.startsWith(pastaAssets.normalize()) && Files.isRegularFile(ficheiroDisco)) {
            byte[] bytes = Files.readAllBytes(ficheiroDisco);
            responderBinario(exchange, 200, contentTypePorNome(nomeRelativo), bytes);
            return;
        }

        // 2. Caso contrário, procura nos assets gerados pelo build Vite em /web/assets/...
        byte[] recursoClasspath = lerRecursoClasspath("/web/assets/" + nomeRelativo);
        if (recursoClasspath != null) {
            responderBinario(exchange, 200, contentTypePorNome(nomeRelativo), recursoClasspath);
            return;
        }

        responderErro(exchange, 404, "Recurso não encontrado: " + caminho);
    }

    private void tratarFrontendSpa(HttpExchange exchange) throws IOException {
        String caminho = exchange.getRequestURI().getPath();
        if (caminho == null || caminho.isEmpty() || "/".equals(caminho)) {
            caminho = "/index.html";
        }
        if (caminho.contains("..")) {
            responderErro(exchange, 400, "Caminho inválido.");
            return;
        }

        byte[] recurso = lerRecursoClasspath("/web" + caminho);
        if (recurso != null) {
            responderBinario(exchange, 200, contentTypePorNome(caminho), recurso);
            return;
        }

        // Fallback SPA para index.html
        byte[] indexHtml = lerRecursoClasspath("/web/index.html");
        if (indexHtml != null) {
            responderBinario(exchange, 200, "text/html; charset=utf-8", indexHtml);
            return;
        }

        responderErro(exchange, 404, "Interface web não encontrada no classpath (/web/index.html).");
    }

    private static byte[] lerRecursoClasspath(String caminhoClasspath) throws IOException {
        try (InputStream is = ServidorWebInterlink.class.getResourceAsStream(caminhoClasspath)) {
            return is == null ? null : is.readAllBytes();
        }
    }

    private static JsonNode lerJsonCorpo(HttpExchange exchange) throws IOException {
        byte[] bytes = exchange.getRequestBody().readAllBytes();
        if (bytes.length == 0) {
            throw new IllegalArgumentException("O corpo JSON do pedido está vazio.");
        }
        return MAPPER.readTree(bytes);
    }

    private static JsonNode lerJsonCorpoOpcional(HttpExchange exchange) throws IOException {
        byte[] bytes = exchange.getRequestBody().readAllBytes();
        if (bytes.length == 0) {
            return MAPPER.createObjectNode();
        }
        return MAPPER.readTree(bytes);
    }

    private static void responderJson(HttpExchange exchange, int status, JsonNode json) throws IOException {
        byte[] bytes = MAPPER.writeValueAsBytes(json);
        responderBinario(exchange, status, "application/json; charset=utf-8", bytes);
    }

    private static void responderErro(HttpExchange exchange, int status, String mensagem) throws IOException {
        ObjectNode erro = MAPPER.createObjectNode();
        erro.put("erro", mensagem == null ? "Erro desconhecido" : mensagem);
        responderJson(exchange, status, erro);
    }

    private static void responderBinario(
            HttpExchange exchange,
            int status,
            String contentType,
            byte[] bytes
    ) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void adicionarCabecalhosCors(HttpExchange exchange) {
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
    }

    private static String normalizarCaminho(String caminho) {
        if (caminho.length() > 1 && caminho.endsWith("/")) {
            return caminho.substring(0, caminho.length() - 1);
        }
        return caminho;
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> params = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return params;
        }
        for (String par : rawQuery.split("&")) {
            int idx = par.indexOf('=');
            if (idx > 0) {
                String k = URLDecoder.decode(par.substring(0, idx), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(par.substring(idx + 1), StandardCharsets.UTF_8);
                params.put(k, v);
            }
        }
        return params;
    }

    private static int parseIntOpcional(String valor, int padrao) {
        if (valor == null || valor.isBlank()) {
            return padrao;
        }
        try {
            return Integer.parseInt(valor);
        } catch (NumberFormatException e) {
            return padrao;
        }
    }

    private static String contentTypePorNome(String nome) {
        String lower = nome.toLowerCase();
        if (lower.endsWith(".html")) return "text/html; charset=utf-8";
        if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "text/javascript; charset=utf-8";
        if (lower.endsWith(".css")) return "text/css; charset=utf-8";
        if (lower.endsWith(".json")) return "application/json; charset=utf-8";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".ico")) return "image/x-icon";
        if (lower.endsWith(".woff2")) return "font/woff2";
        return "application/octet-stream";
    }
}
