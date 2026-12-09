package pt.interlink.persistencia;

import pt.interlink.rejeitados.OcorrenciaRejeicao;

/**
 * Resultado da tentativa transacional de persistência de uma {@code MSG05} em COMP06.
 */
public record ResultadoPersistenciaComp06(
        DecisaoPersistencia decisao,
        String analysisId,
        EstadoAnalise estadoFinal,
        OcorrenciaRejeicao ocorrencia,
        String detalhe
) {

    public enum DecisaoPersistencia {
        /** MSG05 válida dentro do prazo: resultado gravado, consumo registado e estado Concluída. */
        CONCLUIDA_PERSISTIDA,
        /** MSG05 repetida após conclusão (mesmo após deadlineAt): resultado preservado (T03). */
        DUPLICADA_PRESERVADA,
        /** Prazo global ultrapassado com análise aberta: estado Expirada, 0 resultados, PRAZO_EXPIRADO pendente (T05). */
        EXPIRADA_REJEITADA,
        /** Análise já se encontrava em estado terminal Expirada ou Falhada: ignorada sem gravar resultado. */
        TERMINAL_IGNORADA,
        /** MSG05 chegou antes da conclusão das etapas anteriores dentro do prazo: aguardar dependência (T06). */
        FORA_DE_ORDEM_AGUARDAR,
        /** Envelope danificado ou contrato inválido: ocorrência pendente com chave errorId. */
        ENVELOPE_DANIFICADO_REJEITADO
    }
}
