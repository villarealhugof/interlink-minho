package pt.interlink.rejeitados;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;

/**
 * Contrato da ocorrência publicada no tópico {@code analise.rejeitados}
 * (secções 5.2 e 5.3 do documento M3).
 *
 * <p>Quando o envelope original é legível, {@code analysisId}, {@code messageId} e
 * {@code deadlineAt} são copiados da mensagem original e {@code analysisId} serve como chave Kafka.
 * Quando o envelope está danificado, esses campos podem ser {@code null} e {@code errorId}
 * serve como chave Kafka e identificador estável de idempotência no consumidor de diagnóstico.</p>
 *
 * @param errorId       identificador estável e único da rejeição.
 * @param schemaVersion versão do contrato da ocorrência (ex.: {@code "1.0"}).
 * @param timestamp     instante UTC em que a rejeição foi registada.
 * @param analysisId    identificador da análise, ou {@code null} se ilegível.
 * @param messageId     identificador da mensagem original, ou {@code null} se ilegível.
 * @param componentId   identificador do componente que detetou a rejeição (ex.: {@code "COMP06"}).
 * @param code          código normalizado da ocorrência (ex.: {@code "PRAZO_EXPIRADO"}).
 * @param reason        explicação legível do motivo da rejeição.
 * @param deadlineAt    prazo global da análise original, ou {@code null} se ilegível.
 * @param source        tópico, partição e offset de origem da entrega.
 */
public record OcorrenciaRejeicao(
        String errorId,
        String schemaVersion,
        Instant timestamp,
        String analysisId,
        String messageId,
        String componentId,
        String code,
        String reason,
        Instant deadlineAt,
        OrigemMensagem source,
        @JsonInclude(JsonInclude.Include.NON_NULL) String originalPayload
) {

    public OcorrenciaRejeicao(
            String errorId,
            String schemaVersion,
            Instant timestamp,
            String analysisId,
            String messageId,
            String componentId,
            String code,
            String reason,
            Instant deadlineAt,
            OrigemMensagem source
    ) {
        this(errorId, schemaVersion, timestamp, analysisId, messageId, componentId, code, reason, deadlineAt, source, null);
    }

    /** Preserva a representação recebida, incluindo espaços e mensagens vazias. */
    public OcorrenciaRejeicao comMensagemOriginal(String payloadOriginal) {
        return new OcorrenciaRejeicao(
                errorId, schemaVersion, timestamp, analysisId, messageId,
                componentId, code, reason, deadlineAt, source, payloadOriginal
        );
    }

    public static final String SCHEMA_VERSION_PADRAO = "1.0";
    public static final String CODIGO_PRAZO_EXPIRADO = "PRAZO_EXPIRADO";
    public static final String CODIGO_CONTRATO_INVALIDO = "CONTRATO_INVALIDO";
    public static final String CODIGO_SEQUENCIA_INVALIDA = "SEQUENCIA_INVALIDA";
    public static final String CODIGO_FALHA_TECNICA = "FALHA_TECNICA";

    public OcorrenciaRejeicao {
        if (errorId == null || errorId.isBlank()) {
            throw new IllegalArgumentException("errorId é obrigatório.");
        }
        if (schemaVersion == null || schemaVersion.isBlank()) {
            throw new IllegalArgumentException("schemaVersion é obrigatório.");
        }
        if (timestamp == null) {
            throw new IllegalArgumentException("timestamp é obrigatório.");
        }
        if (componentId == null || componentId.isBlank()) {
            throw new IllegalArgumentException("componentId é obrigatório.");
        }
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("code é obrigatório.");
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("reason é obrigatório.");
        }
        if (source == null) {
            throw new IllegalArgumentException("source é obrigatório.");
        }
    }

    /**
     * Determina a chave de partição Kafka para publicação em {@code analise.rejeitados}:
     * {@code analysisId} quando conhecido, ou {@code errorId} quando o envelope estava danificado.
     */
    public String chaveKafka() {
        return (analysisId != null && !analysisId.isBlank()) ? analysisId : errorId;
    }
}
