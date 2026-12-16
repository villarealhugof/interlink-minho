package pt.interlink.persistencia;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.persistencia.ResultadoPersistenciaComp06.DecisaoPersistencia;
import pt.interlink.persistencia.ResultadoValidacaoEtapa.DecisaoConsumoEtapa;
import pt.interlink.rejeitados.OcorrenciaPendente;
import pt.interlink.rejeitados.OcorrenciaPendente.EstadoPublicacao;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.rejeitados.RegistoDiagnostico;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Implementação em memória, thread-safe e determinística de {@link ContratoEstadoPipeline}.
 *
 * <p>Reproduz integralmente as regras transacionais e de idempotência do esquema PostgreSQL
 * para permitir testes unitários rápidos e independentes de serviços externos (incluindo o
 * {@code mvn verify} executado dentro do {@code Dockerfile}).</p>
 */
public class RepositorioPipelineMemoria implements ContratoEstadoPipeline {

    private static final Duration RETENCAO_30_DIAS = Duration.ofDays(30);

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final Supplier<String> geradorErrorId;

    private final Map<String, RegistoAnalise> analises = new HashMap<>();
    private final Set<String> consumosPorComponenteMensagem = new HashSet<>();
    private final Set<String> consumosPorAnaliseComponente = new HashSet<>();
    private final Map<String, ResultadoAnalisePersistido> resultados = new HashMap<>();
    private final Map<String, OcorrenciaPendente> ocorrenciasPendentes = new HashMap<>();
    private final Map<String, RegistoDiagnostico> diagnosticos = new HashMap<>();
    private final Map<String, ResultadoRealtimePersistido> resultadosRealtime = new HashMap<>();

    public RepositorioPipelineMemoria() {
        this(() -> "ERR-" + UUID.randomUUID());
    }

    public RepositorioPipelineMemoria(Supplier<String> geradorErrorId) {
        this.geradorErrorId = Objects.requireNonNull(geradorErrorId, "geradorErrorId é obrigatório");
    }

    @Override
    public synchronized RegistoAnalise registarAnalisePendente(EnvelopeMensagem msg01, Instant agora) {
        Objects.requireNonNull(msg01, "msg01 é obrigatória");
        Objects.requireNonNull(agora, "agora é obrigatório");

        RegistoAnalise existente = analises.get(msg01.analysisId());
        if (existente != null) {
            return existente;
        }

        RegistoAnalise novo = new RegistoAnalise(
                msg01.analysisId(),
                EstadoAnalise.PENDENTE,
                EtapaPipeline.COMP01.componentId(),
                1,
                msg01.schemaVersion(),
                msg01.ofertaVersion(),
                msg01.criteriosVersion(),
                msg01.payload().deepCopy(),
                agora,
                msg01.deadlineAt(),
                agora,
                null,
                null
        );
        analises.put(novo.analysisId(), novo);
        return novo;
    }

    @Override
    public synchronized ResultadoValidacaoEtapa verificarEntradaEtapa(
            EtapaPipeline etapa,
            EnvelopeMensagem mensagem,
            OrigemMensagem origem,
            Instant agora
    ) {
        Objects.requireNonNull(etapa, "etapa é obrigatória");
        Objects.requireNonNull(mensagem, "mensagem é obrigatória");
        Objects.requireNonNull(origem, "origem é obrigatória");
        Objects.requireNonNull(agora, "agora é obrigatório");

        String componentId = etapa.componentId();
        String analysisId = mensagem.analysisId();
        String messageId = mensagem.messageId();

        // 1. Idempotência por (componentId, messageId)
        if (consumosPorComponenteMensagem.contains(chaveConsumo(componentId, messageId))) {
            EstadoAnalise estado = Optional.ofNullable(analises.get(analysisId))
                    .map(RegistoAnalise::estado)
                    .orElse(null);
            return new ResultadoValidacaoEtapa(
                    DecisaoConsumoEtapa.DUPLICADA_IGNORAR,
                    estado,
                    null,
                    "Mensagem já consumida por " + componentId + " (idempotência)."
            );
        }

        // 2. Validação da sequência esperada para a etapa
        if (mensagem.sequenceNumber() != etapa.sequenceEntrada()) {
            OcorrenciaRejeicao ocorrencia = registarFalhaDefinitiva(
                    componentId,
                    analysisId,
                    messageId,
                    OcorrenciaRejeicao.CODIGO_SEQUENCIA_INVALIDA,
                    "Sequência inválida para " + componentId + ": esperado "
                            + etapa.sequenceEntrada() + ", recebido " + mensagem.sequenceNumber() + ".",
                    mensagem.deadlineAt(),
                    origem,
                    false,
                    agora,
                    paraJsonSeguro(mensagem)
            );
            EstadoAnalise estado = Optional.ofNullable(analises.get(analysisId))
                    .map(RegistoAnalise::estado)
                    .orElse(null);
            return new ResultadoValidacaoEtapa(
                    DecisaoConsumoEtapa.SEQUENCIA_INVALIDA_REJEITAR,
                    estado,
                    ocorrencia,
                    ocorrencia.reason()
            );
        }

        RegistoAnalise analise = analises.get(analysisId);

        // 3. Análise já em estado terminal -> não alterar nem reativar
        if (analise != null && analise.estado().isTerminal()) {
            return new ResultadoValidacaoEtapa(
                    DecisaoConsumoEtapa.TERMINAL_IGNORAR,
                    analise.estado(),
                    null,
                    "Análise já se encontra no estado terminal " + analise.estado().valor() + "."
            );
        }

        // 4. Verificação do prazo global (deadlineAt)
        Instant deadline = analise != null ? analise.deadlineAt() : mensagem.deadlineAt();
        if (deadline != null && agora.isAfter(deadline)) {
            OcorrenciaRejeicao ocorrencia = criarOcorrencia(
                    componentId,
                    analysisId,
                    messageId,
                    OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO,
                    "Prazo global ultrapassado antes do processamento em " + componentId + ".",
                    deadline,
                    origem,
                    agora
            ).comMensagemOriginal(paraJsonSeguro(mensagem));
            if (analise != null) {
                analises.put(analysisId, comEstadoTerminal(analise, EstadoAnalise.EXPIRADA, agora));
            }
            guardarPendente(ocorrencia, agora);
            return new ResultadoValidacaoEtapa(
                    DecisaoConsumoEtapa.EXPIRADA_REJEITAR,
                    EstadoAnalise.EXPIRADA,
                    ocorrencia,
                    ocorrencia.reason()
            );
        }

        // 5. Verificação de ordem com base na última etapa concluída
        if (analise != null) {
            if (consumosPorAnaliseComponente.contains(chaveAnaliseComponente(analysisId, componentId))
                    || analise.ultimaSequencia() >= etapa.sequenceSaida()) {
                return new ResultadoValidacaoEtapa(
                        DecisaoConsumoEtapa.DUPLICADA_IGNORAR,
                        analise.estado(),
                        null,
                        "Etapa " + componentId + " já concluída para a análise " + analysisId + "."
                );
            }
            if (etapa.sequenceEntrada() > analise.ultimaSequencia()) {
                return new ResultadoValidacaoEtapa(
                        DecisaoConsumoEtapa.FORA_DE_ORDEM_AGUARDAR,
                        analise.estado(),
                        null,
                        "Dependência anterior ainda não concluída (última sequência="
                                + analise.ultimaSequencia() + ", esperada=" + etapa.sequenceEntrada() + ")."
                );
            }
        }

        return new ResultadoValidacaoEtapa(
                DecisaoConsumoEtapa.PROCESSAR,
                analise != null ? analise.estado() : EstadoAnalise.PENDENTE,
                null,
                "Mensagem validada para processamento em " + componentId + "."
        );
    }

    @Override
    public synchronized boolean registarConclusaoEtapa(
            EtapaPipeline etapa,
            String analysisId,
            String messageId,
            Instant agora
    ) {
        Objects.requireNonNull(etapa, "etapa é obrigatória");
        Objects.requireNonNull(analysisId, "analysisId é obrigatório");
        Objects.requireNonNull(messageId, "messageId é obrigatório");
        Objects.requireNonNull(agora, "agora é obrigatório");

        RegistoAnalise analise = analises.get(analysisId);
        if (analise == null || analise.estado().isTerminal()) {
            return false;
        }
        String chaveMsg = chaveConsumo(etapa.componentId(), messageId);
        String chaveEtapa = chaveAnaliseComponente(analysisId, etapa.componentId());
        if (consumosPorComponenteMensagem.contains(chaveMsg)
                || consumosPorAnaliseComponente.contains(chaveEtapa)) {
            return false;
        }
        if (analise.ultimaSequencia() != etapa.sequenceEntrada()) {
            return false;
        }

        consumosPorComponenteMensagem.add(chaveMsg);
        consumosPorAnaliseComponente.add(chaveEtapa);

        analises.put(analysisId, new RegistoAnalise(
                analise.analysisId(),
                etapa.estadoAposConclusao(),
                etapa.componentId(),
                etapa.sequenceSaida(),
                analise.schemaVersion(),
                analise.ofertaVersion(),
                analise.criteriosVersion(),
                analise.pedido(),
                analise.criadoEm(),
                analise.deadlineAt(),
                agora,
                null,
                null
        ));
        return true;
    }

    @Override
    public synchronized OcorrenciaRejeicao registarFalhaDefinitiva(
            String componentId,
            String analysisId,
            String messageId,
            String code,
            String reason,
            Instant deadlineAt,
            OrigemMensagem origem,
            boolean marcarAnaliseFalhada,
            Instant agora
    ) {
        return registarFalhaDefinitiva(componentId, analysisId, messageId, code, reason,
                deadlineAt, origem, marcarAnaliseFalhada, agora, null);
    }

    @Override
    public synchronized OcorrenciaRejeicao registarFalhaDefinitiva(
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
        Objects.requireNonNull(agora, "agora é obrigatório");
        OcorrenciaRejeicao ocorrencia = criarOcorrencia(
                componentId, analysisId, messageId, code, reason, deadlineAt, origem, agora
        ).comMensagemOriginal(originalPayload);
        if (marcarAnaliseFalhada && analysisId != null && !analysisId.isBlank()) {
            RegistoAnalise analise = analises.get(analysisId);
            if (analise != null && !analise.estado().isTerminal()) {
                analises.put(analysisId, comEstadoTerminal(analise, EstadoAnalise.FALHADA, agora));
            }
        }
        guardarPendente(ocorrencia, agora);
        return ocorrencia;
    }

    @Override
    public synchronized OcorrenciaRejeicao registarEnvelopeDanificado(
            String componentId,
            String reason,
            OrigemMensagem origem,
            Instant agora
    ) {
        return registarEnvelopeDanificado(componentId, reason, origem, agora, null);
    }

    @Override
    public synchronized OcorrenciaRejeicao registarEnvelopeDanificado(
            String componentId,
            String reason,
            OrigemMensagem origem,
            Instant agora,
            String originalPayload
    ) {
        Objects.requireNonNull(agora, "agora é obrigatório");
        OcorrenciaRejeicao ocorrencia = criarOcorrencia(
                componentId,
                null,
                null,
                OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO,
                reason,
                null,
                origem,
                agora
        ).comMensagemOriginal(originalPayload);
        guardarPendente(ocorrencia, agora);
        return ocorrencia;
    }

    @Override
    public synchronized ResultadoPersistenciaComp06 processarMsg05Transacional(
            EnvelopeMensagem msg05,
            OrigemMensagem origem,
            Instant agora
    ) {
        return processarMsg05Transacional(msg05, origem, agora, paraJsonSeguro(msg05));
    }

    @Override
    public synchronized ResultadoPersistenciaComp06 processarMsg05Transacional(
            EnvelopeMensagem msg05, OrigemMensagem origem, Instant agora, String original) {
        Objects.requireNonNull(msg05, "msg05 é obrigatória");
        Objects.requireNonNull(origem, "origem é obrigatória");
        Objects.requireNonNull(agora, "agora é obrigatório");

        String analysisId = msg05.analysisId();
        String messageId = msg05.messageId();
        String comp06 = EtapaPipeline.COMP06.componentId();

        // 1. Verificar duplicação por (COMP06, messageId) -> preserva resultado mesmo após prazo (T03)
        if (consumosPorComponenteMensagem.contains(chaveConsumo(comp06, messageId))) {
            EstadoAnalise estado = Optional.ofNullable(analises.get(analysisId))
                    .map(RegistoAnalise::estado)
                    .orElse(EstadoAnalise.CONCLUIDA);
            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.DUPLICADA_PRESERVADA,
                    analysisId,
                    estado,
                    null,
                    "MSG05 repetida reconhecida por messageId; resultado anterior preservado."
            );
        }

        // 2. Obter ou inicializar registo de análise (suporta execução autónoma de COMP06 a partir de MSG05)
        RegistoAnalise analise = analises.get(analysisId);
        if (analise == null) {
            JsonNode pedidoNode = msg05.payload().path("pedido");
            analise = new RegistoAnalise(
                    analysisId,
                    EstadoAnalise.A_PERSISTIR,
                    EtapaPipeline.COMP05_B4.componentId(),
                    5,
                    msg05.schemaVersion(),
                    msg05.ofertaVersion(),
                    msg05.criteriosVersion(),
                    pedidoNode.isMissingNode() ? MAPPER.createObjectNode() : pedidoNode.deepCopy(),
                    msg05.timestamp() != null ? msg05.timestamp() : agora,
                    msg05.deadlineAt(),
                    agora,
                    null,
                    null
            );
            analises.put(analysisId, analise);
        }

        // 3. Já concluída -> preservar resultado mesmo que a repetição chegue após deadlineAt (secção 5.1 / T03)
        if (analise.estado() == EstadoAnalise.CONCLUIDA) {
            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.DUPLICADA_PRESERVADA,
                    analysisId,
                    EstadoAnalise.CONCLUIDA,
                    null,
                    "Análise já Concluída; resultado preservado sem duplicação."
            );
        }

        // 4. Já num estado terminal (Expirada ou Falhada) -> nunca gravar resultado nem reativar
        if (analise.estado() == EstadoAnalise.EXPIRADA || analise.estado() == EstadoAnalise.FALHADA) {
            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.TERMINAL_IGNORADA,
                    analysisId,
                    analise.estado(),
                    null,
                    "Análise já no estado terminal " + analise.estado().valor() + "; resultado não gravado."
            );
        }

        // 5. Validar prazo global (deadlineAt) enquanto a análise está aberta (T05)
        Instant deadline = analise.deadlineAt() != null ? analise.deadlineAt() : msg05.deadlineAt();
        if (deadline != null && agora.isAfter(deadline)) {
            OcorrenciaRejeicao ocorrencia = criarOcorrencia(
                    comp06,
                    analysisId,
                    messageId,
                    OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO,
                    "Prazo global ultrapassado antes da persistência.",
                    deadline,
                    origem,
                    agora
            ).comMensagemOriginal(original);
            analises.put(analysisId, comEstadoTerminal(analise, EstadoAnalise.EXPIRADA, agora));
            guardarPendente(ocorrencia, agora);
            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.EXPIRADA_REJEITADA,
                    analysisId,
                    EstadoAnalise.EXPIRADA,
                    ocorrencia,
                    "Prazo global expirado; análise marcada como Expirada e ocorrência PRAZO_EXPIRADO pendente."
            );
        }

        // 6. Verificar dependência de etapas anteriores (T06: exige conclusão de B4 -> A persistir / seq 5)
        if (analise.estado() != EstadoAnalise.A_PERSISTIR && analise.ultimaSequencia() < 5) {
            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.FORA_DE_ORDEM_AGUARDAR,
                    analysisId,
                    analise.estado(),
                    null,
                    "MSG05 recebida antes da conclusão de B4 (estado=" + analise.estado().valor()
                            + ", ultimaSequencia=" + analise.ultimaSequencia() + ")."
            );
        }

        // 7. Caso válido: gravar resultado, consumo e estado Concluída atomicamente
        JsonNode msg05Tree = MAPPER.valueToTree(msg05);
        ResultadoAnalisePersistido persistido = new ResultadoAnalisePersistido(
                analysisId,
                messageId,
                msg05.causationId(),
                msg05.schemaVersion(),
                msg05.ofertaVersion(),
                msg05.criteriosVersion(),
                msg05.payload().path("pedido").deepCopy(),
                msg05.payload().path("alternativas").deepCopy(),
                msg05Tree,
                agora,
                agora.plus(RETENCAO_30_DIAS)
        );
        resultados.putIfAbsent(analysisId, persistido);
        consumosPorComponenteMensagem.add(chaveConsumo(comp06, messageId));
        consumosPorAnaliseComponente.add(chaveAnaliseComponente(analysisId, comp06));
        analises.put(analysisId, new RegistoAnalise(
                analise.analysisId(),
                EstadoAnalise.CONCLUIDA,
                comp06,
                5,
                analise.schemaVersion(),
                analise.ofertaVersion(),
                analise.criteriosVersion(),
                analise.pedido(),
                analise.criadoEm(),
                analise.deadlineAt(),
                agora,
                agora,
                agora.plus(RETENCAO_30_DIAS)
        ));

        return new ResultadoPersistenciaComp06(
                DecisaoPersistencia.CONCLUIDA_PERSISTIDA,
                analysisId,
                EstadoAnalise.CONCLUIDA,
                null,
                "Resultado persistido e análise marcada como Concluída."
        );
    }

    @Override
    public synchronized ResultadoRealtimePersistido persistirResultadoRealtime(
            String reavaliacaoId,
            String analysisId,
            JsonNode resultadoRealtimeB4,
            Instant agora
    ) {
        ResultadoRealtimePersistido registo = ExtratorResultadoRealtime.construir(
                reavaliacaoId, analysisId, resultadoRealtimeB4, agora
        );
        resultadosRealtime.putIfAbsent(reavaliacaoId, registo);
        return resultadosRealtime.get(reavaliacaoId);
    }

    @Override
    public synchronized boolean jaConsumiu(String componentId, String messageId) {
        return consumosPorComponenteMensagem.contains(chaveConsumo(componentId, messageId));
    }

    @Override
    public synchronized Optional<RegistoAnalise> obterAnalise(String analysisId) {
        return Optional.ofNullable(analises.get(analysisId));
    }

    @Override
    public synchronized List<RegistoAnalise> listarAnalises() {
        return analises.values().stream()
                .sorted(Comparator.comparing(RegistoAnalise::criadoEm).reversed()
                        .thenComparing(RegistoAnalise::analysisId))
                .toList();
    }

    @Override
    public synchronized Optional<ResultadoAnalisePersistido> obterResultado(String analysisId) {
        return Optional.ofNullable(resultados.get(analysisId));
    }

    @Override
    public synchronized int contarResultados(String analysisId) {
        return resultados.containsKey(analysisId) ? 1 : 0;
    }

    @Override
    public synchronized List<OcorrenciaPendente> listarOcorrenciasPendentes() {
        return ocorrenciasPendentes.values().stream()
                .filter(p -> p.estadoPublicacao() == EstadoPublicacao.PENDENTE)
                .sorted(Comparator.comparing(OcorrenciaPendente::criadoEm)
                        .thenComparing(p -> p.ocorrencia().errorId()))
                .toList();
    }

    @Override
    public synchronized boolean marcarOcorrenciaPublicada(String errorId, Instant publicadoEm) {
        OcorrenciaPendente pendente = ocorrenciasPendentes.get(errorId);
        if (pendente == null || pendente.estadoPublicacao() == EstadoPublicacao.PUBLICADA) {
            return false;
        }
        ocorrenciasPendentes.put(errorId, new OcorrenciaPendente(
                pendente.ocorrencia(),
                pendente.chaveKafka(),
                EstadoPublicacao.PUBLICADA,
                pendente.criadoEm(),
                publicadoEm
        ));
        return true;
    }

    @Override
    public synchronized boolean registarDiagnosticoRejeicao(OcorrenciaRejeicao ocorrencia, Instant registadoEm) {
        Objects.requireNonNull(ocorrencia, "ocorrencia é obrigatória");
        Objects.requireNonNull(registadoEm, "registadoEm é obrigatório");
        if (diagnosticos.containsKey(ocorrencia.errorId())) {
            return false;
        }
        diagnosticos.put(ocorrencia.errorId(), new RegistoDiagnostico(
                ocorrencia,
                registadoEm,
                registadoEm.plus(RETENCAO_30_DIAS)
        ));
        return true;
    }

    @Override
    public synchronized Optional<RegistoDiagnostico> obterDiagnostico(String errorId) {
        return Optional.ofNullable(diagnosticos.get(errorId));
    }

    @Override
    public synchronized int contarDiagnosticos(String errorId) {
        return diagnosticos.containsKey(errorId) ? 1 : 0;
    }

    @Override
    public synchronized List<RegistoDiagnostico> listarDiagnosticos() {
        return diagnosticos.values().stream()
                .sorted(Comparator.comparing(RegistoDiagnostico::registadoEm)
                        .thenComparing(d -> d.ocorrencia().errorId()))
                .toList();
    }

    @Override
    public synchronized Optional<ResultadoRealtimePersistido> obterResultadoRealtime(String reavaliacaoId) {
        return Optional.ofNullable(resultadosRealtime.get(reavaliacaoId));
    }

    @Override
    public synchronized List<ResultadoRealtimePersistido> listarResultadosRealtimePorAnalise(String analysisId) {
        return resultadosRealtime.values().stream()
                .filter(r -> Objects.equals(analysisId, r.analysisId()))
                .sorted(Comparator.comparing(ResultadoRealtimePersistido::persistidoEm)
                        .thenComparing(ResultadoRealtimePersistido::reavaliacaoId))
                .toList();
    }

    @Override
    public synchronized List<ResultadoRealtimePersistido> listarResultadosRealtime() {
        return resultadosRealtime.values().stream()
                .sorted(Comparator.comparing(ResultadoRealtimePersistido::persistidoEm).reversed()
                        .thenComparing(ResultadoRealtimePersistido::reavaliacaoId))
                .toList();
    }

    private OcorrenciaRejeicao criarOcorrencia(
            String componentId,
            String analysisId,
            String messageId,
            String code,
            String reason,
            Instant deadlineAt,
            OrigemMensagem origem,
            Instant agora
    ) {
        return new OcorrenciaRejeicao(
                geradorErrorId.get(),
                OcorrenciaRejeicao.SCHEMA_VERSION_PADRAO,
                agora.truncatedTo(ChronoUnit.SECONDS),
                analysisId,
                messageId,
                componentId,
                code,
                reason,
                deadlineAt,
                origem
        );
    }

    private void guardarPendente(OcorrenciaRejeicao ocorrencia, Instant agora) {
        ocorrenciasPendentes.put(ocorrencia.errorId(), new OcorrenciaPendente(
                ocorrencia,
                ocorrencia.chaveKafka(),
                EstadoPublicacao.PENDENTE,
                agora,
                null
        ));
    }

    private static RegistoAnalise comEstadoTerminal(RegistoAnalise atual, EstadoAnalise estadoTerminal, Instant agora) {
        return new RegistoAnalise(
                atual.analysisId(),
                estadoTerminal,
                atual.ultimaEtapaConcluida(),
                atual.ultimaSequencia(),
                atual.schemaVersion(),
                atual.ofertaVersion(),
                atual.criteriosVersion(),
                atual.pedido(),
                atual.criadoEm(),
                atual.deadlineAt(),
                agora,
                agora,
                agora.plus(RETENCAO_30_DIAS)
        );
    }

    private static String paraJsonSeguro(Object obj) {
        try {
            return MAPPER.writeValueAsString(obj);
        } catch (Exception e) {
            return null;
        }
    }

    private static String chaveConsumo(String componentId, String messageId) {
        return componentId + "::" + messageId;
    }

    private static String chaveAnaliseComponente(String analysisId, String componentId) {
        return analysisId + "::" + componentId;
    }
}
