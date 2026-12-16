package pt.interlink.persistencia;

import com.fasterxml.jackson.core.JsonProcessingException;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.ResultadoPersistenciaComp06.DecisaoPersistencia;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/**
 * Lógica de negócio de COMP06 ({@code DResultadosAnalise}) para o Incremento 1:
 * recebe {@code MSG05} do tópico {@code analise.resultados-classificados}, valida
 * contrato, estado e {@code deadlineAt} em transação única e garante:
 * <ul>
 *   <li>Persistência do resultado e transição para {@code Concluída} no caso válido;</li>
 *   <li>Preservação do resultado perante {@code MSG05} repetida após conclusão (T03),
 *       mesmo depois do prazo;</li>
 *   <li>Transição para {@code Expirada} e registo de ocorrência {@code PRAZO_EXPIRADO}
 *       pendente quando o prazo expira com a análise em aberto (T05);</li>
 *   <li>Registo de ocorrência pendente com chave {@code errorId} quando o envelope
 *       está danificado ou ilegível.</li>
 * </ul>
 */
public class ProcessadorPersistenciaComp06 {

    public static final String COMPONENT_ID = EtapaPipeline.COMP06.componentId();
    public static final String TOPICO_ENTRADA = EtapaPipeline.COMP06.topicoEntrada();
    public static final int SEQUENCIA_ESPERADA = 5;

    private final ContratoEstadoPipeline repositorio;
    private final Clock clock;

    public ProcessadorPersistenciaComp06(ContratoEstadoPipeline repositorio) {
        this(repositorio, Clock.systemUTC());
    }

    public ProcessadorPersistenciaComp06(ContratoEstadoPipeline repositorio, Clock clock) {
        this.repositorio = Objects.requireNonNull(repositorio, "repositorio é obrigatório");
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
    }

    /**
     * Processa uma {@code MSG05} em formato JSON textual. Se o envelope estiver danificado
     * ou violar o contrato mínimo, regista uma ocorrência pendente para {@code analise.rejeitados}.
     */
    public ResultadoPersistenciaComp06 processarJson(String msg05Json, OrigemMensagem origem) {
        Objects.requireNonNull(origem, "origem é obrigatória");
        Instant agora = clock.instant();

        if (msg05Json == null || msg05Json.isBlank()) {
            OcorrenciaRejeicao ocorrencia = repositorio.registarEnvelopeDanificado(
                    COMPONENT_ID,
                    "Mensagem vazia ou nula recebida em COMP06.",
                    origem,
                    agora,
                    msg05Json
            );
            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.ENVELOPE_DANIFICADO_REJEITADO,
                    null,
                    null,
                    ocorrencia,
                    ocorrencia.reason()
            );
        }

        EnvelopeMensagem msg05;
        try {
            msg05 = MensagemJson.ler(msg05Json);
        } catch (JsonProcessingException e) {
            OcorrenciaRejeicao ocorrencia = repositorio.registarEnvelopeDanificado(
                    COMPONENT_ID,
                    "Envelope JSON danificado ou ilegível em COMP06: " + e.getOriginalMessage(),
                    origem,
                    agora,
                    msg05Json
            );
            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.ENVELOPE_DANIFICADO_REJEITADO,
                    null,
                    null,
                    ocorrencia,
                    ocorrencia.reason()
            );
        }

        return processarEnvelope(msg05, msg05Json, origem, agora);
    }

    /** Processa um envelope {@code MSG05} já desserializado. */
    public ResultadoPersistenciaComp06 processarEnvelope(EnvelopeMensagem msg05, OrigemMensagem origem) {
        return processarEnvelope(msg05, paraJsonSeguro(msg05), origem, clock.instant());
    }

    private ResultadoPersistenciaComp06 processarEnvelope(
            EnvelopeMensagem msg05,
            String mensagemOriginal,
            OrigemMensagem origem,
            Instant agora
    ) {
        if (msg05 == null
                || msg05.analysisId() == null || msg05.analysisId().isBlank()
                || msg05.messageId() == null || msg05.messageId().isBlank()
                || msg05.deadlineAt() == null
                || msg05.schemaVersion() == null || msg05.schemaVersion().isBlank()
                || msg05.ofertaVersion() == null || msg05.ofertaVersion().isBlank()
                || msg05.criteriosVersion() == null || msg05.criteriosVersion().isBlank()) {
            OcorrenciaRejeicao ocorrencia = repositorio.registarEnvelopeDanificado(
                    COMPONENT_ID,
                    "Envelope MSG05 inválido: analysisId, messageId, deadlineAt e versões são obrigatórios.",
                    origem,
                    agora,
                    mensagemOriginal
            );
            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.ENVELOPE_DANIFICADO_REJEITADO,
                    null,
                    null,
                    ocorrencia,
                    ocorrencia.reason()
            );
        }

        if (msg05.sequenceNumber() != SEQUENCIA_ESPERADA) {
            OcorrenciaRejeicao ocorrencia = repositorio.registarFalhaDefinitiva(
                    COMPONENT_ID,
                    msg05.analysisId(),
                    msg05.messageId(),
                    OcorrenciaRejeicao.CODIGO_SEQUENCIA_INVALIDA,
                    "Sequência inválida em COMP06: esperado 5, recebido " + msg05.sequenceNumber() + ".",
                    msg05.deadlineAt(),
                    origem,
                    false,
                    agora,
                    mensagemOriginal
            );
            EstadoAnalise estadoAtual = repositorio.obterAnalise(msg05.analysisId())
                    .map(RegistoAnalise::estado)
                    .orElse(null);
            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.ENVELOPE_DANIFICADO_REJEITADO,
                    msg05.analysisId(),
                    estadoAtual,
                    ocorrencia,
                    ocorrencia.reason()
            );
        }

        if (msg05.payload() == null || !msg05.payload().path("alternativas").isArray()) {
            OcorrenciaRejeicao ocorrencia = repositorio.registarFalhaDefinitiva(
                    COMPONENT_ID,
                    msg05.analysisId(),
                    msg05.messageId(),
                    OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO,
                    "Contrato MSG05 inválido: payload.alternativas ausente ou não é um array.",
                    msg05.deadlineAt(),
                    origem,
                    true,
                    agora,
                    mensagemOriginal
            );
            EstadoAnalise estadoAtual = repositorio.obterAnalise(msg05.analysisId())
                    .map(RegistoAnalise::estado)
                    .orElse(EstadoAnalise.FALHADA);
            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.ENVELOPE_DANIFICADO_REJEITADO,
                    msg05.analysisId(),
                    estadoAtual,
                    ocorrencia,
                    ocorrencia.reason()
            );
        }

        return repositorio.processarMsg05Transacional(msg05, origem, agora, mensagemOriginal);
    }

    private static String paraJsonSeguro(EnvelopeMensagem msg) {
        if (msg == null) {
            return null;
        }
        try {
            return MensagemJson.escrever(msg);
        } catch (Exception e) {
            return null;
        }
    }
}
