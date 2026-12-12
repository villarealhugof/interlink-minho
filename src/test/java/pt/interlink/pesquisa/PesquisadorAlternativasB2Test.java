package pt.interlink.pesquisa;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import pt.interlink.suporte.TempoGtfs;

class PesquisadorAlternativasB2Test {

    private final ObjectMapper mapper = new ObjectMapper();

    private ObjectNode msg02;
    private PesquisadorAlternativasB2 pesquisador;

    @BeforeEach
    void preparar() throws Exception {

        msg02 = (ObjectNode) mapper.readTree(
                Files.readString(
                        Path.of("exemplos/186-16/MSG02.json")));

        Clock clock = Clock.fixed(
                Instant.parse("2026-11-25T12:00:02Z"),
                ZoneOffset.UTC);

        pesquisador = new PesquisadorAlternativasB2(
                clock, () -> "MSG-003");
    }

    @Test
    void deveProduzirMsg03ConformeExemplo() throws Exception {

        JsonNode esperado = mapper.readTree(
                Files.readString(
                        Path.of("exemplos/186-16/MSG03.json")));

        JsonNode resultado = pesquisador.pesquisar(msg02);

        assertEquals(esperado, resultado);
    }

    @Test
    void deveEncontrarLigacaoDireta() {

        JsonNode alternativas = pesquisador
                .pesquisar(msg02)
                .at("/payload/alternativas");

        JsonNode direta = alternativas.get(0);

        assertEquals(1, direta.path("segmentos").size());
        assertEquals(0, direta.path("transbordos").size());

        JsonNode segmento = direta.path("segmentos").get(0);

        assertEquals("14_1", segmento.path("tripId").asText());
        assertEquals("186", segmento.path("origemId").asText());
        assertEquals("16", segmento.path("destinoId").asText());

        assertEquals("08:25:00",
                segmento.path("horaPartida").asText());

        assertEquals("08:28:12",
                segmento.path("horaChegada").asText());
    }

    @Test
    void deveEncontrarLigacaoComTransbordo() {

        JsonNode alternativas = pesquisador
                .pesquisar(msg02)
                .at("/payload/alternativas");

        JsonNode alternativa = alternativas.get(1);

        JsonNode segmentos = alternativa.path("segmentos");
        JsonNode transbordos = alternativa.path("transbordos");

        assertEquals(2, segmentos.size());
        assertEquals(1, transbordos.size());

        assertEquals("14_1",
                segmentos.get(0).path("tripId").asText());

        assertEquals("96_5",
                segmentos.get(1).path("tripId").asText());

        JsonNode transbordo = transbordos.get(0);

        assertEquals("275",
                transbordo.path("paragemChegadaId").asText());

        assertEquals("275",
                transbordo.path("paragemPartidaId").asText());

        assertEquals("08:25:48",
                transbordo.path("horaChegada").asText());

        assertEquals("08:40:48",
                transbordo.path("horaPartida").asText());

        assertEquals(900, TempoGtfs.diferencaSegundos(
                transbordo.path("horaChegada").asText(),
                transbordo.path("horaPartida").asText()));

        assertEquals("08:46:00",
                segmentos.get(1)
                        .path("horaChegada").asText());
    }

    @Test
    void deveRespeitarMaximoDeZeroTransbordos() {

        ObjectNode pedido =
                (ObjectNode) msg02.at("/payload/pedido");

        pedido.put("maxTransbordos", 0);

        JsonNode alternativas = pesquisador
                .pesquisar(msg02)
                .at("/payload/alternativas");

        assertEquals(1, alternativas.size());

        assertEquals("14_1",
                alternativas.get(0)
                        .at("/segmentos/0/tripId").asText());

        assertEquals(0,
                alternativas.get(0).path("transbordos").size());
    }

    @Test
    void devePreservarEnvelopeDaMensagem() {

        JsonNode msg03 = pesquisador.pesquisar(msg02);

        for (String campo : new String[]{
                "analysisId",
                "deadlineAt",
                "schemaVersion",
                "ofertaVersion",
                "criteriosVersion"
        }) {

            assertEquals(
                    msg02.get(campo),
                    msg03.get(campo),
                    "Campo alterado: " + campo);
        }

        assertEquals(3,
                msg03.path("sequenceNumber").asInt());

        assertNotEquals(
                msg02.path("messageId").asText(),
                msg03.path("messageId").asText());

        assertEquals(
                msg02.path("messageId").asText(),
                msg03.path("causationId").asText());

        assertEquals(
                msg02.at("/payload/pedido"),
                msg03.at("/payload/pedido"));
    }

    @Test
    void deveSerIdempotentePeranteMensagemRepetida() {

        AtomicInteger chamadas = new AtomicInteger();

        PesquisadorAlternativasB2 b2 =
                new PesquisadorAlternativasB2(
                        Clock.systemUTC(),
                        () -> "MSG-" + chamadas.incrementAndGet());

        ObjectNode primeira = b2.pesquisar(msg02);
        ObjectNode segunda = b2.pesquisar(msg02);

        assertEquals(primeira, segunda);
        assertEquals(1, chamadas.get());

        // Alterar uma resposta não deve afetar
        // a mensagem guardada internamente.
        primeira.put("messageId", "ALTERADO");

        assertEquals(segunda, b2.pesquisar(msg02));
    }

    @Test
    void deveSuportarHorariosSuperioresA24Horas() {

        ObjectNode pedido =
                (ObjectNode) msg02.at("/payload/pedido");

        pedido.put("horaInicio", "24:00:00");
        pedido.put("horaFim", "25:00:00");

        for (JsonNode servico :
                msg02.at("/payload/servicosAtivos")) {

            for (JsonNode paragem : servico.path("paragens")) {

                ObjectNode p = (ObjectNode) paragem;

                for (String campo :
                        new String[]{"horaChegada", "horaPartida"}) {

                    String hora = p.path(campo).asText();

                    int horas =
                            Integer.parseInt(hora.substring(0, 2));

                    p.put(campo,
                            (horas + 16) + hora.substring(2));
                }
            }
        }

        JsonNode alternativas = pesquisador
                .pesquisar(msg02)
                .at("/payload/alternativas");

        assertEquals(2, alternativas.size());

        assertEquals("24:25:00",
                alternativas.get(0)
                        .at("/segmentos/0/horaPartida").asText());

        assertEquals("24:46:00",
                alternativas.get(1)
                        .at("/segmentos/1/horaChegada").asText());
    }

    @Test
    void deveDevolverListaVaziaSemLigacoes() {

        ObjectNode pedido =
                (ObjectNode) msg02.at("/payload/pedido");

        pedido.put("destinoId", "INEXISTENTE");

        JsonNode alternativas = pesquisador
                .pesquisar(msg02)
                .at("/payload/alternativas");

        assertTrue(alternativas.isArray());
        assertEquals(0, alternativas.size());
    }

    @Test
    void naoDeveAceitarTransbordoComPartidaAnteriorAChegada() {

        ObjectNode paragem = (ObjectNode) msg02.at(
                "/payload/servicosAtivos/1/paragens/0");

        paragem.put("horaChegada", "08:25:47");
        paragem.put("horaPartida", "08:25:47");

        JsonNode alternativas = pesquisador
                .pesquisar(msg02)
                .at("/payload/alternativas");

        assertEquals(1, alternativas.size());
        assertEquals(0,
                alternativas.get(0).path("transbordos").size());
    }

    @Test
    void deveDeixarAvaliacaoDoTempoMinimoParaB3() {

        ObjectNode paragem = (ObjectNode) msg02.at(
                "/payload/servicosAtivos/1/paragens/0");

        paragem.put("horaChegada", "08:26:00");
        paragem.put("horaPartida", "08:26:00");

        JsonNode alternativas = pesquisador
                .pesquisar(msg02)
                .at("/payload/alternativas");

        // B2 identifica a alternativa.
        // B3/B4 avaliam se os 12 segundos são suficientes.
        assertEquals(2, alternativas.size());
        assertEquals(1,
                alternativas.get(1).path("transbordos").size());
    }
        @Test
    void deveRespeitarLimiteDeDoisTransbordos()
            throws Exception {

        ObjectNode pedido =
                (ObjectNode) msg02.at("/payload/pedido");

        pedido.put("destinoId", "999");
        pedido.put("maxTransbordos", 2);

        JsonNode terceiraViagem = mapper.readTree("""
                {
                    "tripId": "VIAGEM-TESTE",
                    "routeId": "TESTE",
                    "serviceId": "1",
                    "paragens": [
                        {
                            "stopId": "16",
                            "sequencia": 1,
                            "horaChegada": "08:47:00",
                            "horaPartida": "08:47:00"
                        },
                        {
                            "stopId": "999",
                            "sequencia": 2,
                            "horaChegada": "08:50:00",
                            "horaPartida": "08:50:00"
                        }
                    ]
                }
                """);

        ((com.fasterxml.jackson.databind.node.ArrayNode)
                msg02.at("/payload/servicosAtivos"))
                .add(terceiraViagem);

        JsonNode alternativas = pesquisador
                .pesquisar(msg02)
                .at("/payload/alternativas");

        boolean encontrouDoisTransbordos = false;

        for (JsonNode alternativa : alternativas) {

            if (alternativa.path("transbordos").size() == 2) {
                encontrouDoisTransbordos = true;

                assertEquals(3,
                        alternativa.path("segmentos").size());
            }

            assertTrue(
                    alternativa.path("transbordos").size() <= 2);
        }

        assertTrue(encontrouDoisTransbordos);

        pedido.put("maxTransbordos", 1);

        msg02.put("messageId", "MSG-002-LIMITE-1");

        JsonNode alternativasLimitadas = pesquisador
                .pesquisar(msg02)
                .at("/payload/alternativas");

        assertFalse(alternativasLimitadas.isEmpty());

        for (JsonNode alternativa : alternativasLimitadas) {

            assertTrue(
                    alternativa.path("transbordos").size() <= 1);
        }
    }

    @Test
    void deveRespeitarHoraFimDoPedido() {

        ObjectNode pedido =
                (ObjectNode) msg02.at("/payload/pedido");

        pedido.put("horaFim", "08:29:00");

        JsonNode alternativas = pesquisador
                .pesquisar(msg02)
                .at("/payload/alternativas");

        assertEquals(1, alternativas.size());

        assertEquals("14_1",
                alternativas.get(0)
                        .at("/segmentos/0/tripId").asText());
    }

    @Test
    void deveRejeitarLimiteNegativoDeTransbordos() {

        ObjectNode pedido =
                (ObjectNode) msg02.at("/payload/pedido");

        pedido.put("maxTransbordos", -1);

        assertThrows(
                IllegalArgumentException.class,
                () -> pesquisador.pesquisar(msg02));
    }
}
