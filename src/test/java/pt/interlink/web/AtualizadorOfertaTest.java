package pt.interlink.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.interlink.suporte.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class AtualizadorOfertaTest {
    private final Path mapa = Path.of("dados/map");
    @TempDir Path raiz;

    private AtualizadorOferta.Oferta base() throws IOException {
        return new AtualizadorOferta.Oferta(RepositorioOfertaGtfs.carregarDePasta(mapa, "TUB-2026-v1"),
                CatalogoParagensGtfs.carregarDePastaGtfs(mapa));
    }

    @Test void redirecionamentoValidadoresEExclusaoMutua() throws Exception {
        var api = new AtualizadorOferta(raiz, mapa, base(), Clock.systemUTC());
        var http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var entrada = new java.util.concurrent.CountDownLatch(1);
        var continuar = new java.util.concurrent.CountDownLatch(1);
        var recebido = new AtomicReference<String>();
        byte[] zip = pacote("20261012");
        String data = "Wed, 16 Dec 2026 10:00:00 GMT";
        http.createContext("/inicio", ex -> {
            try (ex) {
                ex.getResponseHeaders().set("Location", "/fonte");
                ex.sendResponseHeaders(308, -1);
            }
        });
        http.createContext("/fonte", ex -> {
            try (ex) {
                entrada.countDown();
                try {
                    continuar.await(10, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (ex.getRequestHeaders().containsKey("If-None-Match")) {
                    recebido.set(ex.getRequestHeaders().getFirst("If-None-Match") + " "
                            + ex.getRequestHeaders().getFirst("If-Modified-Since"));
                    ex.sendResponseHeaders(304, -1);
                } else {
                    ex.getResponseHeaders().set("ETag", "\"teste\"");
                    ex.getResponseHeaders().set("Last-Modified", data);
                    ex.sendResponseHeaders(200, zip.length);
                    ex.getResponseBody().write(zip);
                }
            }
        });
        http.start();
        String url = "http://127.0.0.1:" + http.getAddress().getPort() + "/inicio";
        try {
            var primeiro = java.util.concurrent.CompletableFuture.supplyAsync(() -> api.verificar(url));
            assertTrue(entrada.await(10, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(AtualizadorOferta.Resultado.EM_CURSO, api.verificar(url));
            continuar.countDown();
            assertEquals(AtualizadorOferta.Resultado.SEM_ALTERACOES, primeiro.get());
            assertEquals(AtualizadorOferta.Resultado.SEM_ALTERACOES, api.verificar(url));
            assertEquals("\"teste\" " + data, recebido.get());
        } finally {
            continuar.countDown();
            http.stop(0);
        }
    }

    @Test void historicoSemCatalogoMantemIdentificadores() throws Exception {
        var servico = new ServicoDemonstracaoWeb(new pt.interlink.persistencia.RepositorioPipelineMemoria(),
                msg -> {}, "local", Path.of("dados"), Path.of("exemplos"), Clock.systemUTC());
        for (String id : new String[]{"desconhecida", "gtfs-" + "0".repeat(64)}) {
            var json = new ObjectMapper().createObjectNode().put("origemId", "186");
            var catalogo = servico.catalogoHistorico(id, json);
            assertTrue(json.has("avisoCatalogo"));
            assertEquals("186", json.get("origemId").asText());
            assertNull(catalogo.nomeParagem("186"));
            assertNull(catalogo.linhaDaViagem("14_1"));
        }
    }

    @Test void validarPiloto() throws Exception {
        var b = base();
        b.catalogo().validar(b.dados());
        assertFalse(b.dados().cobre(LocalDate.parse("2026-10-19")));
        assertThrows(IllegalArgumentException.class, () -> VersoesOferta.pasta(raiz, "../map"));
    }

    private byte[] pacote(String fim) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (String ficheiro : FonteGtfs.FICHEIROS) {
                String nome = ficheiro.substring(0, ficheiro.length() - 4);
                Path p = mapa.resolve(nome + ".txt");
                zip.putNextEntry(new ZipEntry(nome + ".txt"));
                if (nome.equals("calendar")) zip.write(Files.readString(p).replace("20261012", fim)
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                else Files.copy(p, zip);
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    @Test void publicarSemReiniciarEConservarEmFalha() throws Exception {
        var b = base();
        var api = new AtualizadorOferta(raiz, mapa, b, Clock.systemUTC());
        var leitor = new VersoesOferta(b.dados(), raiz);
        var data = LocalDate.parse("2026-10-19");
        assertThrows(IllegalArgumentException.class, () -> api.escolher(data, "186", "16"));
        String v1 = api.escolher(LocalDate.parse("2026-06-15"), "186", "16");
        var resposta = new AtomicReference<>(pacote("20261031"));
        var http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", ex -> {
            try (ex) {
                byte[] dados = resposta.get();
                ex.sendResponseHeaders(200, dados.length);
                ex.getResponseBody().write(dados);
            }
        });
        http.start();
        String url = "http://127.0.0.1:" + http.getAddress().getPort();
        String v2;
        try {
            api.verificar(url);
            v2 = api.escolher(data, "186", "16");
            assertNotEquals(v1, v2);
            assertTrue(leitor.obter(v2).cobre(data));
            assertFalse(leitor.obter(v1).cobre(data));
            var seletor = new pt.interlink.selecao.SeletorServicosB1(Clock.systemUTC(),
                    () -> java.util.UUID.randomUUID().toString(), leitor::obter);
            var msg = new ObjectMapper().readTree(Files.readString(Path.of("exemplos/186-16/MSG01.json")));
            assertEquals(v1, seletor.selecionar(msg).path("ofertaVersion").asText());
            var seguinte = (com.fasterxml.jackson.databind.node.ObjectNode) msg.deepCopy();
            seguinte.put("messageId", java.util.UUID.randomUUID().toString());
            seguinte.put("ofertaVersion", v2);
            assertEquals(v2, seletor.selecionar(seguinte).path("ofertaVersion").asText());
            api.verificar(url);
            assertEquals(1, Files.readAllLines(raiz.resolve("indice")).size());
            resposta.set(pacote("20260101"));
            api.verificar(url);
            assertEquals(v2, api.ativa().id());
            var json = new ObjectMapper().createObjectNode();
            api.descrever(json, api.ativa());
            assertTrue(json.path("gtfs").has("aviso"));
            assertTrue(json.path("gtfs").has("verificacao"));
        } finally {
            http.stop(0);
        }
        api.verificar(url);
        assertEquals(v2, api.ativa().id());
        assertEquals(v2, new AtualizadorOferta(raiz, mapa, b, Clock.systemUTC()).ativa().id());
    }
}
