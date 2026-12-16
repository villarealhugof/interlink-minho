package pt.interlink.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.interlink.persistencia.EstadoAnalise;
import pt.interlink.persistencia.RegistoAnalise;
import pt.interlink.persistencia.RepositorioPipelineMemoria;
import pt.interlink.suporte.RepositorioOfertaGtfs;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes abrangentes das melhorias M3:
 * <ul>
 *   <li>Seleção inteligente de oferta (MAP vs. TUB vs. dados insuficientes) e explicação automática;</li>
 *   <li>Geometria de percurso para mapa interativo (shapes.txt, paragens intermédias, marcha aproximada, inviáveis);</li>
 *   <li>Alertas de qualidade dos dados (Crítica, Aviso, Informativa);</li>
 *   <li>Concorrência entre atualizações contínuas de fontes GTFS e submissões de análises.</li>
 * </ul>
 */
class FuncionalidadesM3AvancadasTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path PASTA_MAP = Path.of("dados/map");

    private static byte[] criarZipCalendario(String novoInicio, String novoFim, boolean reduzirViagens) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (String nome : FonteGtfs.FICHEIROS) {
                zip.putNextEntry(new ZipEntry(nome));
                if ("calendar.txt".equals(nome)) {
                    String txt = Files.readString(PASTA_MAP.resolve(nome))
                            .replace("20260511", novoInicio)
                            .replace("20261012", novoFim);
                    zip.write(txt.getBytes(StandardCharsets.UTF_8));
                } else if (reduzirViagens && ("trips.txt".equals(nome) || "stop_times.txt".equals(nome))) {
                    // Mantém metade das viagens para simular alteração significativa > 10%
                    List<String> linhas = Files.readAllLines(PASTA_MAP.resolve(nome));
                    List<String> tripsOrig = Files.readAllLines(PASTA_MAP.resolve("trips.txt"));
                    Set<String> manter = new java.util.HashSet<>();
                    for (int i = 1; i < tripsOrig.size(); i++) {
                        if (i % 2 == 1) {
                            String[] cols = tripsOrig.get(i).split(",", -1);
                            if (cols.length > 2) manter.add(cols[2].trim());
                        }
                    }
                    StringBuilder sb = new StringBuilder(linhas.get(0)).append('\n');
                    int idxTrip = "trips.txt".equals(nome) ? 2 : 0;
                    for (int i = 1; i < linhas.size(); i++) {
                        String[] cols = linhas.get(i).split(",", -1);
                        if (cols.length > idxTrip && manter.contains(cols[idxTrip].trim())) {
                            sb.append(linhas.get(i)).append('\n');
                        }
                    }
                    zip.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                } else {
                    Files.copy(PASTA_MAP.resolve(nome), zip);
                }
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    @Test
    @DisplayName("Seleção inteligente de oferta: 15/06/2026 (MAP), 19/10/2026 (insuficiente), 16/12/2026 e 15/02/2027 (TUB)")
    void selecaoInteligentePorDataEProvenienca(@TempDir Path raiz) throws Exception {
        AtualizadorOferta.Oferta base = new AtualizadorOferta.Oferta(
                RepositorioOfertaGtfs.carregarDePasta(PASTA_MAP, "TUB-2026-v1"),
                CatalogoParagensGtfs.carregarDePastaGtfs(PASTA_MAP)
        );
        Clock relogio = Clock.fixed(Instant.parse("2026-12-16T10:00:00Z"), ZoneOffset.UTC);
        AtualizadorOferta atualizador = new AtualizadorOferta(raiz, PASTA_MAP, base, relogio);

        byte[] zipMap = criarZipCalendario("20260511", "20261012", false);
        byte[] zipTub = criarZipCalendario("20261127", "20270331", false);

        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/map", ex -> {
            try (ex) {
                ex.getResponseHeaders().set("Last-Modified", "Mon, 11 May 2026 14:30:18 GMT");
                ex.sendResponseHeaders(200, zipMap.length);
                ex.getResponseBody().write(zipMap);
            }
        });
        http.createContext("/tub", ex -> {
            try (ex) {
                ex.getResponseHeaders().set("Last-Modified", "Thu, 26 Nov 2026 20:11:54 GMT");
                ex.sendResponseHeaders(200, zipTub.length);
                ex.getResponseBody().write(zipTub);
            }
        });
        http.start();
        String baseUrl = "http://127.0.0.1:" + http.getAddress().getPort();
        try {
            // Publica oferta atual da TUB (27/11/2026 a 31/03/2027); a base local cobre 11/05/2026 a 12/10/2026
            assertEquals(AtualizadorOferta.Resultado.ATUALIZADA, atualizador.verificar(baseUrl + "/map", baseUrl + "/tub"));
            String versaoTub = atualizador.ativa().id();
            assertNotEquals("TUB-2026-v1", versaoTub);

            // 15/06/2026 -> oferta anterior (TUB-2026-v1 / MAP)
            var jun = atualizador.escolherComExplicacao(LocalDate.of(2026, 6, 15), "186", "16", null);
            assertEquals("TUB-2026-v1", jun.versao());
            assertTrue(jun.explicacao().path("ofertaHistorica").asBoolean());
            assertEquals("COMPLETA_10_FICHEIROS", jun.explicacao().path("integridadeFicheiros").asText());
            assertTrue(jun.explicacao().path("alternativasDescartadas").size() >= 1);

            // 19/10/2026 -> hiato entre 12/10/2026 e 27/11/2026 -> dados insuficientes
            IllegalArgumentException exOut = assertThrows(IllegalArgumentException.class,
                    () -> atualizador.escolherComExplicacao(LocalDate.of(2026, 10, 19), "186", "16", null));
            assertTrue(exOut.getMessage().contains("2026-10-19"));

            // 16/12/2026 -> oferta atual da TUB
            var dez = atualizador.escolherComExplicacao(LocalDate.of(2026, 12, 16), "186", "16", null);
            assertEquals(versaoTub, dez.versao());
            assertTrue(dez.explicacao().path("ativa").asBoolean());
            assertEquals("TUB · Rede TUB", dez.explicacao().path("proveniencia").asText());

            // 15/02/2027 -> oferta atual da TUB
            var fev = atualizador.escolherComExplicacao(LocalDate.of(2027, 2, 15), "186", "16", null);
            assertEquals(versaoTub, fev.versao());
            assertTrue(fev.explicacao().path("ativa").asBoolean());
        } finally {
            http.stop(0);
        }
    }

    @Test
    @DisplayName("Endpoint de mapa devolve traçado shapes.txt, paragens intermédias e indicação de percurso pedonal aproximado")
    void geometriaMapaComShapesEPedonalAproximado() throws Exception {
        Clock relogio = Clock.fixed(Instant.parse("2026-06-15T07:50:00Z"), ZoneOffset.UTC);
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        var enviador = ServicoDemonstracaoWeb.criarEnviadorPipelineLocal(repo, Path.of("dados"), relogio);
        ServicoDemonstracaoWeb servico = new ServicoDemonstracaoWeb(
                repo, enviador, "local", Path.of("dados"), Path.of("exemplos"), relogio
        );

        try (ServidorWebInterlink servidor = new ServidorWebInterlink(
                new InetSocketAddress("127.0.0.1", 0), servico, Path.of("assets"))) {
            servidor.iniciar();
            HttpClient http = HttpClient.newHttpClient();
            String baseUrl = "http://127.0.0.1:" + servidor.porta();

            String payload = """
                    {"origemId":"186","destinoId":"16","dataAnalise":"2026-06-15","horaInicio":"08:00:00","horaFim":"09:00:00","maxTransbordos":1}
                    """;
            HttpResponse<String> subResp = http.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/analises"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(payload)).build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(201, subResp.statusCode());
            JsonNode subJson = JSON.readTree(subResp.body());
            String analysisId = subJson.path("analise").path("analysisId").asText();
            assertTrue(subJson.has("explicacaoOferta"));
            assertTrue(subJson.path("explicacaoOferta").path("resumo").asText().contains("2026-06-15"));

            // Obter detalhe e localizar uma alternativa com percurso pedonal (paragemChegadaId != paragemPartidaId)
            HttpResponse<String> detResp = http.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/analises/" + analysisId)).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, detResp.statusCode());
            JsonNode detJson = JSON.readTree(detResp.body());
            assertTrue(detJson.path("resultado").has("explicacaoOferta"));

            String altPedonalId = null;
            for (JsonNode alt : detJson.path("resultado").path("alternativas")) {
                for (JsonNode tr : alt.path("transbordos")) {
                    if (!tr.path("paragemChegadaId").asText().equals(tr.path("paragemPartidaId").asText())) {
                        altPedonalId = alt.path("alternativaId").asText();
                        break;
                    }
                }
                if (altPedonalId != null) break;
            }
            assertNotNull(altPedonalId, "O cenário 186->16 deve incluir alternativas com transbordo pedonal");

            HttpResponse<String> mapaResp = http.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/api/analises/" + analysisId + "/mapa?alternativa=" + altPedonalId))
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, mapaResp.statusCode());
            JsonNode mapa = JSON.readTree(mapaResp.body());
            assertEquals(altPedonalId, mapa.path("alternativaId").asText());
            assertTrue(mapa.path("resumo").path("temShapes").asBoolean(), "Deve usar geometria oficial shapes.txt");
            assertTrue(mapa.path("resumo").path("temPercursoPedonalAproximado").asBoolean(),
                    "Deve sinalizar que o percurso pedonal é aproximado");
            assertTrue(mapa.path("segmentos").get(0).path("pontos").size() > 2);
            assertTrue(mapa.path("transbordos").get(0).path("geometriaPedonalAproximada").asBoolean());
            assertTrue(mapa.path("transbordos").get(0).path("notaGeometria").asText().contains("aproximado"));
        }
    }

    @Test
    @DisplayName("Alertas de qualidade detetam todas as gravidades: crítica, aviso e informativa")
    void alertasDeQualidadeCobremTodosOsNiveis(@TempDir Path raiz) throws Exception {
        AtualizadorOferta.Oferta base = new AtualizadorOferta.Oferta(
                RepositorioOfertaGtfs.carregarDePasta(PASTA_MAP, "TUB-2026-v1"),
                CatalogoParagensGtfs.carregarDePastaGtfs(PASTA_MAP)
        );
        // Relógio depois do fim do calendário base (12/10/2026) -> calendário expirado + ausência cobertura
        Clock relogioExpirado = Clock.fixed(Instant.parse("2026-12-16T12:00:00Z"), ZoneOffset.UTC);

        // Cria uma versão com metade das viagens para disparar alteração significativa (> 10%)
        Path pastaReduzida = raiz.resolve("reduzida");
        Files.createDirectories(pastaReduzida);
        FonteGtfs.extrair(criarZipCalendario("20260511", "20261012", true), pastaReduzida);
        AtualizadorOferta.Oferta reduzida = new AtualizadorOferta.Oferta(
                RepositorioOfertaGtfs.carregarDePasta(pastaReduzida, "gtfs-reduzida"),
                CatalogoParagensGtfs.carregarDePastaGtfs(pastaReduzida)
        );

        ObjectNode gtfsNode = JSON.createObjectNode()
                .put("configurada", true)
                .put("aviso", "Falha parcial na fonte MAP");
        ObjectNode rtNode = JSON.createObjectNode()
                .put("estado", "Captura desatualizada")
                .put("utilizavel", false)
                .put("captura", "2026-10-19T16:27:08Z")
                .put("idadeSeg", 3600)
                .put("limiteSeg", 90);
        var hist = JSON.createArrayNode();
        hist.addObject().put("resultado", "ATUALIZADA").put("versao", "gtfs-reduzida");

        ObjectNode avaliacao = AlertasQualidadeDados.avaliar(
                reduzida, base, gtfsNode, rtNode, List.<RegistoAnalise>of(), hist, relogioExpirado
        );

        Set<String> codigos = new java.util.HashSet<>();
        for (JsonNode a : avaliacao.path("alertas")) {
            codigos.add(a.path("codigo").asText());
        }
        assertTrue(codigos.contains("CALENDARIO_EXPIRADO"));
        assertTrue(codigos.contains("AUSENCIA_COBERTURA_TEMPORAL"));
        assertTrue(codigos.contains("PREVISOES_DESATUALIZADAS"));
        assertTrue(codigos.contains("FONTE_INDISPONIVEL"));
        assertTrue(codigos.contains("ALTERACAO_SIGNIFICATIVA_VIAGENS"));
        assertTrue(codigos.contains("NOVA_OFERTA_DISPONIVEL"));
        assertEquals(2, avaliacao.path("resumo").path("criticas").asInt());
        assertEquals(3, avaliacao.path("resumo").path("avisos").asInt());
        assertEquals(1, avaliacao.path("resumo").path("informativas").asInt());
    }

    @Test
    @DisplayName("Concorrência entre atualizações de fontes GTFS e submissões simultâneas de análises")
    void concorrenciaEntreAtualizacoesEAnalises(@TempDir Path raiz) throws Exception {
        Clock relogio = Clock.fixed(Instant.parse("2026-06-15T07:50:00Z"), ZoneOffset.UTC);
        AtualizadorOferta.Oferta base = new AtualizadorOferta.Oferta(
                RepositorioOfertaGtfs.carregarDePasta(PASTA_MAP, "TUB-2026-v1"),
                CatalogoParagensGtfs.carregarDePastaGtfs(PASTA_MAP)
        );
        AtualizadorOferta atualizador = new AtualizadorOferta(raiz, PASTA_MAP, base, relogio);
        HttpServer fonte = DemonstracaoGtfs.fonte(new InetSocketAddress("127.0.0.1", 0));
        fonte.start();
        String baseUrl = "http://127.0.0.1:" + fonte.getAddress().getPort();

        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            AtomicInteger atualizacoesOk = new AtomicInteger();
            AtomicInteger escolhasOk = new AtomicInteger();
            List<Callable<Void>> tarefas = new ArrayList<>();

            // 2 threads a alternar a fonte V1 -> V2 -> INVALIDO -> V2 e disparar verificações concorrentes
            tarefas.add(() -> {
                String[] modos = {"V2", "INVALIDO", "OFFLINE", "V2", "V1", "V2"};
                for (String modo : modos) {
                    var c = (java.net.HttpURLConnection) URI.create(baseUrl + "/" + modo).toURL().openConnection();
                    c.setRequestMethod("POST");
                    c.setInstanceFollowRedirects(false);
                    c.getResponseCode();
                    c.disconnect();
                    var res = atualizador.verificar(baseUrl + "/oferta.zip");
                    if (res == AtualizadorOferta.Resultado.ATUALIZADA
                            || res == AtualizadorOferta.Resultado.SEM_ALTERACOES
                            || res == AtualizadorOferta.Resultado.EM_CURSO
                            || res == AtualizadorOferta.Resultado.FALHA) {
                        atualizacoesOk.incrementAndGet();
                    }
                }
                return null;
            });

            tarefas.add(() -> {
                for (int i = 0; i < 6; i++) {
                    atualizador.verificar(baseUrl + "/oferta.zip");
                    Thread.sleep(25);
                }
                return null;
            });

            // 4 threads a selecionar ofertas e consultar o painel em paralelo durante as transições
            for (int t = 0; t < 4; t++) {
                tarefas.add(() -> {
                    for (int i = 0; i < 12; i++) {
                        var decisao = atualizador.escolherComExplicacao(LocalDate.of(2026, 6, 15), "186", "16", null);
                        assertNotNull(decisao.versao());
                        assertTrue(decisao.explicacao().path("coberturaTemporal").asBoolean());
                        assertTrue(decisao.explicacao().path("coberturaGeografica").asBoolean());
                        assertNotNull(atualizador.painel(null).path("ativa").path("versao").asText());
                        escolhasOk.incrementAndGet();
                        Thread.sleep(15);
                    }
                    return null;
                });
            }

            List<Future<Void>> futuros = pool.invokeAll(tarefas);
            for (Future<Void> f : futuros) {
                f.get(); // Falha o teste se qualquer thread lançar exceção sob concorrência
            }

            assertEquals(6, atualizacoesOk.get());
            assertEquals(48, escolhasOk.get());
            // Estado final consistente após terminar em V2 (fim 2026-10-31)
            assertEquals(AtualizadorOferta.Resultado.SEM_ALTERACOES, atualizador.verificar(baseUrl + "/oferta.zip"));
            assertEquals(LocalDate.of(2026, 10, 31), atualizador.ativa().dados().fim());
        } finally {
            pool.shutdownNow();
            fonte.stop(0);
        }
    }
}
