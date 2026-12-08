
package pt.interlink.realtime;

import com.google.transit.realtime.GtfsRealtime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class LeitorGtfsRealtimeTest {

    private static final Path FICHEIRO = Path.of(
            "dados/realtime/trip_updates (2).pb"
    );

    private static final String ORIGEM =
            "REPRODUCAO_CAPTURA_REAL_2026-10-19";

    private final LeitorGtfsRealtime leitor =
            new LeitorGtfsRealtime();

    @TempDir
    Path pastaTemporaria;

    private CapturaRealtime lerCaptura() throws IOException {
        return leitor.ler(FICHEIRO, ORIGEM);
    }

    @Test
    void leVersaoGtfsRealtime() throws IOException {
        assertEquals(
                "2.0",
                lerCaptura().versaoGtfsRealtime()
        );
    }

    @Test
    void leSetentaAtualizacoesDeViagem() throws IOException {
        assertEquals(
                70,
                lerCaptura().numeroAtualizacoes()
        );
    }

    @Test
    void preservaTimestampOriginal() throws IOException {
        assertEquals(
                Instant.parse("2026-10-19T16:27:08Z"),
                lerCaptura().instanteCaptura()
        );
    }

    @Test
    void converteTimestampParaHoraLocal() throws IOException {
        var instanteLocal = lerCaptura().instanteCapturaLocal();

        assertEquals(
                ZoneId.of("Europe/Lisbon"),
                instanteLocal.getZone()
        );

        assertEquals(
                LocalDate.of(2026, 10, 19),
                instanteLocal.toLocalDate()
        );

        assertEquals(
                LocalTime.of(17, 27, 8),
                instanteLocal.toLocalTime()
        );

        assertEquals(
                ZoneOffset.ofHours(1),
                instanteLocal.getOffset()
        );
    }

    @Test
    void preservaDataDeServico() throws IOException {
        CapturaRealtime captura = lerCaptura();

        assertTrue(
                captura.atualizacoes().stream()
                        .allMatch(v -> LocalDate.of(2026, 10, 19)
                                .equals(v.dataServico()))
        );
    }

    @Test
    void encontraDozeOcorrenciasNaParagem275()
            throws IOException {

        assertEquals(
                12,
                lerCaptura().previsoesPorParagem("275").size()
        );
    }

    @Test
    void pesquisaViagemPorIdentificador() throws IOException {
        var viagens = lerCaptura()
                .atualizacoesPorViagem("85_27");

        assertFalse(viagens.isEmpty());

        assertTrue(
                viagens.stream()
                        .allMatch(v -> "85_27".equals(v.tripId()))
        );
    }

    @Test
    void pesquisaParagemDentroDaViagem() throws IOException {
        var previsoes = lerCaptura()
                .atualizacoesPorViagem("85_27")
                .stream()
                .flatMap(v -> v.previsoesPorParagem("275").stream())
                .toList();

        assertFalse(previsoes.isEmpty());

        assertTrue(
                previsoes.stream()
                        .allMatch(p -> "275".equals(p.stopId()))
        );
    }

    @Test
    void convertePrevisoesSemAlterarInstante()
            throws IOException {

        var previsoes = lerCaptura().atualizacoes()
                .stream()
                .flatMap(v -> v.previsoes().stream())
                .toList();

        assertTrue(
                previsoes.stream().anyMatch(
                        p -> p.chegadaPrevista() != null
                                || p.partidaPrevista() != null
                )
        );

        for (PrevisaoParagem previsao : previsoes) {

            if (previsao.chegadaPrevista() != null) {
                assertEquals(
                        previsao.chegadaPrevista(),
                        previsao.chegadaPrevistaLocal().toInstant()
                );

                assertEquals(
                        ZoneId.of("Europe/Lisbon"),
                        previsao.chegadaPrevistaLocal().getZone()
                );
            }

            if (previsao.partidaPrevista() != null) {
                assertEquals(
                        previsao.partidaPrevista(),
                        previsao.partidaPrevistaLocal().toInstant()
                );

                assertEquals(
                        ZoneId.of("Europe/Lisbon"),
                        previsao.partidaPrevistaLocal().getZone()
                );
            }
        }
    }

    @Test
    void preservaOrigemDaCaptura() throws IOException {
        assertEquals(
                ORIGEM,
                lerCaptura().origemCaptura()
        );
    }

    @Test
    void rejeitaFicheiroInexistente() {
        Path ficheiro = pastaTemporaria.resolve("inexistente.pb");

        assertThrows(
                IOException.class,
                () -> leitor.ler(ficheiro, ORIGEM)
        );
    }

    @Test
    void rejeitaFicheiroInvalido() throws IOException {
        Path ficheiro = pastaTemporaria.resolve("invalido.pb");

        Files.write(ficheiro, new byte[]{0});

        assertThrows(
                IOException.class,
                () -> leitor.ler(ficheiro, ORIGEM)
        );
    }

    @Test
    void preservaPrevisoesAusentesEAtrasoZero()
            throws IOException {

        var paragem = GtfsRealtime.TripUpdate.StopTimeUpdate
                .newBuilder()
                .setStopId("275")
                .setStopSequence(10)
                .setArrival(
                        GtfsRealtime.TripUpdate.StopTimeEvent
                                .newBuilder()
                                .setDelay(0)
                )
                .build();

        var viagem = GtfsRealtime.TripDescriptor
                .newBuilder()
                .setTripId("TESTE-01")
                .setStartDate("20261019")
                .build();

        var atualizacao = GtfsRealtime.TripUpdate
                .newBuilder()
                .setTrip(viagem)
                .addStopTimeUpdate(paragem)
                .build();

        Path ficheiro = criarCapturaSintetica(atualizacao);

        CapturaRealtime captura =
                leitor.ler(ficheiro, "CENARIO_SINTETICO");

        PrevisaoParagem previsao = captura.atualizacoes()
                .getFirst()
                .previsoes()
                .getFirst();

        assertEquals("275", previsao.stopId());
        assertEquals(10, previsao.stopSequence());

        assertNull(previsao.chegadaPrevista());
        assertNull(previsao.partidaPrevista());

        assertEquals(0, previsao.atrasoChegadaSeg());
        assertNull(previsao.atrasoPartidaSeg());

        assertNull(previsao.chegadaPrevistaLocal());
        assertNull(previsao.partidaPrevistaLocal());
    }

    @Test
    void preservaEstadosOperacionais() throws IOException {

        var viagemCancelada = GtfsRealtime.TripDescriptor
                .newBuilder()
                .setTripId("TESTE-CANCELADO")
                .setStartDate("20261019")
                .setScheduleRelationship(
                        GtfsRealtime.TripDescriptor
                                .ScheduleRelationship.CANCELED
                )
                .build();

        var atualizacaoCancelada = GtfsRealtime.TripUpdate
                .newBuilder()
                .setTrip(viagemCancelada)
                .build();

        var paragemIgnorada = GtfsRealtime.TripUpdate
                .StopTimeUpdate.newBuilder()
                .setStopId("275")
                .setStopSequence(10)
                .setScheduleRelationship(
                        GtfsRealtime.TripUpdate.StopTimeUpdate
                                .ScheduleRelationship.SKIPPED
                )
                .build();

        var viagem = GtfsRealtime.TripDescriptor
                .newBuilder()
                .setTripId("TESTE-02")
                .setStartDate("20261019")
                .build();

        var atualizacao = GtfsRealtime.TripUpdate
                .newBuilder()
                .setTrip(viagem)
                .addStopTimeUpdate(paragemIgnorada)
                .build();

        Path ficheiro = criarCapturaSintetica(
                atualizacaoCancelada,
                atualizacao
        );

        CapturaRealtime captura =
                leitor.ler(ficheiro, "CENARIO_SINTETICO");

        assertEquals(
                "CANCELED",
                captura.atualizacoes().get(0)
                        .scheduleRelationship()
        );

        assertEquals(
                "SKIPPED",
                captura.atualizacoes().get(1)
                        .previsoes().getFirst()
                        .scheduleRelationship()
        );
    }

    /**
     * Cria uma captura binária sintética local
     * para testar situações específicas.
     */
    private Path criarCapturaSintetica(
            GtfsRealtime.TripUpdate... atualizacoes
    ) throws IOException {

        var feed = GtfsRealtime.FeedMessage
                .newBuilder()
                .setHeader(
                        GtfsRealtime.FeedHeader.newBuilder()
                                .setGtfsRealtimeVersion("2.0")
                                .setTimestamp(
                                        Instant.parse(
                                                "2026-10-19T16:27:08Z"
                                        ).getEpochSecond()
                                )
                );

        for (int i = 0; i < atualizacoes.length; i++) {
            feed.addEntity(
                    GtfsRealtime.FeedEntity.newBuilder()
                            .setId("ENTIDADE-" + i)
                            .setTripUpdate(atualizacoes[i])
            );
        }

        Path ficheiro = pastaTemporaria.resolve("sintetico.pb");

        Files.write(
                ficheiro,
                feed.build().toByteArray()
        );

        return ficheiro;
    }
}
