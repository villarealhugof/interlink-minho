package pt.interlink.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import pt.interlink.persistencia.RepositorioPipelineMemoria;

import java.net.*;
import java.net.http.*;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** O ensaio sustentado só é ativado explicitamente no serviço isolado de compose.rnf.yaml. */
class EnsaioRnfTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PEDIDO = """
            {"origemId":"186","destinoId":"16","dataAnalise":"2026-06-15",
             "horaInicio":"08:00:00","horaFim":"09:00:00","maxTransbordos":1}
            """;
    private final List<Long> aceitar = new CopyOnWriteArrayList<>();
    private final List<Long> consultar = new CopyOnWriteArrayList<>();
    private final List<Long> concluir = new CopyOnWriteArrayList<>();
    private String base;
    private HttpClient cliente;

    private JsonNode chamar(String caminho, String body, List<Long> tempos) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + "/api/" + caminho)).timeout(Duration.ofSeconds(70));
        if (body != null) builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        long inicio = System.nanoTime();
        var resposta = cliente.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        long ns = System.nanoTime() - inicio;
        assertTrue(resposta.statusCode() / 100 == 2, caminho + " HTTP " + resposta.statusCode());
        if (tempos != null) tempos.add(ns);
        return JSON.readTree(resposta.body());
    }

    private String analisar(boolean medir) throws Exception {
        long inicio = System.nanoTime();
        var resposta = chamar("analises", PEDIDO, medir ? aceitar : null);
        String id = resposta.at("/analise/analysisId").asText();
        assertFalse(id.isBlank());
        while (true) {
            var detalhe = chamar("analises/" + id, null, null);
            String estado = detalhe.at("/analise/estado").asText();
            if ("Concluída".equals(estado)) {
                assertTrue(detalhe.hasNonNull("resultado"));
                if (medir) concluir.add(System.nanoTime() - inicio);
                return id;
            }
            assertTrue(Set.of("Pendente", "Em processamento", "A persistir").contains(estado), id + ": " + estado);
            assertTrue(System.nanoTime() - inicio < TimeUnit.SECONDS.toNanos(70), "Prazo excedido " + id);
            Thread.sleep(500);
        }
    }

    private static long p95(List<Long> ns) {
        return ns.stream().sorted().skip((long) Math.ceil(ns.size() * .95) - 1).findFirst().orElseThrow();
    }

    private void ensaio(int segundos, int consultasMinuto, int simultaneas, boolean exigirMetas) throws Exception {
        try (var http = HttpClient.newHttpClient(); var executor = Executors.newScheduledThreadPool(simultaneas + 4)) {
            cliente = http;
            String id = analisar(false);
            String caminho = "analises/" + id;
            var anterior = chamar(caminho, null, null).get("resultado");
            assertEquals("Expirada", chamar("diagnostico/simular-t05", "{}", null).path("estadoFinal").asText());
            assertEquals(anterior, chamar(caminho, null, null).get("resultado"), "RNF10");
            var tarefas = new ArrayList<Future<?>>();
            var vagas = new Semaphore(simultaneas);
            long inicio = System.nanoTime();
            for (int i = 0; i < segundos * consultasMinuto; i += 60) {
                tarefas.add(executor.schedule(() -> {
                    var r = chamar(caminho, null, consultar);
                    assertEquals(anterior, r.get("resultado"), "RNF08");
                    return null;
                }, i * 1000L / consultasMinuto, TimeUnit.MILLISECONDS));
            }
            for (int t = 0; t < segundos; t += 60) {
                for (int j = 0; j < simultaneas; j++) {
                    tarefas.add(executor.schedule(() -> {
                        assertTrue(vagas.tryAcquire(), "A rajada anterior ainda não terminou");
                        try { return analisar(true); } finally { vagas.release(); }
                    }, t, TimeUnit.SECONDS));
                }
            }
            for (var tarefa : tarefas) tarefa.get();
            if (exigirMetas) TimeUnit.NANOSECONDS.sleep(TimeUnit.SECONDS.toNanos(segundos) - (System.nanoTime() - inicio));
            assertEquals((segundos + 59) / 60 * simultaneas, concluir.size());
            assertEquals(concluir.size(), aceitar.size());
            assertEquals((segundos * consultasMinuto + 59) / 60, consultar.size());
            System.out.printf(Locale.ROOT,
                    "RNF modo=%s consultas=%d analises=%d p95GetMs=%.2f p95PostMs=%.2f p95ConclusaoObservadaMs=%.2f%n",
                    exigirMetas ? "Kafka" : "local", consultar.size(), aceitar.size(),
                    p95(consultar) / 1e6, p95(aceitar) / 1e6, p95(concluir) / 1e6);
            if (exigirMetas) assertAll(
                    () -> assertTrue(p95(consultar) < 1_000_000_000L, "RNF08/RNF09"),
                    () -> assertTrue(p95(aceitar) < 1_000_000_000L, "RNF12"));
        }
    }

    @Test
    void verificarMedidorLocalSemAfirmarDesempenhoKafka() throws Exception {
        var repo = new RepositorioPipelineMemoria();
        var dados = Path.of("dados");
        var clock = Clock.fixed(Instant.parse("2026-11-25T12:00:00Z"), ZoneOffset.UTC);
        var servico = new ServicoDemonstracaoWeb(repo, ServicoDemonstracaoWeb.criarEnviadorPipelineLocal(repo, dados, clock),
                "local", dados, Path.of("exemplos"), clock);
        try (var servidor = new ServidorWebInterlink(new InetSocketAddress("127.0.0.1", 0), servico, Path.of("assets"))) {
            servidor.iniciar();
            base = "http://127.0.0.1:" + servidor.porta();
            ensaio(2, 60, 2, false);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "rnf.kafka", matches = "true")
    void cargaSustentada() throws Exception {
        base = "http://web:8080";
        try (var http = HttpClient.newHttpClient()) {
            cliente = http;
            for (int i = 0; ; i++) {
                try {
                    assertEquals("kafka", chamar("estado", null, null).path("modoTransporte").asText());
                    break;
                } catch (java.net.ConnectException e) {
                    if (i >= 90) throw e;
                    Thread.sleep(1000);
                }
            }
        }
        ensaio(900, 40, 10, true);
    }
}
