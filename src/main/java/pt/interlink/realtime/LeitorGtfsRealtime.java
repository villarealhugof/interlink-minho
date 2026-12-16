
package pt.interlink.realtime;

import com.google.transit.realtime.GtfsRealtime;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Leitor local de capturas GTFS Realtime TripUpdates.
 *
 * Não depende de serviços externos, Kafka,
 * PostgreSQL ou da oferta GTFS Schedule.
 */
public final class LeitorGtfsRealtime {

    /**
     * Descodifica uma captura GTFS Realtime
     * armazenada num ficheiro local.
     */
    public CapturaRealtime ler(
            Path ficheiro,
            String origemCaptura
    ) throws IOException {

        if (origemCaptura == null || origemCaptura.isBlank()) {
            throw new IllegalArgumentException(
                    "A origem da captura é obrigatória."
            );
        }

        GtfsRealtime.FeedMessage feed;

        try (InputStream input = Files.newInputStream(ficheiro)) {
            feed = GtfsRealtime.FeedMessage.parseFrom(input);
        }

        return converter(feed, origemCaptura);
    }

    public CapturaRealtime lerCompleta(byte[] bytes, String origem) throws IOException {
        var feed = GtfsRealtime.FeedMessage.parseFrom(bytes);
        if (!"FULL_DATASET".equals(feed.getHeader().getIncrementality().name()))
            throw new IOException("Captura incremental não suportada");
        return converter(feed, origem);
    }

    private CapturaRealtime converter(GtfsRealtime.FeedMessage feed, String origemCaptura) {
        GtfsRealtime.FeedHeader header = feed.getHeader();

        Instant instanteCaptura = header.hasTimestamp()
                ? Instant.ofEpochSecond(header.getTimestamp())
                : null;

        List<AtualizacaoViagem> atualizacoes = new ArrayList<>();

        for (GtfsRealtime.FeedEntity entidade : feed.getEntityList()) {

            if (entidade.getIsDeleted() || !entidade.hasTripUpdate()) {
                continue;
            }

            atualizacoes.add(
                    lerAtualizacaoViagem(entidade.getTripUpdate())
            );
        }

        return new CapturaRealtime(
                header.getGtfsRealtimeVersion(),
                instanteCaptura,
                origemCaptura,
                atualizacoes
        );
    }

    /**
     * Extrai a identificação, a data de serviço
     * e as previsões de uma viagem.
     */
    private AtualizacaoViagem lerAtualizacaoViagem(
            GtfsRealtime.TripUpdate atualizacao
    ) {

        GtfsRealtime.TripDescriptor viagem = atualizacao.getTrip();

        String tripId = viagem.hasTripId()
                ? viagem.getTripId()
                : null;

        LocalDate dataServico = viagem.hasStartDate()
                ? LocalDate.parse(
                        viagem.getStartDate(),
                        DateTimeFormatter.BASIC_ISO_DATE
                )
                : null;

        List<PrevisaoParagem> previsoes = new ArrayList<>();

        for (GtfsRealtime.TripUpdate.StopTimeUpdate paragem
                : atualizacao.getStopTimeUpdateList()) {

            previsoes.add(lerPrevisaoParagem(paragem));
        }

        return new AtualizacaoViagem(
                tripId,
                dataServico,
                viagem.getScheduleRelationship().name(),
                previsoes
        );
    }

    /**
     * Extrai os dados operacionais de uma paragem.
     */
    private PrevisaoParagem lerPrevisaoParagem(
            GtfsRealtime.TripUpdate.StopTimeUpdate paragem
    ) {

        String stopId = paragem.hasStopId()
                ? paragem.getStopId()
                : null;

        Integer stopSequence = paragem.hasStopSequence()
                ? paragem.getStopSequence()
                : null;

        GtfsRealtime.TripUpdate.StopTimeEvent chegada =
                paragem.hasArrival()
                        ? paragem.getArrival()
                        : null;

        GtfsRealtime.TripUpdate.StopTimeEvent partida =
                paragem.hasDeparture()
                        ? paragem.getDeparture()
                        : null;

        return new PrevisaoParagem(
                stopId,
                stopSequence,
                paragem.getScheduleRelationship().name(),
                extrairInstante(chegada),
                extrairInstante(partida),
                extrairAtraso(chegada),
                extrairAtraso(partida)
        );
    }

    /**
     * Converte um timestamp Unix num instante UTC.
     * Preserva a ausência de previsão.
     */
    private Instant extrairInstante(
            GtfsRealtime.TripUpdate.StopTimeEvent evento
    ) {

        if (evento == null || !evento.hasTime()) {
            return null;
        }

        return Instant.ofEpochSecond(evento.getTime());
    }

    /**
     * Extrai o atraso em segundos, distinguindo
     * um atraso de zero da ausência de informação.
     */
    private Integer extrairAtraso(
            GtfsRealtime.TripUpdate.StopTimeEvent evento
    ) {

        if (evento == null || !evento.hasDelay()) {
            return null;
        }

        return evento.getDelay();
    }
}
