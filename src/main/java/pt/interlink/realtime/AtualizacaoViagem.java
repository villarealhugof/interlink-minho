
package pt.interlink.realtime;

import java.time.LocalDate;
import java.util.List;

/**
 * Atualização operacional de uma viagem
 * extraída de uma captura GTFS Realtime.
 */
public record AtualizacaoViagem(
        String tripId,
        LocalDate dataServico,
        String scheduleRelationship,
        List<PrevisaoParagem> previsoes
) {

    public AtualizacaoViagem {
        previsoes = List.copyOf(previsoes);
    }

    /**
     * Devolve todas as previsões associadas
     * ao identificador de uma paragem.
     */
    public List<PrevisaoParagem> previsoesPorParagem(
            String stopId
    ) {
        return previsoes.stream()
                .filter(p -> stopId != null
                        && stopId.equals(p.stopId()))
                .toList();
    }
}
