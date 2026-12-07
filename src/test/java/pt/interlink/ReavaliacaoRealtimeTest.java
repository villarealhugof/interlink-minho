package pt.interlink;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.avaliacao.AvaliadorRealtimeB3;
import pt.interlink.classificacao.ClassificadorRealtimeB4;
import pt.interlink.suporte.PrevisaoOperacionalTransbordo;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes unitários do Incremento 2 — Reavaliação de transbordos com GTFS Realtime (RF14 e RF15).
 *
 * <p>Cobre os três cenários obrigatórios definidos em {@code docs/integracao.md} (RT01, RT02 e RT03),
 * utilizando horários reais extraídos da captura {@code dados/realtime/trip_updates (2).pb}
 * de {@code 2026-10-19} ({@code header.timestamp = 2026-10-19T16:27:08Z}, hora local WEST)
 * na paragem {@code 275} (Carmo / Mercado).</p>
 */
class ReavaliacaoRealtimeTest {

    private static final String INSTANTE_CAPTURA_OUTUBRO = "2026-10-19T16:27:08Z";
    private static final String ORIGEM_CAPTURA_REAL = "REPRODUCAO_CAPTURA_REAL_2026-10-19";

    private static AvaliadorRealtimeB3 b3Realtime;
    private static ClassificadorRealtimeB4 b4Realtime;

    @BeforeAll
    static void preparar() throws IOException {
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        RepositorioGeografiaPedonal geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));
        b3Realtime = new AvaliadorRealtimeB3(criterios, geografia);
        b4Realtime = new ClassificadorRealtimeB4(criterios);
    }

    @Test
    @DisplayName("RT01 (previsões disponíveis): 19_79 -> 87_534 na paragem 275 mantém-se VIAVEL (512 s planeados vs 604 s previstos)")
    void rt01PrevisoesDisponiveisMantemViabilidade() {
        PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                "275", "275",
                "19_79", "87_534",
                "2026-10-19",
                "17:29:18", "17:37:50", // planeado: +512 s
                "17:30:09", "17:40:13", // previsto na captura 16:27:08Z (WEST): +604 s
                false,
                "TUB-2026-v1", "1.0",
                INSTANTE_CAPTURA_OUTUBRO,
                ORIGEM_CAPTURA_REAL
        );

        ObjectNode resultado = b4Realtime.classificar(b3Realtime.avaliar(entrada));

        assertTrue(resultado.path("dadosOperacionaisSuficientes").asBoolean());
        assertEquals(512, resultado.path("tempoPlaneadoSeg").asInt());
        assertEquals(604, resultado.path("tempoPrevistoSeg").asInt());
        assertEquals("VIAVEL", resultado.path("classificacaoPlaneada").asText());
        assertEquals("VIAVEL", resultado.path("classificacaoPrevista").asText());
        assertFalse(resultado.path("esperaProlongadaPlaneada").asBoolean());
        assertFalse(resultado.path("esperaProlongadaPrevista").asBoolean());
        assertEquals(INSTANTE_CAPTURA_OUTUBRO, resultado.path("instanteCaptura").asText());
        assertEquals("1.0", resultado.path("criteriosVersion").asText());
    }

    @Test
    @DisplayName("RT02a (previsão em falta): preserva análise planeada e não apresenta horário planeado como previsão")
    void rt02PrevisaoEmFaltaPreservaAnalisePlaneada() {
        PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                "275", "275",
                "19_79", "87_534",
                "2026-10-19",
                "17:29:18", "17:37:50", // planeado: +512 s
                "17:30:09", null,       // falta a previsão de partida da 2.ª viagem
                false,
                "TUB-2026-v1", "1.0",
                INSTANTE_CAPTURA_OUTUBRO,
                "CENARIO_SINTETICO_PREVISAO_EM_FALTA"
        );

        ObjectNode resultado = b4Realtime.classificar(b3Realtime.avaliar(entrada));

        assertFalse(resultado.path("dadosOperacionaisSuficientes").asBoolean());
        assertEquals(512, resultado.path("tempoPlaneadoSeg").asInt());
        assertTrue(resultado.path("tempoPrevistoSeg").isNull(), "Não deve calcular intervalo previsto se faltar previsão");
        assertTrue(resultado.path("horaPartidaPrevista").isNull(), "Não deve substituir horário planeado por previsão");
        assertEquals("VIAVEL", resultado.path("classificacaoPlaneada").asText());
        assertTrue(resultado.path("classificacaoPrevista").isNull());
        assertEquals(
                AvaliadorRealtimeB3.MOTIVO_PREVISAO_PARTIDA_EM_FALTA,
                resultado.path("motivosIndisponibilidadeOperacional").get(0).asText()
        );
        assertTrue(resultado.path("justificacaoComparativa").asText().contains("Análise planeada preservada"));
    }

    @Test
    @DisplayName("RT02b (correspondência ambígua com a oferta): preserva análise planeada e sinaliza ambiguidade")
    void rt02CorrespondenciaAmbiguaPreservaAnalisePlaneada() {
        PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                "275", "275",
                "24_172", "87_534",
                "2026-10-19",
                "17:29:24", "17:37:50",
                "17:41:22", "17:40:13",
                true, // ex.: divergência de stop_sequence detetada em 24_172 (seq=23 no .pb vs seq=22 no estático)
                "TUB-2026-v1", "1.0",
                INSTANTE_CAPTURA_OUTUBRO,
                ORIGEM_CAPTURA_REAL
        );

        ObjectNode resultado = b4Realtime.classificar(b3Realtime.avaliar(entrada));

        assertFalse(resultado.path("dadosOperacionaisSuficientes").asBoolean());
        assertTrue(resultado.path("tempoPrevistoSeg").isNull());
        assertEquals("VIAVEL", resultado.path("classificacaoPlaneada").asText());
        assertTrue(resultado.path("classificacaoPrevista").isNull());
        assertEquals(
                AvaliadorRealtimeB3.MOTIVO_CORRESPONDENCIA_AMBIGUA,
                resultado.path("motivosIndisponibilidadeOperacional").get(0).asText()
        );
    }

    @Test
    @DisplayName("RT03a (intervalo positivo insuficiente): 95_32 -> 40_130 em 275 passa de VIAVEL (+1237 s) para INVIAVEL (+88 s)")
    void rt03IntervaloPositivoInsuficientePassaAInviavel() {
        PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                "275", "275",
                "95_32", "40_130",
                "2026-10-19",
                "17:22:50", "17:43:27", // planeado: +1237 s (VIAVEL, esperaProlongada=true)
                "17:37:11", "17:38:39", // previsto: +88 s (< 120 s -> INVIAVEL)
                false,
                "TUB-2026-v1", "1.0",
                INSTANTE_CAPTURA_OUTUBRO,
                ORIGEM_CAPTURA_REAL
        );

        ObjectNode resultado = b4Realtime.classificar(b3Realtime.avaliar(entrada));

        assertTrue(resultado.path("dadosOperacionaisSuficientes").asBoolean());
        assertEquals(1237, resultado.path("tempoPlaneadoSeg").asInt());
        assertEquals(88, resultado.path("tempoPrevistoSeg").asInt());
        assertEquals("VIAVEL", resultado.path("classificacaoPlaneada").asText());
        assertTrue(resultado.path("esperaProlongadaPlaneada").asBoolean());
        assertEquals("INVIAVEL", resultado.path("classificacaoPrevista").asText());
        assertFalse(resultado.path("esperaProlongadaPrevista").asBoolean());
    }

    @Test
    @DisplayName("RT03b (intervalo negativo / perda de ligação): 85_27 -> 90_260 em 275 guarda -833 s e explica perda da ligação")
    void rt03IntervaloNegativoGuardaValorEExplicaPerdaLigacao() {
        PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                "275", "275",
                "85_27", "90_260",
                "2026-10-19",
                "17:35:42", "17:39:09", // planeado: +207 s (VIAVEL)
                "18:00:26", "17:46:33", // previsto: -833 s (INVIAVEL — perda de ligação)
                false,
                "TUB-2026-v1", "1.0",
                INSTANTE_CAPTURA_OUTUBRO,
                ORIGEM_CAPTURA_REAL
        );

        ObjectNode resultado = b4Realtime.classificar(b3Realtime.avaliar(entrada));

        assertTrue(resultado.path("dadosOperacionaisSuficientes").asBoolean());
        assertEquals(207, resultado.path("tempoPlaneadoSeg").asInt());
        assertEquals(-833, resultado.path("tempoPrevistoSeg").asInt(), "O intervalo negativo deve ser guardado");
        assertEquals("VIAVEL", resultado.path("classificacaoPlaneada").asText());
        assertEquals("INVIAVEL", resultado.path("classificacaoPrevista").asText());
        assertTrue(resultado.path("justificacaoComparativa").asText().contains("ligação perdida"));
    }
}
