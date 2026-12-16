package pt.interlink.classificacao;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.ControloFiltro;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.ResultadoValidacaoEtapa;
import pt.interlink.persistencia.ResultadoValidacaoEtapa.DecisaoConsumoEtapa;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.suporte.ConfiguracaoPipeline;

import java.time.Clock;
import java.util.Objects;

/**
 * Rota Apache Camel independente do componente COMP05 / Filtro B4 (Classificação e explicação).
 *
 * <p>Consome mensagens {@code MSG04} do tópico {@code analise.transbordos-avaliados},
 * delega a classificação e justificação em {@link ClassificadorTransbordosB4}, define
 * {@code analysisId} como chave de partição Kafka ({@link KafkaConstants#KEY}) e publica
 * a {@code MSG05} em {@code analise.resultados-classificados} para consumo por COMP06.</p>
 *
 * <p>Quando integrada com {@link ControloFiltro}, garante controlo de idempotência por
 * {@code (COMP05, messageId)}, validação de ordem e {@code deadlineAt}, e atualiza o estado da
 * análise para {@code A persistir} ({@code ultima_sequencia = 5}) após publicação confirmada.</p>
 */
public class RotaClassificacaoB4 extends RouteBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(RotaClassificacaoB4.class);

    /** Identificador único da rota no CamelContext. */
    public static final String ROUTE_ID = "rota-comp05-b4-classificacao";

    /** Tópico Kafka de entrada definido no catálogo de mensagens (Desafio 3). */
    public static final String TOPICO_ENTRADA = "analise.transbordos-avaliados";

    /** Tópico Kafka de saída definido no catálogo de mensagens (Desafio 3). */
    public static final String TOPICO_SAIDA = "analise.resultados-classificados";

    /** Grupo de consumidores Kafka dedicado a COMP05/B4. */
    public static final String GRUPO_CONSUMIDOR = "interlink-comp05-b4";

    private static final EtapaPipeline ETAPA = EtapaPipeline.COMP05_B4;
    private static final String PROP_ENTRADA = "b4.envelopeEntrada";
    private static final String PROP_COMMIT = "b4.commitKafka";
    private static final String PROP_INICIO_NS = "b4.inicioNs";
    private static final String PROP_PARTICAO = "b4.particao";

    /** URI Camel de origem (Kafka em produção ou {@code direct:} em testes). */
    private final String uriEntrada;

    /** URI Camel de destino (Kafka em produção ou {@code mock:} em testes). */
    private final String uriSaida;

    /** Lógica pura de negócio do filtro B4. */
    private final ClassificadorTransbordosB4 classificador;

    /** Contrato opcional de persistência de estado, idempotência, prazo e outbox. */
    private final ControloFiltro repositorio;

    /** Relógio UTC usado na validação de {@code deadlineAt} e registo de eventos. */
    private final Clock clock;

    /** Parser JSON usado para extrair {@code analysisId} no modo autónomo. */
    private final ObjectMapper mapper;

    /**
     * Construtor autónomo (sem repositório de estado), preservado para testes isolados.
     *
     * @param uriEntrada    endpoint Camel de consumo (MSG04).
     * @param uriSaida      endpoint Camel de publicação (MSG05).
     * @param classificador instância do classificador de transbordos B4.
     */
    public RotaClassificacaoB4(String uriEntrada, String uriSaida, ClassificadorTransbordosB4 classificador) {
        this(uriEntrada, uriSaida, classificador, null, Clock.systemUTC());
    }

    /**
     * Construtor integrado com {@link ControloFiltro} e relógio UTC do sistema.
     */
    public RotaClassificacaoB4(
            String uriEntrada,
            String uriSaida,
            ClassificadorTransbordosB4 classificador,
            ControloFiltro repositorio
    ) {
        this(uriEntrada, uriSaida, classificador, repositorio, Clock.systemUTC());
    }

    /**
     * Construtor completo com endpoints, contrato de estado e relógio injetável para testes.
     */
    public RotaClassificacaoB4(
            String uriEntrada,
            String uriSaida,
            ClassificadorTransbordosB4 classificador,
            ControloFiltro repositorio,
            Clock clock
    ) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriSaida = Objects.requireNonNull(uriSaida, "uriSaida é obrigatório");
        this.classificador = Objects.requireNonNull(classificador, "classificador é obrigatório");
        this.repositorio = repositorio;
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
        this.mapper = new ObjectMapper();
    }

    /**
     * Fábrica Kafka autónoma (sem repositório de estado), mantida por compatibilidade.
     */
    public static RotaClassificacaoB4 criarParaKafka(String brokers, ClassificadorTransbordosB4 classificador) {
        validarBrokers(brokers);
        String entrada = "kafka:" + ConfiguracaoPipeline.topicoEntrada(TOPICO_ENTRADA)
                + "?brokers=" + brokers
                + "&groupId=" + GRUPO_CONSUMIDOR
                + "&autoOffsetReset=earliest"
                + "&maxPartitionFetchBytes=" + ConfiguracaoPipeline.kafkaMaxRequestBytes();
        String saida = "kafka:" + ConfiguracaoPipeline.topicoSaida(TOPICO_SAIDA)
                + "?brokers=" + brokers
                + "&maxRequestSize=" + ConfiguracaoPipeline.kafkaMaxRequestBytes()
                + "&compressionCodec=gzip";
        return new RotaClassificacaoB4(entrada, saida, classificador);
    }

    /**
     * Fábrica pronta para produção sobre Kafka com controlo transacional de estado,
     * idempotência, verificação de {@code deadlineAt} e confirmação manual de offset.
     */
    public static RotaClassificacaoB4 criarParaKafka(
            String brokers,
            ClassificadorTransbordosB4 classificador,
            ControloFiltro repositorio
    ) {
        return criarParaKafka(brokers, ConfiguracaoPipeline.groupId(GRUPO_CONSUMIDOR), classificador, repositorio, Clock.systemUTC());
    }

    /**
     * Fábrica Kafka parametrizável (permite indicar {@code groupId} e {@link Clock} em testes de integração).
     */
    public static RotaClassificacaoB4 criarParaKafka(
            String brokers,
            String groupId,
            ClassificadorTransbordosB4 classificador,
            ControloFiltro repositorio,
            Clock clock
    ) {
        validarBrokers(brokers);
        Objects.requireNonNull(repositorio, "repositorio é obrigatório na fábrica Kafka com estado");
        String topicoIn = ConfiguracaoPipeline.topicoEntrada(TOPICO_ENTRADA);
        String topicoOut = ConfiguracaoPipeline.topicoSaida(TOPICO_SAIDA);
        String grupo = (groupId == null || groupId.isBlank()) ? ConfiguracaoPipeline.groupId(GRUPO_CONSUMIDOR) : groupId;
        int maxBytes = ConfiguracaoPipeline.kafkaMaxRequestBytes();

        String entrada = "kafka:" + topicoIn
                + "?brokers=" + brokers
                + "&groupId=" + grupo
                + "&autoOffsetReset=earliest"
                + "&autoCommitEnable=false"
                + "&allowManualCommit=true"
                + "&breakOnFirstError=true"
                + "&maxPartitionFetchBytes=" + maxBytes;
        String saida = "kafka:" + topicoOut
                + "?brokers=" + brokers
                + "&synchronous=true"
                + "&maxRequestSize=" + maxBytes
                + "&compressionCodec=gzip";

        return new RotaClassificacaoB4(entrada, saida, classificador, repositorio, clock);
    }

    private static void validarBrokers(String brokers) {
        if (brokers == null || brokers.isBlank()) {
            throw new IllegalArgumentException("O endereço do broker Kafka é obrigatório.");
        }
    }

    @Override
    public void configure() {
        if (repositorio == null) {
            from(uriEntrada)
                    .routeId(ROUTE_ID)
                    .process(exchange -> {
                        String msg04Json = exchange.getMessage().getBody(String.class);
                        String msg05Json = classificador.classificarJson(msg04Json);

                        JsonNode msg05 = mapper.readTree(msg05Json);
                        String analysisId = msg05.path("analysisId").asText();

                        exchange.getMessage().setHeader(KafkaConstants.KEY, analysisId);
                        exchange.getMessage().setBody(msg05Json);
                    })
                    .to(uriSaida);
            return;
        }

        from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(this::prepararMensagemComEstado)
                .to(uriSaida)
                .process(this::concluirEtapa);
    }

    private void prepararMensagemComEstado(Exchange exchange) throws Exception {
        exchange.setProperty(PROP_INICIO_NS, System.nanoTime());
        KafkaManualCommit commit = exchange.getMessage()
                .getHeader(KafkaConstants.MANUAL_COMMIT, KafkaManualCommit.class);
        if (commit != null) {
            exchange.setProperty(PROP_COMMIT, commit);
        }

        String topico = exchange.getMessage().getHeader(KafkaConstants.TOPIC, String.class);
        if (topico == null || topico.isBlank()) {
            topico = TOPICO_ENTRADA;
        }
        Integer particao = exchange.getMessage().getHeader(KafkaConstants.PARTITION, Integer.class);
        Long offset = exchange.getMessage().getHeader(KafkaConstants.OFFSET, Long.class);
        exchange.setProperty(PROP_PARTICAO, particao);
        OrigemMensagem origem = new OrigemMensagem(topico, particao, offset);

        String msg04Json = exchange.getMessage().getBody(String.class);
        if (msg04Json == null || msg04Json.isBlank()) {
            LOG.warn("[COMP05] replica={} particao={} offset={} evento=ENVELOPE_DANIFICADO motivo=MSG04_VAZIA",
                    ConfiguracaoPipeline.identificadorReplica(), particao, offset);
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "MSG04 vazia ou nula recebida em COMP05/B4.",
                    origem,
                    clock.instant(),
                    msg04Json
            );
            terminarSemPublicar(exchange);
            return;
        }

        EnvelopeMensagem entrada;
        try {
            entrada = MensagemJson.ler(msg04Json);
        } catch (JsonProcessingException e) {
            LOG.warn("[COMP05] replica={} particao={} offset={} evento=ENVELOPE_DANIFICADO motivo={}",
                    ConfiguracaoPipeline.identificadorReplica(), particao, offset, e.getOriginalMessage());
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "Envelope MSG04 ilegível em COMP05/B4: " + e.getOriginalMessage(),
                    origem,
                    clock.instant(),
                    msg04Json
            );
            terminarSemPublicar(exchange);
            return;
        }

        if (entrada == null
                || entrada.analysisId() == null || entrada.analysisId().isBlank()
                || entrada.messageId() == null || entrada.messageId().isBlank()
                || entrada.deadlineAt() == null) {
            LOG.warn("[COMP05] replica={} particao={} offset={} evento=ENVELOPE_DANIFICADO motivo=CAMPOS_OBRIGATORIOS_AUSENTES",
                    ConfiguracaoPipeline.identificadorReplica(), particao, offset);
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "Envelope MSG04 inválido em COMP05/B4: analysisId, messageId e deadlineAt são obrigatórios.",
                    origem,
                    clock.instant(),
                    msg04Json
            );
            terminarSemPublicar(exchange);
            return;
        }

        ResultadoValidacaoEtapa validacao = repositorio.verificarEntradaEtapa(ETAPA, entrada, origem, clock.instant(), msg04Json);
        if (!validacao.deveProcessar()) {
            LOG.info("[COMP05] replica={} analysisId={} messageId={} particao={} evento={}",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(),
                    particao, validacao.decisao());
            if (validacao.decisao() == DecisaoConsumoEtapa.FORA_DE_ORDEM_AGUARDAR) {
                throw new IllegalStateException(validacao.detalhe());
            }
            terminarSemPublicar(exchange);
            return;
        }


        String msg05Json;
        try {
            msg05Json = classificador.classificarJson(msg04Json);
        } catch (IllegalArgumentException e) {
            LOG.warn("[COMP05] replica={} analysisId={} messageId={} evento=REJEITADA_CONTRATO motivo={}",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(), e.getMessage());
            repositorio.registarFalhaDefinitiva(
                    ETAPA.componentId(),
                    entrada.analysisId(),
                    entrada.messageId(),
                    OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO,
                    e.getMessage(),
                    entrada.deadlineAt(),
                    origem,
                    true,
                    clock.instant(),
                    msg04Json
            );
            terminarSemPublicar(exchange);
            return;
        } catch (RuntimeException e) {
            LOG.error("[COMP05] replica={} analysisId={} messageId={} evento=FALHA_TECNICA motivo={}",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(), e.getMessage());
            repositorio.registarFalhaDefinitiva(
                    ETAPA.componentId(),
                    entrada.analysisId(),
                    entrada.messageId(),
                    OcorrenciaRejeicao.CODIGO_FALHA_TECNICA,
                    "Erro inesperado em B4: " + e.getMessage(),
                    entrada.deadlineAt(),
                    origem,
                    true,
                    clock.instant(),
                    msg04Json
            );
            terminarSemPublicar(exchange);
            return;
        }

        // Revalida o prazo global antes de publicar a MSG05
        validacao = repositorio.verificarEntradaEtapa(ETAPA, entrada, origem, clock.instant(), msg04Json);
        if (!validacao.deveProcessar()) {
            LOG.info("[COMP05] replica={} analysisId={} messageId={} particao={} evento={} fase=PRE_PUBLICACAO",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(),
                    particao, validacao.decisao());
            if (validacao.decisao() == DecisaoConsumoEtapa.FORA_DE_ORDEM_AGUARDAR) {
                throw new IllegalStateException(validacao.detalhe());
            }
            terminarSemPublicar(exchange);
            return;
        }

        exchange.setProperty(PROP_ENTRADA, entrada);
        exchange.getMessage().setHeader(KafkaConstants.KEY, entrada.analysisId());
        exchange.getMessage().setBody(msg05Json);
    }

    private void concluirEtapa(Exchange exchange) {
        EnvelopeMensagem entrada = exchange.getProperty(PROP_ENTRADA, EnvelopeMensagem.class);
        boolean registada = repositorio.registarConclusaoEtapa(
                ETAPA,
                entrada.analysisId(),
                entrada.messageId(),
                clock.instant()
        );
        if (!registada && !repositorio.jaConsumiu(ETAPA.componentId(), entrada.messageId())) {
            throw new IllegalStateException("Não foi possível registar a conclusão de COMP05/B4.");
        }
        Long inicioNs = exchange.getProperty(PROP_INICIO_NS, Long.class);
        long duracaoMs = inicioNs == null ? -1 : (System.nanoTime() - inicioNs) / 1_000_000L;
        LOG.info("[COMP05] replica={} analysisId={} messageId={} particao={} duracaoMs={} evento=MSG05_PUBLICADA",
                ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(),
                exchange.getProperty(PROP_PARTICAO), duracaoMs);
        confirmarConsumo(exchange);
    }

    private void terminarSemPublicar(Exchange exchange) {
        confirmarConsumo(exchange);
        exchange.setRouteStop(true);
    }

    private void confirmarConsumo(Exchange exchange) {
        KafkaManualCommit commit = exchange.getProperty(PROP_COMMIT, KafkaManualCommit.class);
        if (commit != null) {
            commit.commit();
        }
    }
}
