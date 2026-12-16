package pt.interlink.selecao;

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
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.suporte.ConfiguracaoPipeline;

import java.time.Clock;
import java.util.Objects;

/**
 * Rota Apache Camel do componente COMP02 / Filtro B1 (Seleção de serviços ativos).
 *
 * <p>Consome mensagens {@code MSG01} do tópico {@code analise.pedido}, delega a seleção em
 * {@link SeletorServicosB1}, define {@code analysisId} como chave de partição Kafka
 * ({@link KafkaConstants#KEY}) e publica a {@code MSG02} em {@code analise.servicos-ativos}.</p>
 *
 * <p>Dois modos, como em {@code RotaAvaliacaoB3}:</p>
 * <ul>
 *   <li><b>Sem estado</b> (construtor de 3 argumentos): só transforma MSG01 em MSG02; usado em
 *       testes em memória com {@code direct:}/{@code mock:}.</li>
 *   <li><b>Com estado</b> ({@link ControloFiltro}, mesmo fluxo de {@code RotaPesquisaB2}):
 *       valida a entrada com {@code verificarEntradaEtapa(COMP02_B1, ...)}, não republica
 *       duplicados, regista a conclusão com {@code registarConclusaoEtapa(COMP02_B1, ...)} depois
 *       de publicar a MSG02 e só então confirma o offset Kafka (commit manual).</li>
 * </ul>
 */
public class RotaSelecaoB1 extends RouteBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(RotaSelecaoB1.class);

    /** Identificador único da rota no CamelContext (útil para diagnóstico e logs). */
    public static final String ROUTE_ID = "rota-comp02-b1-selecao";

    /** Tópico Kafka de entrada definido no catálogo de mensagens (Desafio 3). */
    public static final String TOPICO_ENTRADA = "analise.pedido";

    /** Tópico Kafka de saída definido no catálogo de mensagens (Desafio 3). */
    public static final String TOPICO_SAIDA = "analise.servicos-ativos";

    /** Grupo de consumidores Kafka dedicado a COMP02/B1. */
    public static final String GRUPO_CONSUMIDOR = "interlink-comp02-b1";

    private static final EtapaPipeline ETAPA = EtapaPipeline.COMP02_B1;

    private static final String PROP_ENTRADA = "b1.envelopeEntrada";

    private static final String PROP_COMMIT = "b1.commitKafka";
    private static final String PROP_INICIO_NS = "b1.inicioNs";
    private static final String PROP_PARTICAO = "b1.particao";

    /** URI Camel de origem (Kafka em execução real ou {@code direct:} em testes). */
    private final String uriEntrada;

    /** URI Camel de destino (Kafka em execução real ou {@code mock:} em testes). */
    private final String uriSaida;

    /** Lógica de negócio do filtro B1. */
    private final SeletorServicosB1 seletor;

    /** Contrato de estado de COMP06; {@code null} no modo sem estado. */
    private final ControloFiltro repositorio;

    /** Relógio usado nas verificações de prazo e nos registos de estado. */
    private final Clock clock;

    /** Parser JSON usado para extrair {@code analysisId} como chave Kafka (modo sem estado). */
    private final ObjectMapper mapper = new ObjectMapper();

    /**
     * Construtor sem estado (mantido para os testes em memória já existentes).
     *
     * @param uriEntrada endpoint Camel de consumo (MSG01).
     * @param uriSaida   endpoint Camel de publicação (MSG02).
     * @param seletor    instância do seletor de serviços ativos B1.
     */
    public RotaSelecaoB1(String uriEntrada, String uriSaida, SeletorServicosB1 seletor) {
        this(uriEntrada, uriSaida, seletor, null, Clock.systemUTC());
    }

    /**
     * Construtor com estado, integrado no {@link ControloFiltro}.
     *
     * @param repositorio contrato de estado de COMP06 ({@code null} equivale ao modo sem estado).
     * @param clock       relógio usado nas verificações de prazo.
     */
    public RotaSelecaoB1(String uriEntrada, String uriSaida, SeletorServicosB1 seletor,
                         ControloFiltro repositorio, Clock clock) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriSaida = Objects.requireNonNull(uriSaida, "uriSaida é obrigatório");
        this.seletor = Objects.requireNonNull(seletor, "seletor é obrigatório");
        this.repositorio = repositorio;
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
    }

    /**
     * Fábrica Kafka sem estado (mantida por compatibilidade).
     *
     * @param brokers endereço do broker Kafka (ex.: {@code "kafka:29092"} ou {@code "localhost:9092"}).
     * @param seletor instância do seletor B1.
     */
    public static RotaSelecaoB1 criarParaKafka(String brokers, SeletorServicosB1 seletor) {
        if (brokers == null || brokers.isBlank()) {
            throw new IllegalArgumentException("Endereço Kafka obrigatório.");
        }
        String entrada = "kafka:" + ConfiguracaoPipeline.topicoEntrada(TOPICO_ENTRADA)
                + "?brokers=" + brokers
                + "&groupId=" + GRUPO_CONSUMIDOR
                + "&autoOffsetReset=earliest"
                + "&maxPartitionFetchBytes=" + ConfiguracaoPipeline.kafkaMaxRequestBytes();
        String saida = "kafka:" + ConfiguracaoPipeline.topicoSaida(TOPICO_SAIDA)
                + "?brokers=" + brokers
                + "&maxRequestSize=" + ConfiguracaoPipeline.kafkaMaxRequestBytes()
                + "&compressionCodec=gzip";
        return new RotaSelecaoB1(entrada, saida, seletor);
    }

    /**
     * Fábrica Kafka com estado: commit manual do offset só depois de publicar a MSG02 e registar
     * a conclusão de COMP02 (mesma configuração de {@code RotaPesquisaB2}).
     *
     * @param brokers     endereço do broker Kafka.
     * @param seletor     instância do seletor B1.
     * @param repositorio contrato de estado de COMP06.
     */
    public static RotaSelecaoB1 criarParaKafka(String brokers, SeletorServicosB1 seletor,
                                               ControloFiltro repositorio) {
        if (brokers == null || brokers.isBlank()) {
            throw new IllegalArgumentException("Endereço Kafka obrigatório.");
        }
        Objects.requireNonNull(repositorio, "repositorio é obrigatório na fábrica Kafka com estado");

        String topicoIn = ConfiguracaoPipeline.topicoEntrada(TOPICO_ENTRADA);
        String topicoOut = ConfiguracaoPipeline.topicoSaida(TOPICO_SAIDA);
        String grupo = ConfiguracaoPipeline.groupId(GRUPO_CONSUMIDOR);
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
        return new RotaSelecaoB1(entrada, saida, seletor, repositorio, Clock.systemUTC());
    }

    @Override
    public void configure() {
        if (repositorio == null) {
            from(uriEntrada)
                    .routeId(ROUTE_ID)
                    .process(exchange -> {
                        String msg01Json = exchange.getMessage().getBody(String.class);
                        String msg02Json = seletor.selecionarJson(msg01Json);

                        // Extrai analysisId para o fixar como chave de partição Kafka (Desafio 4, secção 4.3)
                        JsonNode msg02 = mapper.readTree(msg02Json);
                        String analysisId = msg02.path("analysisId").asText();

                        exchange.getMessage().setHeader(KafkaConstants.KEY, analysisId);
                        exchange.getMessage().setBody(msg02Json);
                    })
                    .to(uriSaida);
            return;
        }

        from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(this::prepararMensagem)
                .to(uriSaida)
                .process(this::concluirEtapa);
    }

    /** Valida a MSG01 no contrato de estado e, se for para processar, produz a MSG02. */
    private void prepararMensagem(Exchange exchange) throws Exception {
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

        String json = exchange.getMessage().getBody(String.class);
        if (json == null || json.isBlank()) {
            LOG.warn("[COMP02] replica={} particao={} offset={} evento=ENVELOPE_DANIFICADO motivo=MSG01_VAZIA",
                    ConfiguracaoPipeline.identificadorReplica(), particao, offset);
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(), "MSG01 vazia ou nula.", origem, clock.instant(), json);
            terminarSemPublicar(exchange);
            return;
        }

        EnvelopeMensagem entrada;
        try {
            entrada = MensagemJson.ler(json);
        } catch (JsonProcessingException e) {
            LOG.warn("[COMP02] replica={} particao={} offset={} evento=ENVELOPE_DANIFICADO motivo={}",
                    ConfiguracaoPipeline.identificadorReplica(), particao, offset, e.getOriginalMessage());
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(), "MSG01 ilegível: " + e.getOriginalMessage(), origem, clock.instant(), json);
            terminarSemPublicar(exchange);
            return;
        }

        if (entrada == null
                || entrada.analysisId() == null || entrada.analysisId().isBlank()
                || entrada.messageId() == null || entrada.messageId().isBlank()
                || entrada.deadlineAt() == null) {
            LOG.warn("[COMP02] replica={} particao={} offset={} evento=ENVELOPE_DANIFICADO motivo=CAMPOS_OBRIGATORIOS_AUSENTES",
                    ConfiguracaoPipeline.identificadorReplica(), particao, offset);
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(), "Envelope MSG01 inválido.", origem, clock.instant(), json);
            terminarSemPublicar(exchange);
            return;
        }

        ResultadoValidacaoEtapa validacao =
                repositorio.verificarEntradaEtapa(ETAPA, entrada, origem, clock.instant(), json);
        if (!validacao.deveProcessar()) {
            LOG.info("[COMP02] replica={} analysisId={} messageId={} particao={} evento={}",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(),
                    particao, validacao.decisao());
            if (validacao.decisao() == ResultadoValidacaoEtapa.DecisaoConsumoEtapa.FORA_DE_ORDEM_AGUARDAR) {
                // Não confirmar o consumo: a dependência anterior ainda não terminou.
                throw new IllegalStateException(validacao.detalhe());
            }
            terminarSemPublicar(exchange);
            return;
        }


        String msg02;
        try {
            msg02 = seletor.selecionarJson(json);
        } catch (IllegalArgumentException e) {
            LOG.warn("[COMP02] replica={} analysisId={} messageId={} evento=REJEITADA_CONTRATO motivo={}",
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
                    json);
            terminarSemPublicar(exchange);
            return;
        } catch (RuntimeException e) {
            LOG.error("[COMP02] replica={} analysisId={} messageId={} evento=FALHA_TECNICA motivo={}",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(), e.getMessage());
            repositorio.registarFalhaDefinitiva(
                    ETAPA.componentId(),
                    entrada.analysisId(),
                    entrada.messageId(),
                    OcorrenciaRejeicao.CODIGO_FALHA_TECNICA,
                    "Erro inesperado em B1: " + e.getMessage(),
                    entrada.deadlineAt(),
                    origem,
                    true,
                    clock.instant(),
                    json);
            terminarSemPublicar(exchange);
            return;
        }

        // Revalidar o prazo antes da publicação.
        validacao = repositorio.verificarEntradaEtapa(ETAPA, entrada, origem, clock.instant(), json);
        if (!validacao.deveProcessar()) {
            LOG.info("[COMP02] replica={} analysisId={} messageId={} particao={} evento={} fase=PRE_PUBLICACAO",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(),
                    particao, validacao.decisao());
            if (validacao.decisao() == ResultadoValidacaoEtapa.DecisaoConsumoEtapa.FORA_DE_ORDEM_AGUARDAR) {
                throw new IllegalStateException(validacao.detalhe());
            }
            terminarSemPublicar(exchange);
            return;
        }

        exchange.setProperty(PROP_ENTRADA, entrada);
        exchange.getMessage().setHeader(KafkaConstants.KEY, entrada.analysisId());
        exchange.getMessage().setBody(msg02);
    }

    /** Regista a conclusão de COMP02 depois de publicada a MSG02 e confirma o offset. */
    private void concluirEtapa(Exchange exchange) {
        EnvelopeMensagem entrada = exchange.getProperty(PROP_ENTRADA, EnvelopeMensagem.class);

        boolean registada = repositorio.registarConclusaoEtapa(
                ETAPA, entrada.analysisId(), entrada.messageId(), clock.instant());

        if (!registada && !repositorio.jaConsumiu(ETAPA.componentId(), entrada.messageId())) {
            throw new IllegalStateException("Não foi possível registar a conclusão do B1.");
        }
        Long inicioNs = exchange.getProperty(PROP_INICIO_NS, Long.class);
        long duracaoMs = inicioNs == null ? -1 : (System.nanoTime() - inicioNs) / 1_000_000L;
        LOG.info("[COMP02] replica={} analysisId={} messageId={} particao={} duracaoMs={} evento=MSG02_PUBLICADA",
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
