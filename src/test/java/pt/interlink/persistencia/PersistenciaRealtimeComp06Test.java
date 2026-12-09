package pt.interlink.persistencia;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.avaliacao.AvaliadorRealtimeB3;
import pt.interlink.classificacao.ClassificadorRealtimeB4;
import pt.interlink.realtime.CapturaRealtime;
import pt.interlink.realtime.LeitorGtfsRealtime;
import pt.interlink.realtime.PrevisaoParagem;
import pt.interlink.suporte.PrevisaoOperacionalTransbordo;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes unitários da extensão Realtime de COMP06 ({@link PersistenciaRealtimeComp06})
 * para o Incremento 2 (Tarefa 29 — cenários RT01, RT02 e RT03), verificando a
 * reprodutibilidade integral a partir de dados reais da captura {@code 2026-10-19}.
 */
class PersistenciaRealtimeComp06Test {

    private static final DateTimeFormatter HORA_LOCAL = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final String ORIGEM_REAL = "REPRODUCAO_CAPTURA_REAL_2026-10-19";

    private static CapturaRealtime capturaOutubro;
    private static AvaliadorRealtimeB3 b3Realtime;
    private static ClassificadorRealtimeB4 b4Realtime;

    @BeforeAll
    static void preparar() throws IOException {
        capturaOutubro = new LeitorGtfsRealtime().ler(
                Path.of("dados/realtime/trip_updates (2).pb"),
                ORIGEM_REAL
        );
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        RepositorioGeografiaPedonal geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));
        b3Realtime = new AvaliadorRealtimeB3(criterios, geografia);
        b4Realtime = new ClassificadorRealtimeB4(criterios);
    }

    private static String horaChegadaRealNaParagem(String tripId, String stopId) {
        PrevisaoParagem prev = capturaOutubro.atualizacoesPorViagem(tripId).stream()
                .flatMap(v -> v.previsoesPorParagem(stopId).stream())
                .findFirst()
                .orElseThrow();
        return prev.chegadaPrevistaLocal().toLocalTime().format(HORA_LOCAL);
    }

    private static String horaPartidaRealNaParagem(String tripId, String stopId) {
        PrevisaoParagem prev = capturaOutubro.atualizacoesPorViagem(tripId).stream()
                .flatMap(v -> v.previsoesPorParagem(stopId).stream())
                .findFirst()
                .orElseThrow();
        return prev.partidaPrevistaLocal().toLocalTime().format(HORA_LOCAL);
    }

    @Test
    @DisplayName("RT01: Persiste e reproduz integralmente horários planeados/previstos, intervalos, classificações e instante da captura")
    void rt01PersisteEReproduzIntegralmente() {
        String chegadaPrevista = horaChegadaRealNaParagem("19_79", "275");
        String partidaPrevista = horaPartidaRealNaParagem("87_534", "275");

        PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                "275", "275",
                "19_79", "87_534",
                "2026-10-19",
                "17:29:18", "17:37:50",
                chegadaPrevista, partidaPrevista,
                false,
                "TUB-2026-v1", "1.0",
                capturaOutubro.instanteCaptura().toString(),
                capturaOutubro.origemCaptura()
        );

        ObjectNode classificado = b4Realtime.classificar(b3Realtime.avaliar(entrada));

        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        PersistenciaRealtimeComp06 comp06Rt = new PersistenciaRealtimeComp06(
                repo, Clock.fixed(Instant.parse("2026-10-19T16:28:00Z"), ZoneOffset.UTC), () -> "RT-001"
        );

        ResultadoRealtimePersistido guardado = comp06Rt.persistir("ANA-RT-01", classificado);

        assertEquals("RT-001", guardado.reavaliacaoId());
        assertEquals("ANA-RT-01", guardado.analysisId());
        assertEquals("17:29:18", guardado.horaChegadaPlaneada());
        assertEquals("17:37:50", guardado.horaPartidaPlaneada());
        assertEquals(chegadaPrevista, guardado.horaChegadaPrevista());
        assertEquals(partidaPrevista, guardado.horaPartidaPrevista());
        assertEquals(512, guardado.tempoPlaneadoSeg());
        assertEquals(604, guardado.tempoPrevistoSeg());
        assertEquals("VIAVEL", guardado.classificacaoPlaneada());
        assertEquals("VIAVEL", guardado.classificacaoPrevista());
        assertEquals("1.0", guardado.criteriosVersion());
        assertEquals(Instant.parse("2026-10-19T16:27:08Z"), guardado.instanteCaptura());
        assertTrue(guardado.dadosOperacionaisSuficientes());

        // Reprodutibilidade integral campo a campo
        ObjectNode reproduzido = comp06Rt.reproduzirDocumentoEstruturado("RT-001").orElseThrow();
        assertEquals(classificado, reproduzido);
    }

    @Test
    @DisplayName("RT02: Persiste falta de previsão e correspondência ambígua sem mascarar horários planeados como previsão")
    void rt02PersisteInsuficienciaOperacionalSemMascararPlaneado() {
        PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                "275", "275",
                "19_79", "87_534",
                "2026-10-19",
                "17:29:18", "17:37:50",
                "17:30:09", null,
                false,
                "TUB-2026-v1", "1.0",
                capturaOutubro.instanteCaptura().toString(),
                "CENARIO_SINTETICO_PREVISAO_EM_FALTA"
        );

        ObjectNode classificado = b4Realtime.classificar(b3Realtime.avaliar(entrada));
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        PersistenciaRealtimeComp06 comp06Rt = new PersistenciaRealtimeComp06(repo);

        ResultadoRealtimePersistido guardado = comp06Rt.persistir("RT-002", "ANA-RT-02", classificado);

        assertFalse(guardado.dadosOperacionaisSuficientes());
        assertEquals(512, guardado.tempoPlaneadoSeg());
        assertNull(guardado.tempoPrevistoSeg());
        assertNull(guardado.horaPartidaPrevista());
        assertEquals("VIAVEL", guardado.classificacaoPlaneada());
        assertNull(guardado.classificacaoPrevista());
        assertEquals(AvaliadorRealtimeB3.MOTIVO_PREVISAO_PARTIDA_EM_FALTA,
                guardado.motivosIndisponibilidadeOperacional().getFirst());

        assertEquals(classificado, comp06Rt.reproduzirDocumentoEstruturado("RT-002").orElseThrow());
    }

    @Test
    @DisplayName("RT03: Persiste e reproduz intervalo previsto negativo (-833 s) em 85_27 -> 90_260 (perda de ligação)")
    void rt03PersisteIntervaloNegativoEPerdaDeLigacao() {
        String chegadaPrevista = horaChegadaRealNaParagem("85_27", "275");
        String partidaPrevista = horaPartidaRealNaParagem("90_260", "275");

        PrevisaoOperacionalTransbordo entrada = new PrevisaoOperacionalTransbordo(
                "275", "275",
                "85_27", "90_260",
                "2026-10-19",
                "17:35:42", "17:39:09",
                chegadaPrevista, partidaPrevista,
                false,
                "TUB-2026-v1", "1.0",
                capturaOutubro.instanteCaptura().toString(),
                capturaOutubro.origemCaptura()
        );

        ObjectNode classificado = b4Realtime.classificar(b3Realtime.avaliar(entrada));
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        PersistenciaRealtimeComp06 comp06Rt = new PersistenciaRealtimeComp06(repo);

        ResultadoRealtimePersistido guardado = comp06Rt.persistir("RT-003", "ANA-RT-03", classificado);

        assertTrue(guardado.dadosOperacionaisSuficientes());
        assertEquals(207, guardado.tempoPlaneadoSeg());
        assertEquals(-833, guardado.tempoPrevistoSeg());
        assertEquals("VIAVEL", guardado.classificacaoPlaneada());
        assertEquals("INVIAVEL", guardado.classificacaoPrevista());
        assertTrue(guardado.justificacaoComparativa().contains("ligação perdida"));

        assertEquals(classificado, comp06Rt.reproduzirDocumentoEstruturado("RT-003").orElseThrow());
    }
}
