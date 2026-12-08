
package pt.interlink.realtime;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Informação operacional de uma paragem extraída
 * de uma atualização GTFS Realtime.
 */
public record PrevisaoParagem(
        String stopId,
        Integer stopSequence,
        String scheduleRelationship,
        Instant chegadaPrevista,
        Instant partidaPrevista,
        Integer atrasoChegadaSeg,
        Integer atrasoPartidaSeg
) {

    private static final ZoneId FUSO_HORARIO =
            ZoneId.of("Europe/Lisbon");

    public ZonedDateTime chegadaPrevistaLocal() {
        return chegadaPrevista == null
                ? null
                : chegadaPrevista.atZone(FUSO_HORARIO);
    }

    public ZonedDateTime partidaPrevistaLocal() {
        return partidaPrevista == null
                ? null
                : partidaPrevista.atZone(FUSO_HORARIO);
    }
}
