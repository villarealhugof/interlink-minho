package pt.interlink.web;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.interlink.suporte.RepositorioOfertaGtfs;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;

import static org.junit.jupiter.api.Assertions.*;

class FontesHorariosTest {
    @TempDir Path raiz;
    private final Path mapa = Path.of("dados/map");

    private byte[] pacote(boolean recente) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (String nome : FonteGtfs.FICHEIROS) {
                zip.putNextEntry(new ZipEntry(nome));
                if (recente && nome.equals("calendar.txt")) {
                    zip.write(Files.readString(mapa.resolve(nome)).replace("20260511", "20261127")
                            .replace("20261012", "20270331").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } else Files.copy(mapa.resolve(nome), zip);
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    @Test void escolhePorDataEConservaVersaoSeTUBFalhar() throws Exception {
        var base = new AtualizadorOferta.Oferta(RepositorioOfertaGtfs.carregarDePasta(mapa, "TUB-2026-v1"),
                CatalogoParagensGtfs.carregarDePastaGtfs(mapa));
        var api = new AtualizadorOferta(raiz, mapa, base, Clock.systemUTC());
        var servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var falha = new AtomicBoolean(true);
        var v1 = pacote(false);
        var v2 = pacote(true);
        servidor.createContext("/", ex -> {
            try (ex) {
                boolean tub = ex.getRequestURI().getPath().equals("/tub");
                if (tub && falha.get()) {
                    ex.sendResponseHeaders(503, -1);
                    return;
                }
                ex.getResponseHeaders().set("Last-Modified", tub
                        ? "Thu, 26 Nov 2026 20:11:54 GMT" : "Mon, 11 May 2026 14:30:18 GMT");
                byte[] dados = tub ? v2 : v1;
                ex.sendResponseHeaders(200, dados.length);
                ex.getResponseBody().write(dados);
            }
        });
        servidor.start();
        try {
            String url = "http://127.0.0.1:" + servidor.getAddress().getPort();
            assertEquals(AtualizadorOferta.Resultado.SEM_ALTERACOES, api.verificar(url + "/map", url + "/tub"));
            assertTrue(api.painel(null).path("gtfs").has("aviso"));
            falha.set(false);
            assertEquals(AtualizadorOferta.Resultado.ATUALIZADA, api.verificar(url + "/map", url + "/tub"));
            String nova = api.ativa().id();
            assertNotEquals(base.id(), nova);
            assertEquals("TUB · Rede TUB", api.painel(null).path("gtfs").path("fonte").asText());
            assertEquals(AtualizadorOferta.Resultado.SEM_ALTERACOES, api.verificar(url + "/tub", url + "/map"));
            falha.set(true);
            api = new AtualizadorOferta(raiz, mapa, base, Clock.systemUTC());
            assertEquals(AtualizadorOferta.Resultado.FALHA, api.verificar(url + "/map", url + "/tub"));
            assertEquals(nova, api.ativa().id());
        } finally {
            servidor.stop(0);
        }
    }
}
