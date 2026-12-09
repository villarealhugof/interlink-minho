package pt.interlink.rejeitados;

/**
 * Identificação da entrega original no broker Kafka que originou uma ocorrência de rejeição
 * (secções 5.2 e 5.3 do documento M3).
 *
 * @param topic     nome do tópico Kafka onde a mensagem foi recebida.
 * @param partition número da partição Kafka (pode ser {@code null} em testes em memória).
 * @param offset    offset da mensagem na partição (pode ser {@code null} em testes em memória).
 */
public record OrigemMensagem(
        String topic,
        Integer partition,
        Long offset
) {
    public OrigemMensagem {
        if (topic == null || topic.isBlank()) {
            throw new IllegalArgumentException("O tópico de origem da mensagem é obrigatório.");
        }
    }
}
