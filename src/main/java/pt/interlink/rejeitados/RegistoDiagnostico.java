package pt.interlink.rejeitados;

import java.time.Instant;

/**
 * Registo técnico de diagnóstico mantido pelo consumidor idempotente do tópico
 * {@code analise.rejeitados} (unicidade garantida por {@code errorId}).
 */
public record RegistoDiagnostico(
        OcorrenciaRejeicao ocorrencia,
        Instant registadoEm,
        Instant retencaoAte
) {
}
