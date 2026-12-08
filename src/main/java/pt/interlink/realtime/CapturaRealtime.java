
package pt.interlink.realtime;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * Representação de uma captura GTFS Realtime
 * com os seus metadados e atualizações de viagem.
 */
public record CapturaRealtime(
        String versaoGtfsRealtime,
        Instant instanteCaptura,
        String origemCaptura,
        List<AtualizacaoViagem> atualizacoes
) {

    private static final ZoneId FUSO_HORARIO =
            ZoneId.of("Europe/Lisbon");

    public CapturaRealtime {
        atualizacoes = List.copyOf(atualizacoes);
    }

    /**
     * Devolve o instante da captura na hora local
     * do operador.
     */
    public ZonedDateTime instanteCapturaLocal() {
        return instanteCaptura == null
                ? null
                : instanteCaptura.atZone(FUSO_HORARIO);
    }

    /**
     * Devolve o número de atualizações de viagem.
     */
    public int numeroAtualizacoes() {
        return atualizacoes.size();
    }

    /**
     * Pesquisa atualizações pelo identificador
     * da viagem, preservando possíveis ambiguidades.
     */
    public List<AtualizacaoViagem> atualizacoesPorViagem(
            String tripId
    ) {
        return atualizacoes.stream()
                .filter(v -> tripId != null
                        && tripId.equals(v.tripId()))
                .toList();
    }

    /**
     * Pesquisa todas as previsões associadas
     * a uma determinada paragem.
     */
    public List<PrevisaoParagem> previsoesPorParagem(
            String stopId
    ) {
        return atualizacoes.stream()
                .flatMap(v -> v.previsoesPorParagem(stopId).stream())
                .toList();
    }
}
