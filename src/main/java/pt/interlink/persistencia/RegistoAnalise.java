package pt.interlink.persistencia;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;

/**
 * Representação persistida do estado de acompanhamento de uma análise na tabela {@code analises}.
 */
public record RegistoAnalise(
        String analysisId,
        EstadoAnalise estado,
        String ultimaEtapaConcluida,
        int ultimaSequencia,
        String schemaVersion,
        String ofertaVersion,
        String criteriosVersion,
        JsonNode pedido,
        Instant criadoEm,
        Instant deadlineAt,
        Instant atualizadoEm,
        Instant concluidoEm,
        Instant retencaoAte
) {
}
