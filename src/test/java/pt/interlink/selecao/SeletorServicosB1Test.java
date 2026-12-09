package pt.interlink.selecao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.suporte.RepositorioOfertaGtfs;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes unitários do filtro COMP02/B1 ({@link SeletorServicosB1}) com a amostra
 * {@code dados/amostra.json} (tarefa 07), a oferta completa {@code dados/map/} e
 * os exemplos {@code exemplos/186-16/MSG01.json} e {@code MSG02.json}.
 */
class SeletorServicosB1Test {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** Relógio e messageId fixos para comparar o envelope com exemplos/186-16/MSG02.json. */
    private static final Clock RELOGIO_MSG02 = Clock.fixed(Instant.parse("2026-11-25T12:00:01Z"), ZoneOffset.UTC);

    private static RepositorioOfertaGtfs amostra;
    private static JsonNode msg01;
    private static JsonNode msg02Esperada;

    @BeforeAll
    static void carregarDados() throws IOException {
        amostra = RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra.json"));
        msg01 = MAPPER.readTree(Path.of("exemplos/186-16/MSG01.json").toFile());
        msg02Esperada = MAPPER.readTree(Path.of("exemplos/186-16/MSG02.json").toFile());
    }

    @Test
    @DisplayName("Envelope da MSG02 conserva analysisId, deadlineAt e versões, com novo messageId e causationId da MSG01")
    void envelopeCoincideComExemplo() {
        SeletorServicosB1 b1 = new SeletorServicosB1(amostra, RELOGIO_MSG02, () -> "MSG-002");

        ObjectNode msg02 = b1.selecionar(msg01);

        for (String campo : List.of("messageId", "analysisId", "timestamp", "sequenceNumber", "causationId",
                "deadlineAt", "schemaVersion", "ofertaVersion", "criteriosVersion")) {
            assertEquals(msg02Esperada.path(campo), msg02.path(campo), "Campo do envelope: " + campo);
        }
        assertEquals(msg01.path("messageId").asText(), msg02.path("causationId").asText());
        assertEquals(msg02Esperada.path("payload").path("pedido"), msg02.path("payload").path("pedido"),
                "payload.pedido deve ser uma cópia do payload da MSG01");
    }

    @Test
    @DisplayName("Em 2026-06-15 (segunda-feira) seleciona 14_1 e 96_5 com as paragens de exemplos/186-16/MSG02.json")
    void selecionaViagensDoExemplo() {
        SeletorServicosB1 b1 = new SeletorServicosB1(amostra, RELOGIO_MSG02, () -> "MSG-002");

        JsonNode obtidas = b1.selecionar(msg01).path("payload").path("servicosAtivos");

        assertEquals(List.of("14_1", "96_5"), tripIds(obtidas));

        // O exemplo é um recorte ilustrativo: cada paragem do exemplo tem de existir na saída,
        // com a mesma sequência e as mesmas horas.
        for (JsonNode viagemEsperada : msg02Esperada.path("payload").path("servicosAtivos")) {
            JsonNode viagemObtida = procurarViagem(obtidas, viagemEsperada.path("tripId").asText());
            assertNotNull(viagemObtida, "Viagem em falta: " + viagemEsperada.path("tripId").asText());
            assertEquals(viagemEsperada.path("routeId"), viagemObtida.path("routeId"));
            assertEquals(viagemEsperada.path("serviceId"), viagemObtida.path("serviceId"));

            for (JsonNode paragemEsperada : viagemEsperada.path("paragens")) {
                assertTrue(contemParagem(viagemObtida.path("paragens"), paragemEsperada),
                        "Paragem do exemplo em falta na viagem " + viagemEsperada.path("tripId").asText()
                                + ": " + paragemEsperada);
            }
        }

        // A viagem segue completa (opção A): todas as paragens da oferta.
        assertEquals(44, procurarViagem(obtidas, "14_1").path("paragens").size());
        assertEquals(24, procurarViagem(obtidas, "96_5").path("paragens").size());
    }

    @Test
    @DisplayName("Exclui 96_169: o serviço 2 (sábados) está inativo em 2026-06-15, mas é selecionado num sábado")
    void excluiServicoInativo() {
        SeletorServicosB1 b1 = new SeletorServicosB1(amostra);

        List<String> segunda = tripIds(b1.selecionar(msg01).path("payload").path("servicosAtivos"));
        assertFalse(segunda.contains("96_169"), "96_169 não deve ser selecionada numa segunda-feira");

        // Mesmo pedido num sábado (2026-06-20): confirma que a exclusão se deve ao calendário.
        ObjectNode pedidoSabado = msg01.deepCopy();
        pedidoSabado.put("messageId", "MSG-001-SABADO");
        ((ObjectNode) pedidoSabado.path("payload")).put("dataAnalise", "2026-06-20");

        List<String> sabado = tripIds(b1.selecionar(pedidoSabado).path("payload").path("servicosAtivos"));
        assertEquals(List.of("96_169"), sabado);
    }

    @Test
    @DisplayName("Reentrega da mesma MSG01 devolve a mesma MSG02 sem nova seleção (idempotência)")
    void reentregaIdempotente() {
        AtomicInteger idsGerados = new AtomicInteger();
        SeletorServicosB1 b1 = new SeletorServicosB1(amostra, Clock.systemUTC(),
                () -> "MSG-002-" + idsGerados.incrementAndGet());

        ObjectNode primeira = b1.selecionar(msg01);
        ObjectNode segunda = b1.selecionar(msg01);

        assertEquals(primeira, segunda, "A reentrega deve produzir exatamente a mesma MSG02");
        assertEquals(1, idsGerados.get(), "Só deve ser gerado um messageId (uma única seleção)");
    }

    @Test
    @DisplayName("Rejeita MSG01 que pede uma ofertaVersion diferente da carregada em COMP07")
    void rejeitaVersaoDeOfertaDiferente() {
        SeletorServicosB1 b1 = new SeletorServicosB1(amostra);
        ObjectNode outraVersao = msg01.deepCopy();
        outraVersao.put("ofertaVersion", "TUB-2026-v2");

        assertThrows(IllegalArgumentException.class, () -> b1.selecionar(outraVersao));
    }

    @Test
    @DisplayName("Com a oferta completa dados/map/: 282 viagens em 2026-06-15 08:00-09:00, incluindo 14_1 e 96_5")
    void ofertaCompleta() throws IOException {
        RepositorioOfertaGtfs completa = RepositorioOfertaGtfs.carregarDePasta(Path.of("dados/map"), "TUB-2026-v1");
        SeletorServicosB1 b1 = new SeletorServicosB1(completa);

        String msg02Json = b1.selecionarJson(MAPPER.writeValueAsString(msg01));
        JsonNode obtidas = MAPPER.readTree(msg02Json).path("payload").path("servicosAtivos");

        assertEquals(282, obtidas.size());
        assertTrue(tripIds(obtidas).containsAll(List.of("14_1", "96_5")));
        assertTrue(msg02Json.length() < 1_000_000, "MSG02 deve ficar abaixo de 1 MB (limite por omissão do Kafka)");
    }

    // ---------------------------------------------------------------- auxiliares

    private static List<String> tripIds(JsonNode viagens) {
        List<String> ids = new ArrayList<>();
        viagens.forEach(v -> ids.add(v.path("tripId").asText()));
        return ids;
    }

    private static JsonNode procurarViagem(JsonNode viagens, String tripId) {
        for (JsonNode v : viagens) {
            if (v.path("tripId").asText().equals(tripId)) {
                return v;
            }
        }
        return null;
    }

    private static boolean contemParagem(JsonNode paragens, JsonNode esperada) {
        for (JsonNode p : paragens) {
            if (p.equals(esperada)) {
                return true;
            }
        }
        return false;
    }
}