package pt.interlink.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.persistencia.RepositorioPipelineMemoria;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes integrados HTTP dos endpoints de COMP01, COMP06, Reavaliação Realtime e assets estáticos
 * da interface Vue.js de demonstração (tarefas 26, 27 e 28).
 */
class ServidorWebInterlinkTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ServidorWebInterlink servidor;
    private static HttpClient client;
    private static String baseUrl;

    @BeforeAll
    static void iniciarServidor() throws Exception {
        Path dados = Path.of("dados");
        Path exemplos = Path.of("exemplos");
        Path assets = Path.of("assets");
        Clock clock = Clock.fixed(Instant.parse("2026-11-25T12:00:00Z"), ZoneOffset.UTC);

        RepositorioPipelineMemoria repositorio = new RepositorioPipelineMemoria();
        ServicoDemonstracaoWeb.EnviadorMsg01 enviadorLocal =
                ServicoDemonstracaoWeb.criarEnviadorPipelineLocal(repositorio, dados, clock);

        ServicoDemonstracaoWeb servico = new ServicoDemonstracaoWeb(
                repositorio,
                enviadorLocal,
                "local",
                dados,
                exemplos,
                clock
        );

        servidor = new ServidorWebInterlink(new InetSocketAddress("127.0.0.1", 0), servico, assets);
        servidor.iniciar();

        client = HttpClient.newHttpClient();
        baseUrl = "http://127.0.0.1:" + servidor.porta();
    }

    @AfterAll
    static void encerrarServidor() {
        if (servidor != null) {
            servidor.close();
        }
    }

    @Test
    @DisplayName("Deve servir SPA Vue.js em / e logótipo institucional Pentágono Urbano em /assets/")
    void deveServirSpaELogotipoInstitucional() throws Exception {
        HttpResponse<String> indexResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, indexResp.statusCode());
        assertTrue(indexResp.headers().firstValue("Content-Type").orElse("").contains("text/html"));
        assertTrue(indexResp.body().contains("<div id=\"app\"></div>"));

        HttpResponse<byte[]> logoResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/assets/pentagono-urbano-logo.png")).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray()
        );
        assertEquals(200, logoResp.statusCode());
        assertEquals("image/png", logoResp.headers().firstValue("Content-Type").orElse(""));
        assertTrue(logoResp.body().length > 1000, "O logótipo PNG deve ter conteúdo binário válido");
        // Assinatura PNG: 0x89 'P' 'N' 'G'
        assertEquals((byte) 0x89, logoResp.body()[0]);
        assertEquals((byte) 'P', logoResp.body()[1]);
        assertEquals((byte) 'N', logoResp.body()[2]);
        assertEquals((byte) 'G', logoResp.body()[3]);
    }

    @Test
    @DisplayName("GET /api/estado e GET /api/paragens expõem catálogo TUB legível (RNF05) e metadados da captura")
    void deveExporEstadoSistemaECatalogoParagensLegivel() throws Exception {
        HttpResponse<String> estadoResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/estado")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, estadoResp.statusCode());
        JsonNode estado = MAPPER.readTree(estadoResp.body());
        assertEquals("OK", estado.path("status").asText());
        assertEquals("TUB-2026-v1", estado.path("ofertaPlaneadaVersion").asText());
        assertEquals("1.0", estado.path("criteriosVersion").asText());
        assertEquals(1999, estado.path("totalParagensCatalogadas").asInt());
        assertTrue(estado.path("capturaRealtime").path("instanteLocal").asText().contains("2026-10-19 17:27:08 WEST"));
        assertEquals(70, estado.path("capturaRealtime").path("totalAtualizacoesViagem").asInt());

        HttpResponse<String> paragensResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/paragens?q=186&limit=20")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, paragensResp.statusCode());
        JsonNode paragens = MAPPER.readTree(paragensResp.body()).path("paragens");
        assertTrue(paragens.isArray() && !paragens.isEmpty());
        assertEquals("186", paragens.get(0).path("stopId").asText());
        assertFalse(paragens.get(0).path("nome").asText().isBlank(), "Deve expor nome legível da paragem 186");
    }

    @Test
    @DisplayName("Incremento 1 via HTTP: POST /api/analises (186 -> 16) e GET /api/analises/{id} devolvem resultado enriquecido")
    void deveSubmeterEConsultarAnalisePlaneada186Para16() throws Exception {
        String payload = """
                {
                  "origemId": "186",
                  "destinoId": "16",
                  "dataAnalise": "2026-06-15",
                  "horaInicio": "08:00:00",
                  "horaFim": "09:00:00",
                  "maxTransbordos": 1,
                  "ofertaVersion": "TUB-2026-v1",
                  "criteriosVersion": "1.0"
                }
                """;

        HttpResponse<String> postResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/analises"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(201, postResp.statusCode());
        JsonNode criado = MAPPER.readTree(postResp.body());
        String analysisId = criado.path("analise").path("analysisId").asText();
        assertFalse(analysisId.isBlank());
        assertEquals("Concluída", criado.path("analise").path("estado").asText());

        HttpResponse<String> detResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/analises/" + analysisId)).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, detResp.statusCode());
        JsonNode det = MAPPER.readTree(detResp.body());
        JsonNode resultado = det.path("resultado");
        assertEquals("OFERTA_PLANEADA_GTFS_SCHEDULE", resultado.path("naturezaDados").asText());
        assertEquals("TUB-2026-v1", resultado.path("ofertaVersion").asText());
        assertEquals("1.0", resultado.path("criteriosVersion").asText());
        assertFalse(resultado.path("pedido").path("origemNome").asText().isBlank());
        assertFalse(resultado.path("pedido").path("destinoNome").asText().isBlank());

        JsonNode alternativas = resultado.path("alternativas");
        assertTrue(alternativas.size() >= 2, "Caso 186 -> 16 deve conter ligação direta e com transbordo");

        boolean encontrouDireta14_1 = StreamSupport.stream(alternativas.spliterator(), false)
                .anyMatch(a -> a.path("transbordos").isEmpty()
                        && "14_1".equals(a.path("segmentos").path(0).path("tripId").asText()));
        assertTrue(encontrouDireta14_1, "Deve incluir alternativa direta na viagem 14_1");

        JsonNode transbordo96_5 = StreamSupport.stream(alternativas.spliterator(), false)
                .filter(a -> a.path("transbordos").size() == 1)
                .map(a -> a.path("transbordos").get(0))
                .filter(t -> "14_1".equals(t.path("tripChegadaId").asText())
                        && "96_5".equals(t.path("tripPartidaId").asText())
                        && "275".equals(t.path("paragemChegadaId").asText()))
                .findFirst()
                .orElse(null);

        assertNotNull(transbordo96_5, "Deve incluir transbordo 14_1 -> 96_5 na paragem 275");
        assertEquals(900, transbordo96_5.path("tempoDisponivelSeg").asInt());
        assertEquals(120, transbordo96_5.path("tempoMinimoSeg").asInt());
        assertEquals("VIAVEL", transbordo96_5.path("classificacao").asText());
        assertFalse(transbordo96_5.path("esperaProlongada").asBoolean());

        // Pedido inválido (origem == destino) deve devolver HTTP 400
        String invalido = """
                {
                  "origemId": "186",
                  "destinoId": "186",
                  "dataAnalise": "2026-06-15",
                  "horaInicio": "08:00:00",
                  "horaFim": "09:00:00",
                  "maxTransbordos": 1
                }
                """;
        HttpResponse<String> erroResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/analises"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(invalido))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(400, erroResp.statusCode());
    }

    @Test
    @DisplayName("Incremento 2 via HTTP: POST /api/realtime/reavaliar executa RT01–RT03 com intervalo negativo e RB09")
    void deveExecutarEConsultarReavaliacaoRealtimeCompleta() throws Exception {
        HttpResponse<String> postResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/realtime/reavaliar"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"cenario\":\"TODOS\"}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, postResp.statusCode());
        JsonNode executados = MAPPER.readTree(postResp.body()).path("executados");
        assertEquals(5, executados.size());

        // RT01: 19_79 -> 87_534 com dados suficientes (+512 s planeado, +604 s previsto)
        JsonNode rt01 = executados.get(0);
        assertTrue(rt01.path("dadosOperacionaisSuficientes").asBoolean());
        assertEquals(512, rt01.path("tempoPlaneadoSeg").asInt());
        assertEquals(604, rt01.path("tempoPrevistoSeg").asInt());
        assertEquals("VIAVEL", rt01.path("classificacaoPlaneada").asText());
        assertEquals("VIAVEL", rt01.path("classificacaoPrevista").asText());

        // RT02a e RT02b: RB09 sem mascarar horário planeado como previsão
        JsonNode rt02a = executados.get(1);
        assertFalse(rt02a.path("dadosOperacionaisSuficientes").asBoolean());
        assertTrue(rt02a.path("horaPartidaPrevista").isNull());
        assertTrue(rt02a.path("classificacaoPrevista").isNull());
        assertEquals("VIAVEL", rt02a.path("classificacaoPlaneada").asText());

        JsonNode rt02b = executados.get(2);
        assertFalse(rt02b.path("dadosOperacionaisSuficientes").asBoolean());
        assertTrue(rt02b.path("classificacaoPrevista").isNull());

        // RT03b: 85_27 -> 90_260 com intervalo negativo -833 s
        JsonNode rt03b = executados.get(4);
        assertTrue(rt03b.path("dadosOperacionaisSuficientes").asBoolean());
        assertEquals(207, rt03b.path("tempoPlaneadoSeg").asInt());
        assertEquals(-833, rt03b.path("tempoPrevistoSeg").asInt());
        assertEquals("VIAVEL", rt03b.path("classificacaoPlaneada").asText());
        assertEquals("INVIAVEL", rt03b.path("classificacaoPrevista").asText());
    }

    @Test
    @DisplayName("Diagnóstico HTTP: simulações T03, T05 e envelope danificado preservam idempotência e registam rejeições")
    void deveSimularCenariosDiagnosticoT03ET05() throws Exception {
        HttpResponse<String> t03Resp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/diagnostico/simular-t03"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, t03Resp.statusCode());
        JsonNode t03 = MAPPER.readTree(t03Resp.body());
        assertEquals("DUPLICADA_PRESERVADA", t03.path("decisao").asText());
        assertEquals(1, t03.path("contagemResultadosPersistidos").asInt());

        HttpResponse<String> t05Resp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/diagnostico/simular-t05"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, t05Resp.statusCode());
        JsonNode t05 = MAPPER.readTree(t05Resp.body());
        assertEquals("EXPIRADA_REJEITADA", t05.path("decisao").asText());
        assertEquals("Expirada", t05.path("estadoFinal").asText());
        assertEquals("PRAZO_EXPIRADO", t05.path("code").asText());
        assertEquals(0, t05.path("contagemResultadosPersistidos").asInt());

        HttpResponse<String> danificadoResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/diagnostico/simular-danificado"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{}"))
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, danificadoResp.statusCode());
        JsonNode dan = MAPPER.readTree(danificadoResp.body());
        assertEquals("ENVELOPE_DANIFICADO_REJEITADO", dan.path("decisao").asText());
        assertEquals("CONTRATO_INVALIDO", dan.path("code").asText());
        assertEquals(dan.path("errorId").asText(), dan.path("chaveKafka").asText());

        HttpResponse<String> diagResp = client.send(
                HttpRequest.newBuilder(URI.create(baseUrl + "/api/diagnostico")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertEquals(200, diagResp.statusCode());
        JsonNode diag = MAPPER.readTree(diagResp.body());
        assertTrue(diag.path("diagnosticosRejeitados").size() >= 2);
    }
}
