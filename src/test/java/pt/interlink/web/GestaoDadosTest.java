package pt.interlink.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pt.interlink.pesquisa.PesquisadorAlternativasB2;
import pt.interlink.suporte.*;
import pt.interlink.selecao.SeletorServicosB1;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class GestaoDadosTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test void escolhePorDataENaoPorOrdemOuFormato() throws Exception {
        var recursos = JSON.readTree("""
            [
              {"name":"GTFS Rede 2026","url":"https://minhoaccesspoint.eu/new.zip","last_modified":"2026-05-01T10:00:00"},
              {"name":"GTFS Rede 2025","url":"https://minhoaccesspoint.eu/old.zip","last_modified":"2025-12-01T10:00:00"},
              {"name":"trip_updates_tub.pb","url":"https://minhoaccesspoint.eu/trip_updates.pb","last_modified":"2026-10-19T10:00:00"},
              {"name":"vehicle_positions.pb","url":"https://minhoaccesspoint.eu/positions.pb","last_modified":"2026-11-19T10:00:00"}
            ]
            """);
        assertEquals("GTFS Rede 2026", CatalogoMap.escolher(recursos, false).nome());
        assertEquals("trip_updates_tub.pb", CatalogoMap.escolher(recursos, true).nome());
    }

    @Test void umaResposta304NaoRejuvenesceAPrevisao() throws Exception {
        byte[] bytes = Files.readAllBytes(Path.of("dados/realtime/trip_updates (2).pb"));
        var http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", ex -> {
            try (ex) {
                if (ex.getRequestHeaders().containsKey("If-None-Match")) {
                    ex.sendResponseHeaders(304, -1);
                } else {
                    ex.getResponseHeaders().set("ETag", "\"teste\"");
                    ex.sendResponseHeaders(200, bytes.length);
                    ex.getResponseBody().write(bytes);
                }
            }
        });
        http.start();
        try {
            var agora = new AtomicReference<>(Instant.parse("2026-10-19T16:27:09Z"));
            Clock clock = new Clock() {
                public Instant instant() { return agora.get(); }
                public ZoneId getZone() { return ZoneOffset.UTC; }
                public Clock withZone(ZoneId zona) { return Clock.fixed(instant(), zona); }
            };
            var monitor = new MonitorRealtime(clock, "http://127.0.0.1:" + http.getAddress().getPort(), 90);
            monitor.verificar();
            var n = JSON.createObjectNode();
            assertEquals(70, monitor.descrever(n).numeroAtualizacoes());
            agora.set(agora.get().plusSeconds(90));
            monitor.verificar();
            assertNull(monitor.descrever(n));
            assertEquals(91, n.path("realtime").path("idadeSeg").asLong());
            assertEquals("Captura desatualizada", n.path("realtime").path("estado").asText());
        } finally {
            http.stop(0);
        }
    }

    @Test void pesquisaIncluiApenasPercursosVerificadosComTempoParaCaminhar() throws Exception {
        var geo = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));
        var base = RepositorioOfertaGtfs.carregarDePasta(Path.of("dados/map"), "TUB-2026-v1");
        var pedido = JSON.readTree(Files.readString(Path.of("exemplos/186-16/MSG01.json")));
        var msg02 = new SeletorServicosB1(base).selecionar(pedido);
        var b2 = new PesquisadorAlternativasB2(Clock.systemUTC(), () -> "teste", geo);
        var alternativas = b2.pesquisar(msg02).path("payload").path("alternativas");
        int aPe = 0;
        for (var alt : alternativas) for (var t : alt.path("transbordos")) {
            String a = t.path("paragemChegadaId").asText();
            String b = t.path("paragemPartidaId").asText();
            if (!a.equals(b)) {
                aPe++;
                int tempo = geo.ligacoes().get(a).get(b);
                assertTrue(TempoGtfs.diferencaSegundos(t.path("horaChegada").asText(),
                        t.path("horaPartida").asText()) >= tempo);
            }
        }
        assertEquals(28, aPe);
        assertEquals(74, alternativas.size());
    }

    @Test void guardaHistoricoEComparaCalendarios(@TempDir Path raiz) throws Exception {
        var p = Path.of("dados/map");
        var base = new AtualizadorOferta.Oferta(RepositorioOfertaGtfs.carregarDePasta(p, "TUB-2026-v1"),
                CatalogoParagensGtfs.carregarDePastaGtfs(p));
        var api = new AtualizadorOferta(raiz, p, base, Clock.systemUTC());
        var http = DemonstracaoGtfs.fonte(new InetSocketAddress("127.0.0.1", 0));
        http.start();
        String url = "http://127.0.0.1:" + http.getAddress().getPort();
        try {
            assertEquals(AtualizadorOferta.Resultado.SEM_ALTERACOES, api.verificar(url + "/oferta.zip"));
            var c = (java.net.HttpURLConnection) java.net.URI.create(url + "/V2").toURL().openConnection();
            c.setRequestMethod("POST");
            c.setInstanceFollowRedirects(false);
            assertEquals(303, c.getResponseCode());
            c.disconnect();
            assertEquals(AtualizadorOferta.Resultado.ATUALIZADA, api.verificar(url + "/oferta.zip"));
            var painel = new AtualizadorOferta(raiz, p, base, Clock.systemUTC()).painel(null);
            assertEquals(2, painel.path("historico").size());
            assertEquals("2026-10-31", painel.path("ativa").path("fim").asText());
            assertEquals("2026-10-12", painel.path("anterior").path("fim").asText());
            assertEquals(0, painel.path("viagensAlteradas").size());
        } finally {
            http.stop(0);
        }
    }
}
