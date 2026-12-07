package pt.interlink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.avaliacao.AvaliadorTransbordosB3;
import pt.interlink.classificacao.ClassificadorTransbordosB4;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;
import pt.interlink.suporte.TempoGtfs;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes unitários dos filtros COMP04/B3 ({@link AvaliadorTransbordosB3}) e
 * COMP05/B4 ({@link ClassificadorTransbordosB4}) com os ficheiros reais de
 * {@code dados/} e {@code exemplos/186-16/}.
 */
class AvaliacaoEClassificacaoTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static RepositorioCriterios criteriosReais;
    private static RepositorioGeografiaPedonal geografiaReal;

    @BeforeAll
    static void carregarDadosSuporte() throws IOException {
        criteriosReais = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        geografiaReal = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));
    }

    @Test
    @DisplayName("Caso de referência 186 -> 16: MSG03 -> B3 -> MSG04 -> B4 -> MSG05 coincide integralmente com os anexos")
    void casoReferenciaCoincideComExemplosOficiais() throws IOException {
        JsonNode msg03 = MAPPER.readTree(Path.of("exemplos/186-16/MSG03.json").toFile());
        JsonNode msg04Esperada = MAPPER.readTree(Path.of("exemplos/186-16/MSG04.json").toFile());
        JsonNode msg05Esperada = MAPPER.readTree(Path.of("exemplos/186-16/MSG05.json").toFile());

        // Relógios e IDs fixos apenas para confirmar correspondência exata campo a campo com os anexos
        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(
                criteriosReais,
                geografiaReal,
                Clock.fixed(Instant.parse("2026-11-25T12:00:03Z"), ZoneOffset.UTC),
                () -> "MSG-004"
        );
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(
                criteriosReais,
                Clock.fixed(Instant.parse("2026-11-25T12:00:04Z"), ZoneOffset.UTC),
                () -> "MSG-005"
        );

        ObjectNode msg04Obtida = b3.avaliar(msg03);
        assertEquals(msg04Esperada, msg04Obtida, "A saída de B3 deve coincidir com exemplos/186-16/MSG04.json");

        ObjectNode msg05Obtida = b4.classificar(msg04Obtida);
        assertEquals(msg05Esperada, msg05Obtida, "A saída de B4 deve coincidir com exemplos/186-16/MSG05.json");

        // Verificações explícitas dos requisitos funcionais do caso de referência
        JsonNode transbordo = msg05Obtida.path("payload").path("alternativas").get(1).path("transbordos").get(0);
        assertEquals(900, transbordo.path("tempoDisponivelSeg").asInt());
        assertEquals(120, transbordo.path("tempoMinimoSeg").asInt());
        assertEquals(0, transbordo.path("tempoPedonalSeg").asInt());
        assertTrue(transbordo.path("percursoVerificavel").asBoolean());
        assertEquals("VIAVEL", transbordo.path("classificacao").asText());
        assertFalse(transbordo.path("esperaProlongada").asBoolean());
    }

    @Test
    @DisplayName("Lacuna de percurso pedonal entre paragens diferentes produz NAO_AVALIAVEL com justificação sem interromper o fluxo")
    void lacunaPedonalProduzNaoAvaliavel() throws IOException {
        ObjectNode msg03 = (ObjectNode) MAPPER.readTree(Path.of("exemplos/186-16/MSG03.json").toFile());
        // Altera a paragem de partida para uma paragem diferente sem percurso registado em COMP08
        ObjectNode tr = (ObjectNode) msg03.path("payload").path("alternativas").get(1).path("transbordos").get(0);
        tr.put("paragemPartidaId", "999");

        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criteriosReais, geografiaReal);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criteriosReais);

        ObjectNode msg04 = b3.avaliar(msg03);
        ObjectNode msg05 = b4.classificar(msg04);

        // Cadeia de rastreabilidade mantida normalmente
        assertEquals(msg03.path("analysisId").asText(), msg05.path("analysisId").asText());
        assertEquals(msg04.path("messageId").asText(), msg05.path("causationId").asText());
        assertEquals(5, msg05.path("sequenceNumber").asInt());

        JsonNode trFinal = msg05.path("payload").path("alternativas").get(1).path("transbordos").get(0);
        assertEquals(900, trFinal.path("tempoDisponivelSeg").asInt());
        assertTrue(trFinal.path("tempoPedonalSeg").isNull(), "tempoPedonalSeg deve ser null quando desconhecido");
        assertFalse(trFinal.path("percursoVerificavel").asBoolean());
        assertEquals(RepositorioGeografiaPedonal.LACUNA_PERCURSO_DESCONHECIDO, trFinal.path("lacunasDados").get(0).asText());
        assertEquals("NAO_AVALIAVEL", trFinal.path("classificacao").asText());
        assertTrue(trFinal.path("esperaProlongada").isNull(), "esperaProlongada deve ser null em NAO_AVALIAVEL");
        assertTrue(trFinal.path("justificacao").asText().contains(RepositorioGeografiaPedonal.LACUNA_PERCURSO_DESCONHECIDO));
    }

    @Test
    @DisplayName("Tempo disponível inferior ao mínimo (ex.: 90 s < 120 s) produz INVIAVEL e esperaProlongada=false")
    void tempoInsuficienteProduzInviavel() throws IOException {
        ObjectNode msg03 = (ObjectNode) MAPPER.readTree(Path.of("exemplos/186-16/MSG03.json").toFile());
        ObjectNode tr = (ObjectNode) msg03.path("payload").path("alternativas").get(1).path("transbordos").get(0);
        tr.put("horaChegada", "08:25:00");
        tr.put("horaPartida", "08:26:30"); // 90 segundos

        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criteriosReais, geografiaReal);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criteriosReais);

        ObjectNode msg05 = b4.classificar(b3.avaliar(msg03));
        JsonNode trFinal = msg05.path("payload").path("alternativas").get(1).path("transbordos").get(0);

        assertEquals(90, trFinal.path("tempoDisponivelSeg").asInt());
        assertEquals("INVIAVEL", trFinal.path("classificacao").asText());
        assertFalse(trFinal.path("esperaProlongada").asBoolean());
    }

    @Test
    @DisplayName("Tempo disponível superior ao limiar (ex.: 1500 s > 1200 s) mantém VIAVEL e ativa esperaProlongada=true (RB04)")
    void esperaAcimaDoLimiarAtivaEsperaProlongada() throws IOException {
        ObjectNode msg03 = (ObjectNode) MAPPER.readTree(Path.of("exemplos/186-16/MSG03.json").toFile());
        ObjectNode tr = (ObjectNode) msg03.path("payload").path("alternativas").get(1).path("transbordos").get(0);
        tr.put("horaChegada", "08:00:00");
        tr.put("horaPartida", "08:25:00"); // 1500 segundos

        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criteriosReais, geografiaReal);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criteriosReais);

        ObjectNode msg05 = b4.classificar(b3.avaliar(msg03));
        JsonNode trFinal = msg05.path("payload").path("alternativas").get(1).path("transbordos").get(0);

        assertEquals(1500, trFinal.path("tempoDisponivelSeg").asInt());
        assertEquals("VIAVEL", trFinal.path("classificacao").asText());
        assertTrue(trFinal.path("esperaProlongada").asBoolean());
    }

    @Test
    @DisplayName("Percurso pedonal verificável entre paragens diferentes soma tempoMinimoSeg + tempoPedonalSeg sem dupla contabilização")
    void percursoPedonalVerificavelEntreParagensDiferentes() throws IOException {
        RepositorioGeografiaPedonal geoComPercurso = new RepositorioGeografiaPedonal(
                0,
                Map.of(RepositorioGeografiaPedonal.chave("275", "276"), 180)
        );
        ObjectNode msg03 = (ObjectNode) MAPPER.readTree(Path.of("exemplos/186-16/MSG03.json").toFile());
        ObjectNode tr = (ObjectNode) msg03.path("payload").path("alternativas").get(1).path("transbordos").get(0);
        tr.put("paragemPartidaId", "276");
        tr.put("horaChegada", "08:25:00");
        tr.put("horaPartida", "08:29:00"); // 240 s < 120 s (mínimo) + 180 s (pedonal) = 300 s

        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criteriosReais, geoComPercurso);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criteriosReais);

        ObjectNode msg05 = b4.classificar(b3.avaliar(msg03));
        JsonNode trFinal = msg05.path("payload").path("alternativas").get(1).path("transbordos").get(0);

        assertEquals(240, trFinal.path("tempoDisponivelSeg").asInt());
        assertEquals(180, trFinal.path("tempoPedonalSeg").asInt());
        assertTrue(trFinal.path("percursoVerificavel").asBoolean());
        assertEquals("INVIAVEL", trFinal.path("classificacao").asText());
    }

    @Test
    @DisplayName("Par real de Braga em dados/geografia_pedonal.json (275 -> 1557, 99 s) é avaliado com fonte OSM-OSRM-foot")
    void parRealDeBragaNoFicheiroGeografiaPedonal() throws IOException {
        ObjectNode msg03 = (ObjectNode) MAPPER.readTree(Path.of("exemplos/186-16/MSG03.json").toFile());
        ObjectNode tr = (ObjectNode) msg03.path("payload").path("alternativas").get(1).path("transbordos").get(0);
        // Par real pré-calculado pelo OpenStreetMap: 275 (CARMO (MERCADO)) -> 1557 (CARMO), 118.6 m -> 99 s
        tr.put("paragemChegadaId", "275");
        tr.put("paragemPartidaId", "1557");
        tr.put("horaChegada", "08:25:00");
        tr.put("horaPartida", "08:30:00"); // 300 s >= 120 s (mínimo) + 99 s (pedonal) = 219 s -> VIAVEL

        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criteriosReais, geografiaReal);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criteriosReais);

        ObjectNode msg05 = b4.classificar(b3.avaliar(msg03));
        JsonNode trFinal = msg05.path("payload").path("alternativas").get(1).path("transbordos").get(0);

        assertEquals(300, trFinal.path("tempoDisponivelSeg").asInt());
        assertEquals(99, trFinal.path("tempoPedonalSeg").asInt());
        assertTrue(trFinal.path("percursoVerificavel").asBoolean());
        assertEquals("VIAVEL", trFinal.path("classificacao").asText());
        assertFalse(trFinal.path("esperaProlongada").asBoolean());
        assertEquals("OSM-OSRM-foot", trFinal.path("fontes").get(2).asText());
    }

    @Test
    @DisplayName("Horários GTFS acima das 24:00:00 são calculados corretamente")
    void horariosGtfsAposMeiaNoite() {
        assertEquals(900, TempoGtfs.diferencaSegundos("23:55:00", "24:10:00"));
        assertEquals(-300, TempoGtfs.diferencaSegundos("24:15:00", "24:10:00"));
    }
}
