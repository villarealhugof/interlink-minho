package pt.interlink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.avaliacao.AvaliadorRealtimeB3;
import pt.interlink.classificacao.ClassificadorRealtimeB4;
import pt.interlink.persistencia.PersistenciaRealtimeComp06;
import pt.interlink.persistencia.RepositorioPipelineMemoria;
import pt.interlink.persistencia.ResultadoRealtimePersistido;
import pt.interlink.pesquisa.PesquisadorAlternativasB2;
import pt.interlink.realtime.CapturaRealtime;
import pt.interlink.realtime.LeitorGtfsRealtime;
import pt.interlink.selecao.SeletorServicosB1;
import pt.interlink.suporte.PrevisaoOperacionalTransbordo;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;
import pt.interlink.suporte.RepositorioOfertaGtfs;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes unitários e de integração funcional do Incremento 2 — Reavaliação de transbordos
 * com GTFS Realtime (RF14 e RF15, tarefas 24 e 25).
 *
 * <p>Cobre os três cenários obrigatórios definidos em {@code docs/integracao.md} (RT01, RT02 e RT03),
 * incluindo o fluxo completo sobre os pares reais de outubro entregues por B2
 * ({@code 19_79 -> 87_534} e {@code 85_27 -> 90_260} na paragem {@code 275}), a descodificação
 * real de {@code dados/realtime/trip_updates (2).pb} e a confirmação do contrato de persistência
 * e reprodutibilidade com COMP06 ({@link PersistenciaRealtimeComp06}).</p>
 */
class ReavaliacaoRealtimeTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String INSTANTE_CAPTURA_OUTUBRO = "2026-10-19T16:27:08Z";
    private static final String ORIGEM_CAPTURA_REAL = "REPRODUCAO_CAPTURA_REAL_2026-10-19";
    private static final String OFERTA_OUTUBRO = "TUB-2026-v1-amostra-20261019";

    private static AvaliadorRealtimeB3 b3Realtime;
    private static ClassificadorRealtimeB4 b4Realtime;
    private static RepositorioOfertaGtfs amostraOutubro;
    private static RepositorioOfertaGtfs ofertaCompletaMap;
    private static CapturaRealtime capturaOutubro;

    @BeforeAll
    static void preparar() throws IOException {
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        RepositorioGeografiaPedonal geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));
        b3Realtime = new AvaliadorRealtimeB3(criterios, geografia);
        b4Realtime = new ClassificadorRealtimeB4(criterios);
        amostraOutubro = RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra_2026-10-19.json"));
        ofertaCompletaMap = RepositorioOfertaGtfs.carregarDePasta(Path.of("dados/map"), "TUB-2026-v1");
        capturaOutubro = new LeitorGtfsRealtime().ler(
                Path.of("dados/realtime/trip_updates (2).pb"),
                ORIGEM_CAPTURA_REAL
        );
    }

    private static JsonNode pesquisarMsg03Outubro(
            String analysisId,
            String origemId,
            String destinoId,
            String horaInicio,
            String horaFim
    ) throws IOException {
        ObjectNode msg01 = (ObjectNode) MAPPER.readTree(Path.of("exemplos/186-16/MSG01.json").toFile());
        msg01.put("analysisId", analysisId);
        msg01.put("messageId", "MSG01-" + analysisId);
        msg01.put("ofertaVersion", OFERTA_OUTUBRO);

        ObjectNode pedido = (ObjectNode) msg01.path("payload");
        pedido.put("origemId", origemId);
        pedido.put("destinoId", destinoId);
        pedido.put("dataAnalise", "2026-10-19");
        pedido.put("horaInicio", horaInicio);
        pedido.put("horaFim", horaFim);
        pedido.put("maxTransbordos", 1);

        JsonNode msg02 = new SeletorServicosB1(amostraOutubro).selecionar(msg01);
        return new PesquisadorAlternativasB2().pesquisar(msg02);
    }

    @Test
    @DisplayName("RT01 (previsões disponíveis): 19_79 -> 87_534 na paragem 275 mantém-se VIAVEL (512 s planeados vs 604 s previstos)")
    void rt01PrevisoesDisponiveisMantemViabilidade() {
        PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                "275", "275",
                "19_79", "87_534",
                "2026-10-19",
                "17:29:18", "17:37:50",
                "17:30:09", "17:40:13",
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
                "17:29:18", "17:37:50",
                "17:30:09", null,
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
                true,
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
                "17:22:50", "17:43:27",
                "17:37:11", "17:38:39",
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
                "17:35:42", "17:39:09",
                "18:00:26", "17:46:33",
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

    @Test
    @DisplayName("Integração B1 -> B2 -> B3 -> B4 -> COMP06 (RT01 real de 2026-10-19): par 19_79 -> 87_534 (1423 -> 1829)")
    void rt01FluxoCompletoDesdeMsg03DeB2AteComp06() throws IOException {
        JsonNode msg03 = pesquisarMsg03Outubro("ANA-B2-RT01", "1423", "1829", "17:27:00", "18:00:00");

        ObjectNode avaliadoB3 = b3Realtime.avaliarTransbordoDeMsg03(
                msg03, "19_79", "87_534", "275", amostraOutubro, capturaOutubro
        );
        ObjectNode classificadoB4 = b4Realtime.classificar(avaliadoB3);

        PersistenciaRealtimeComp06 comp06Rt = new PersistenciaRealtimeComp06(
                new RepositorioPipelineMemoria(),
                Clock.fixed(Instant.parse("2026-10-19T16:28:00Z"), ZoneOffset.UTC),
                () -> "RT-B2-001"
        );
        ResultadoRealtimePersistido persistido = comp06Rt.persistir("ANA-B2-RT01", classificadoB4);

        assertEquals("17:29:18", persistido.horaChegadaPlaneada());
        assertEquals("17:37:50", persistido.horaPartidaPlaneada());
        assertEquals("17:30:09", persistido.horaChegadaPrevista());
        assertEquals("17:40:13", persistido.horaPartidaPrevista());
        assertEquals(512, persistido.tempoPlaneadoSeg());
        assertEquals(604, persistido.tempoPrevistoSeg());
        assertEquals("VIAVEL", persistido.classificacaoPlaneada());
        assertEquals("VIAVEL", persistido.classificacaoPrevista());
        assertEquals("1.0", persistido.criteriosVersion());
        assertEquals(Instant.parse(INSTANTE_CAPTURA_OUTUBRO), persistido.instanteCaptura());
        assertTrue(persistido.dadosOperacionaisSuficientes());
        assertEquals(classificadoB4, comp06Rt.reproduzirDocumentoEstruturado("RT-B2-001").orElseThrow());
    }

    @Test
    @DisplayName("Integração B1 -> B2 -> B3 -> B4 -> COMP06 (RT03 real de 2026-10-19): par 85_27 -> 90_260 (12 -> 15) com -833 s")
    void rt03FluxoCompletoDesdeMsg03DeB2AteComp06() throws IOException {
        JsonNode msg03 = pesquisarMsg03Outubro("ANA-B2-RT03", "12", "15", "17:30:00", "18:00:00");

        ObjectNode avaliadoB3 = b3Realtime.avaliarTransbordoDeMsg03(
                msg03, "85_27", "90_260", "275", amostraOutubro, capturaOutubro
        );
        ObjectNode classificadoB4 = b4Realtime.classificar(avaliadoB3);

        PersistenciaRealtimeComp06 comp06Rt = new PersistenciaRealtimeComp06(
                new RepositorioPipelineMemoria(),
                Clock.fixed(Instant.parse("2026-10-19T16:28:00Z"), ZoneOffset.UTC),
                () -> "RT-B2-003"
        );
        ResultadoRealtimePersistido persistido = comp06Rt.persistir("ANA-B2-RT03", classificadoB4);

        assertEquals("17:35:42", persistido.horaChegadaPlaneada());
        assertEquals("17:39:09", persistido.horaPartidaPlaneada());
        assertEquals("18:00:26", persistido.horaChegadaPrevista());
        assertEquals("17:46:33", persistido.horaPartidaPrevista());
        assertEquals(207, persistido.tempoPlaneadoSeg());
        assertEquals(-833, persistido.tempoPrevistoSeg());
        assertEquals("VIAVEL", persistido.classificacaoPlaneada());
        assertEquals("INVIAVEL", persistido.classificacaoPrevista());
        assertTrue(persistido.justificacaoComparativa().contains("ligação perdida"));
        assertEquals(classificadoB4, comp06Rt.reproduzirDocumentoEstruturado("RT-B2-003").orElseThrow());
    }

    @Test
    @DisplayName("Integração RT02 com captura .pb real: deteção automática de divergência (24_172) e viagem sem previsão (14_1) + COMP06")
    void rt02DetecaoAutomaticaDeDivergenciaESemPrevisaoNaCapturaReal() {
        // 1. Viagem 24_172 tem divergência real de stop_sequence face a dados/map/
        ObjectNode transbordoDivergente = MAPPER.createObjectNode();
        transbordoDivergente.put("tripChegadaId", "24_172");
        transbordoDivergente.put("tripPartidaId", "87_534");
        transbordoDivergente.put("paragemChegadaId", "275");
        transbordoDivergente.put("paragemPartidaId", "275");
        transbordoDivergente.put("horaChegada", "17:29:24");
        transbordoDivergente.put("horaPartida", "17:37:50");

        PrevisaoOperacionalTransbordo prevDivergente = b3Realtime.extrairPrevisaoTransbordo(
                transbordoDivergente, "2026-10-19", "TUB-2026-v1", "1.0", ofertaCompletaMap, capturaOutubro
        );
        assertTrue(prevDivergente.correspondenciaAmbigua());
        assertNull(prevDivergente.horaChegadaPrevista());
        assertEquals("17:40:13", prevDivergente.horaPartidaPrevista());

        ObjectNode resDivergente = b4Realtime.classificar(b3Realtime.avaliar(prevDivergente));
        PersistenciaRealtimeComp06 comp06Rt = new PersistenciaRealtimeComp06(new RepositorioPipelineMemoria());
        ResultadoRealtimePersistido guardadoDiv = comp06Rt.persistir("RT-DIV", "ANA-B2-RT02", resDivergente);

        assertFalse(guardadoDiv.dadosOperacionaisSuficientes());
        assertNull(guardadoDiv.tempoPrevistoSeg());
        assertEquals("VIAVEL", guardadoDiv.classificacaoPlaneada());
        assertNull(guardadoDiv.classificacaoPrevista());
        assertTrue(guardadoDiv.motivosIndisponibilidadeOperacional()
                .contains(AvaliadorRealtimeB3.MOTIVO_CORRESPONDENCIA_AMBIGUA));
        assertEquals(resDivergente, comp06Rt.reproduzirDocumentoEstruturado("RT-DIV").orElseThrow());

        // 2. Percurso pedonal entre paragens distintas (275 -> 1557, 99 s OSM) preserva fonte OSM-OSRM-foot no Realtime
        PrevisaoOperacionalTransbordo prevPedonal = new PrevisaoOperacionalTransbordo(
                "275", "1557",
                "19_79", "87_534",
                "2026-10-19",
                "17:29:18", "17:37:50",
                "17:30:09", "17:40:13",
                false,
                OFERTA_OUTUBRO, "1.0",
                INSTANTE_CAPTURA_OUTUBRO,
                ORIGEM_CAPTURA_REAL
        );
        ObjectNode resPedonal = b4Realtime.classificar(b3Realtime.avaliar(prevPedonal));
        ResultadoRealtimePersistido guardadoPed = comp06Rt.persistir("RT-OSM", "ANA-B2-RT01", resPedonal);
        assertEquals(99, guardadoPed.tempoPedonalSeg());
        assertEquals(List.of(OFERTA_OUTUBRO, "CRITERIOS-1.0", "OSM-OSRM-foot", ORIGEM_CAPTURA_REAL), guardadoPed.fontes());
        assertEquals(resPedonal, comp06Rt.reproduzirDocumentoEstruturado("RT-OSM").orElseThrow());
    }
}
