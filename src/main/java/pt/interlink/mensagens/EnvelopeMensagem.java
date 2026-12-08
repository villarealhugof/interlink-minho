package pt.interlink.mensagens;

import java.time.Instant;
import com.fasterxml.jackson.databind.JsonNode;

public record EnvelopeMensagem(
        String messageId,
        String analysisId,
        Instant timestamp,
        int sequenceNumber,
        String causationId,
        Instant deadlineAt,
        String schemaVersion,
        String ofertaVersion,
        String criteriosVersion,
        JsonNode payload
) {
}