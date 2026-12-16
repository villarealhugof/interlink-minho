package pt.interlink.persistencia;

import com.fasterxml.jackson.databind.JsonNode;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.rejeitados.OcorrenciaPendente;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.rejeitados.RegistoDiagnostico;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Contrato comum de persistência, gestão de estados, controlo de idempotência por
 * {@code messageId}, verificação de expiração ({@code deadlineAt}) e gestão da caixa de saída
 * de rejeições ({@code analise.rejeitados}) disponibilizado por COMP06 aos restantes
 * componentes da Pipeline B (COMP01 e B1–B4).
 */
public interface ContratoEstadoPipeline extends ControloFiltro {

    @Override
    default ResultadoValidacaoEtapa verificarEntradaEtapa(EtapaPipeline etapa, EnvelopeMensagem mensagem,
            OrigemMensagem origem, Instant agora, String original) {
        ResultadoValidacaoEtapa resultado = verificarEntradaEtapa(etapa, mensagem, origem, agora);
        if (resultado.deveProcessar() && obterAnalise(mensagem.analysisId()).isEmpty()) {
            throw new IllegalStateException("A análise ainda não foi registada: " + mensagem.analysisId());
        }
        return resultado;
    }

    /**
     * Regista o pedido inicial submetido por COMP01 no estado {@code Pendente}.
     * Operação idempotente por {@code analysisId}.
     */
    RegistoAnalise registarAnalisePendente(EnvelopeMensagem msg01, Instant agora);

    /**
     * Valida, para um filtro B1–B4, se a mensagem recebida pode ser processada:
     * verifica idempotência por {@code (componentId, messageId)}, estado terminal,
     * validade da sequência, expiração do prazo global ({@code deadlineAt} -> {@code Expirada}
     * + ocorrência {@code PRAZO_EXPIRADO} na mesma transação) e dependências anteriores.
     */
    ResultadoValidacaoEtapa verificarEntradaEtapa(
            EtapaPipeline etapa,
            EnvelopeMensagem mensagem,
            OrigemMensagem origem,
            Instant agora
    );

    /**
     * Regista de forma atómica o consumo da mensagem por {@code (componentId, messageId)} e
     * atualiza o estado e a última etapa concluída da análise de forma condicionada ao estado esperado.
     */
    boolean registarConclusaoEtapa(
            EtapaPipeline etapa,
            String analysisId,
            String messageId,
            Instant agora
    );

    /**
     * Regista uma falha definitiva detetada por qualquer componente, gravando a ocorrência
     * pendente na caixa de saída e, se aplicável, marcando a análise aberta como {@code Falhada}
     * na mesma transação (preservando sempre resultados de outras análises — cenário T08).
     */
    OcorrenciaRejeicao registarFalhaDefinitiva(
            String componentId,
            String analysisId,
            String messageId,
            String code,
            String reason,
            Instant deadlineAt,
            OrigemMensagem origem,
            boolean marcarAnaliseFalhada,
            Instant agora
    );

    /** Sobrecarga que anexa a mensagem original rejeitada (Secção 4 do guião M3). */
    default OcorrenciaRejeicao registarFalhaDefinitiva(
            String componentId,
            String analysisId,
            String messageId,
            String code,
            String reason,
            Instant deadlineAt,
            OrigemMensagem origem,
            boolean marcarAnaliseFalhada,
            Instant agora,
            String originalPayload
    ) {
        return registarFalhaDefinitiva(componentId, analysisId, messageId, code, reason,
                deadlineAt, origem, marcarAnaliseFalhada, agora);
    }

    /**
     * Regista uma ocorrência pendente para um envelope danificado ou ilegível,
     * usando {@code errorId} como chave Kafka (secção 5.2 do documento M3).
     */
    OcorrenciaRejeicao registarEnvelopeDanificado(
            String componentId,
            String reason,
            OrigemMensagem origem,
            Instant agora
    );

    /** Sobrecarga que anexa a mensagem bruta danificada (Secção 4 do guião M3). */
    default OcorrenciaRejeicao registarEnvelopeDanificado(
            String componentId,
            String reason,
            OrigemMensagem origem,
            Instant agora,
            String originalPayload
    ) {
        return registarEnvelopeDanificado(componentId, reason, origem, agora);
    }

    /**
     * Executa, em transação única, a validação de estado e {@code deadlineAt} e a persistência
     * final de {@code MSG05} em COMP06 ({@code DResultadosAnalise}), garantindo:
     * <ul>
     *   <li>Gravação do resultado, consumo e estado {@code Concluída} no caso válido;</li>
     *   <li>Preservação do resultado perante {@code MSG05} repetida após conclusão (T03),
     *       mesmo depois do prazo;</li>
     *   <li>Transição para {@code Expirada} com ocorrência {@code PRAZO_EXPIRADO} pendente e
     *       zero resultados gravados quando o prazo termina em aberto (T05).</li>
     * </ul>
     */
    ResultadoPersistenciaComp06 processarMsg05Transacional(
            EnvelopeMensagem msg05,
            OrigemMensagem origem,
            Instant agora
    );

    default ResultadoPersistenciaComp06 processarMsg05Transacional(EnvelopeMensagem mensagem,
            OrigemMensagem origem, Instant agora, String original) {
        return processarMsg05Transacional(mensagem, origem, agora);
    }

    /**
     * Persiste uma reavaliação operacional do Incremento 2 (GTFS Realtime — RF14 e RF15)
     * produzida por {@code ClassificadorRealtimeB4}, conservando horários planeados e previstos,
     * ambos os intervalos (incluindo negativo), ambas as classificações, {@code criteriosVersion},
     * instante da captura e suficiência dos dados operacionais.
     */
    ResultadoRealtimePersistido persistirResultadoRealtime(
            String reavaliacaoId,
            String analysisId,
            JsonNode resultadoRealtimeB4,
            Instant agora
    );

    /** Verifica se um componente já consumiu determinado {@code messageId}. */
    boolean jaConsumiu(String componentId, String messageId);

    /** Consulta o estado atual de uma análise pelo seu {@code analysisId}. */
    Optional<RegistoAnalise> obterAnalise(String analysisId);

    /** Lista todas as análises registadas, ordenadas da mais recente para a mais antiga. */
    List<RegistoAnalise> listarAnalises();

    /** Consulta o resultado final consolidado de uma análise pelo seu {@code analysisId}. */
    Optional<ResultadoAnalisePersistido> obterResultado(String analysisId);

    /** Devolve o número de registos de resultado existentes para um {@code analysisId} (0 ou 1). */
    int contarResultados(String analysisId);

    /** Lista todas as ocorrências com publicação pendente para {@code analise.rejeitados}. */
    List<OcorrenciaPendente> listarOcorrenciasPendentes();

    /** Marca uma ocorrência pendente como publicada após confirmação de envio para Kafka. */
    boolean marcarOcorrenciaPublicada(String errorId, Instant publicadoEm);

    /**
     * Regista no diagnóstico técnico uma ocorrência consumida de {@code analise.rejeitados},
     * garantindo idempotência por {@code errorId}.
     *
     * @return {@code true} se foi inserido um novo registo; {@code false} se {@code errorId} já existia.
     */
    boolean registarDiagnosticoRejeicao(OcorrenciaRejeicao ocorrencia, Instant registadoEm);

    /** Consulta um registo de diagnóstico pelo seu {@code errorId}. */
    Optional<RegistoDiagnostico> obterDiagnostico(String errorId);

    /** Devolve o número de registos de diagnóstico para determinado {@code errorId} (0 ou 1). */
    int contarDiagnosticos(String errorId);

    /** Lista todos os registos de diagnóstico gravados. */
    List<RegistoDiagnostico> listarDiagnosticos();

    /** Consulta uma reavaliação Realtime persistida pelo seu identificador. */
    Optional<ResultadoRealtimePersistido> obterResultadoRealtime(String reavaliacaoId);

    /** Lista todas as reavaliações Realtime associadas a um {@code analysisId}. */
    List<ResultadoRealtimePersistido> listarResultadosRealtimePorAnalise(String analysisId);

    /** Lista todas as reavaliações Realtime persistidas, da mais recente para a mais antiga. */
    List<ResultadoRealtimePersistido> listarResultadosRealtime();
}
