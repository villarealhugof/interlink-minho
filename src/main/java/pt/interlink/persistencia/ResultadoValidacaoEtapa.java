package pt.interlink.persistencia;

import pt.interlink.rejeitados.OcorrenciaRejeicao;

/**
 * Decisão devolvida pelo contrato comum de validação de entrada para os filtros B1 a B4.
 */
public record ResultadoValidacaoEtapa(
        DecisaoConsumoEtapa decisao,
        EstadoAnalise estadoAtual,
        OcorrenciaRejeicao ocorrencia,
        String detalhe
) {

    public enum DecisaoConsumoEtapa {
        /** A mensagem cumpre ordem, idempotência e prazo: pode ser processada normalmente. */
        PROCESSAR,
        /** Mensagem ou etapa já consumida: confirmar consumo sem repetir efeitos (T02). */
        DUPLICADA_IGNORAR,
        /** Etapa posterior à esperada enquanto o prazo está aberto: aguardar dependência (T06). */
        FORA_DE_ORDEM_AGUARDAR,
        /** Sequência impossível ou contrato inválido: rejeitada e encaminhada para outbox. */
        SEQUENCIA_INVALIDA_REJEITAR,
        /** Prazo global ultrapassado: análise marcada como Expirada e PRAZO_EXPIRADO em outbox. */
        EXPIRADA_REJEITAR,
        /** Análise já num estado terminal (Concluída, Falhada ou Expirada): ignorar sem alterar. */
        TERMINAL_IGNORAR
    }

    public boolean deveProcessar() {
        return decisao == DecisaoConsumoEtapa.PROCESSAR;
    }
}
