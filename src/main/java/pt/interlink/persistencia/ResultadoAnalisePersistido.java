package pt.interlink.persistencia;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * Resultado final consolidado de uma análise persistido por COMP06 ({@code DResultadosAnalise}).
 */
public record ResultadoAnalisePersistido(
        String analysisId,
        String messageId,
        String causationId,
        String schemaVersion,
        String ofertaVersion,
        String criteriosVersion,
        JsonNode pedido,
        JsonNode alternativas,
        JsonNode msg05Completa,
        Instant persistidoEm,
        Instant retencaoAte
) {
}
