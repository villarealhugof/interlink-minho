package pt.interlink.persistencia;

import java.time.Instant;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;

/** O filtro não tem acesso ao estado global, a resultados ou a consumos de outros filtros. */
public interface ControloFiltro {
    ResultadoValidacaoEtapa verificarEntradaEtapa(EtapaPipeline etapa, EnvelopeMensagem mensagem,
            OrigemMensagem origem, Instant agora, String original);

    boolean registarConclusaoEtapa(EtapaPipeline etapa, String analysisId, String messageId, Instant agora);
    boolean jaConsumiu(String componente, String messageId);

    OcorrenciaRejeicao registarFalhaDefinitiva(String componente, String analysisId, String messageId,
            String codigo, String motivo, Instant prazo, OrigemMensagem origem, boolean terminal,
            Instant agora, String original);

    OcorrenciaRejeicao registarEnvelopeDanificado(String componente, String motivo, OrigemMensagem origem,
            Instant agora, String original);
}
