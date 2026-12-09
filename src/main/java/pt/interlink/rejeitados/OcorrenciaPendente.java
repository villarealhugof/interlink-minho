package pt.interlink.rejeitados;

import java.time.Instant;

/**
 * Entrada da caixa de saída transacional ({@code ocorrencias_pendentes}) para
 * publicação recuperável no tópico {@code analise.rejeitados}.
 */
public record OcorrenciaPendente(
        OcorrenciaRejeicao ocorrencia,
        String chaveKafka,
        EstadoPublicacao estadoPublicacao,
        Instant criadoEm,
        Instant publicadoEm
) {

    public enum EstadoPublicacao {
        PENDENTE,
        PUBLICADA
    }
}
