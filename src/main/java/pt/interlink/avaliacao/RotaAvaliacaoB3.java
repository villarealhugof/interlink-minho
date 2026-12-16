package pt.interlink.avaliacao;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.ContratoEstadoPipeline;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.ResultadoValidacaoEtapa;
import pt.interlink.persistencia.ResultadoValidacaoEtapa.DecisaoConsumoEtapa;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;

import java.time.Clock;
import java.util.Objects;

/**
 * Rota Apache Camel independente do componente COMP04 / Filtro B3 (Avaliação de transbordos).
 *
 * <p>Consome mensagens {@code MSG03} do tópico {@code analise.alternativas-candidatas},
 * delega o cálculo temporal e geográfico em {@link AvaliadorTransbordosB3}, define
 * {@code analysisId} como chave de partição Kafka ({@link KafkaConstants#KEY}) e publica
 * a {@code MSG04} em {@code analise.transbordos-avaliados}.</p>
 *
 * <p>Suporta dois modos de operação:</p>
 * <ul>
 *   <li><b>Integrado com {@link ContratoEstadoPipeline}</b> (produção e testes transacionais):
 *       valida idempotência por {@code (COMP04, messageId)}, ordem de etapas, expiração
 *       ({@code deadlineAt} &rarr; {@code PRAZO_EXPIRADO} em outbox), envelopes danificados e
 *       regista a conclusão da etapa ({@code Em processamento}, {@code ultima_sequencia = 4})
 *       apenas após publicação confirmada da {@code MSG04};</li>
 *   <li><b>Autónomo</b> ({@code repositorio == null}): mantém compatibilidade retroativa com
 *       testes isolados da transformação Camel sem estado externo.</li>
 * </ul>
 */
public class RotaAvaliacaoB3 extends RouteBuilder {

    /** Identificador único da rota no CamelContext (útil para diagnóstico e logs). */
    public static final String ROUTE_ID = "rota-comp04-b3-avaliacao";

    /** Tópico Kafka de entrada definido no catálogo de mensagens (Desafio 3). */
    public static final String TOPICO_ENTRADA = "analise.alternativas-candidatas";

    /** Tópico Kafka de saída definido no catálogo de mensagens (Desafio 3). */
    public static final String TOPICO_SAIDA = "analise.transbordos-avaliados";

    /** Grupo de consumidores Kafka dedicado a COMP04/B3. */
    public static final String GRUPO_CONSUMIDOR = "interlink-comp04-b3";

    private static final EtapaPipeline ETAPA = EtapaPipeline.COMP04_B3;
    private static final String PROP_ENTRADA = "b3.envelopeEntrada";
    private static final String PROP_COMMIT = "b3.commitKafka";

    /** URI Camel de origem (Kafka em produção ou {@code direct:} em testes). */
    private final String uriEntrada;

    /** URI Camel de destino (Kafka em produção ou {@code mock:} em testes). */
    private final String uriSaida;

    /** Lógica pura de negócio do filtro B3. */
    private final AvaliadorTransbordosB3 avaliador;

    /** Contrato opcional de persistência de estado, idempotência, prazo e outbox. */
    private final ContratoEstadoPipeline repositorio;

    /** Relógio UTC usado na validação de {@code deadlineAt} e registo de eventos. */
    private final Clock clock;

    /** Parser JSON usado para extrair {@code analysisId} no modo autónomo. */
    private final ObjectMapper mapper;

    /**
     * Construtor autónomo (sem repositório de estado), preservado para testes isolados.
     *
     * @param uriEntrada endpoint Camel de consumo (MSG03).
     * @param uriSaida   endpoint Camel de publicação (MSG04).
     * @param avaliador  instância do avaliador de transbordos B3.
     */
    public RotaAvaliacaoB3(String uriEntrada, String uriSaida, AvaliadorTransbordosB3 avaliador) {
        this(uriEntrada, uriSaida, avaliador, null, Clock.systemUTC());
    }

    /**
     * Construtor integrado com {@link ContratoEstadoPipeline} e relógio UTC do sistema.
     */
    public RotaAvaliacaoB3(
            String uriEntrada,
            String uriSaida,
            AvaliadorTransbordosB3 avaliador,
            ContratoEstadoPipeline repositorio
    ) {
        this(uriEntrada, uriSaida, avaliador, repositorio, Clock.systemUTC());
    }

    /**
     * Construtor completo com endpoints, contrato de estado e relógio injetável para testes.
     */
    public RotaAvaliacaoB3(
            String uriEntrada,
            String uriSaida,
            AvaliadorTransbordosB3 avaliador,
            ContratoEstadoPipeline repositorio,
            Clock clock
    ) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriSaida = Objects.requireNonNull(uriSaida, "uriSaida é obrigatório");
        this.avaliador = Objects.requireNonNull(avaliador, "avaliador é obrigatório");
        this.repositorio = repositorio;
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
        this.mapper = new ObjectMapper();
    }

    /**
     * Fábrica Kafka autónoma (sem repositório de estado), mantida por compatibilidade.
     */
    public static RotaAvaliacaoB3 criarParaKafka(String brokers, AvaliadorTransbordosB3 avaliador) {
        validarBrokers(brokers);
        String entrada = "kafka:" + TOPICO_ENTRADA
                + "?brokers=" + brokers
                + "&groupId=" + GRUPO_CONSUMIDOR
                + "&autoOffsetReset=earliest"
                + "&maxPartitionFetchBytes=10485760";
        String saida = "kafka:" + TOPICO_SAIDA
                + "?brokers=" + brokers
                + "&maxRequestSize=10485760"
                + "&compressionCodec=gzip";
        return new RotaAvaliacaoB3(entrada, saida, avaliador);
    }

    /**
     * Fábrica pronta para produção sobre Kafka com controlo transacional de estado,
     * idempotência, verificação de {@code deadlineAt} e confirmação manual de offset.
     */
    public static RotaAvaliacaoB3 criarParaKafka(
            String brokers,
            AvaliadorTransbordosB3 avaliador,
            ContratoEstadoPipeline repositorio
    ) {
        return criarParaKafka(brokers, GRUPO_CONSUMIDOR, avaliador, repositorio, Clock.systemUTC());
    }

    /**
     * Fábrica Kafka parametrizável (permite indicar {@code groupId} e {@link Clock} em testes de integração).
     */
    public static RotaAvaliacaoB3 criarParaKafka(
            String brokers,
            String groupId,
            AvaliadorTransbordosB3 avaliador,
            ContratoEstadoPipeline repositorio,
            Clock clock
    ) {
        validarBrokers(brokers);
        Objects.requireNonNull(repositorio, "repositorio é obrigatório na fábrica Kafka com estado");
        String grupo = (groupId == null || groupId.isBlank()) ? GRUPO_CONSUMIDOR : groupId;

        String entrada = "kafka:" + TOPICO_ENTRADA
                + "?brokers=" + brokers
                + "&groupId=" + grupo
                + "&autoOffsetReset=earliest"
                + "&autoCommitEnable=false"
                + "&allowManualCommit=true"
                + "&breakOnFirstError=true"
                + "&maxPartitionFetchBytes=10485760";
        String saida = "kafka:" + TOPICO_SAIDA
                + "?brokers=" + brokers
                + "&synchronous=true"
                + "&maxRequestSize=10485760"
                + "&compressionCodec=gzip";

        return new RotaAvaliacaoB3(entrada, saida, avaliador, repositorio, clock);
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
                        String msg03Json = exchange.getMessage().getBody(String.class);
                        String msg04Json = avaliador.avaliarJson(msg03Json);

                        JsonNode msg04 = mapper.readTree(msg04Json);
                        String analysisId = msg04.path("analysisId").asText();

                        exchange.getMessage().setHeader(KafkaConstants.KEY, analysisId);
                        exchange.getMessage().setBody(msg04Json);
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
        OrigemMensagem origem = new OrigemMensagem(topico, particao, offset);

        String msg03Json = exchange.getMessage().getBody(String.class);
        if (msg03Json == null || msg03Json.isBlank()) {
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "MSG03 vazia ou nula recebida em COMP04/B3.",
                    origem,
                    clock.instant()
            );
            terminarSemPublicar(exchange);
            return;
        }

        EnvelopeMensagem entrada;
        try {
            entrada = MensagemJson.ler(msg03Json);
        } catch (JsonProcessingException e) {
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "Envelope MSG03 ilegível em COMP04/B3: " + e.getOriginalMessage(),
                    origem,
                    clock.instant()
            );
            terminarSemPublicar(exchange);
            return;
        }

        if (entrada == null
                || entrada.analysisId() == null || entrada.analysisId().isBlank()
                || entrada.messageId() == null || entrada.messageId().isBlank()
                || entrada.deadlineAt() == null) {
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "Envelope MSG03 inválido em COMP04/B3: analysisId, messageId e deadlineAt são obrigatórios.",
                    origem,
                    clock.instant()
            );
            terminarSemPublicar(exchange);
            return;
        }

        ResultadoValidacaoEtapa validacao = repositorio.verificarEntradaEtapa(
                ETAPA, entrada, origem, clock.instant()
        );
        if (!validacao.deveProcessar()) {
            if (validacao.decisao() == DecisaoConsumoEtapa.FORA_DE_ORDEM_AGUARDAR) {
                throw new IllegalStateException(validacao.detalhe());
            }
            terminarSemPublicar(exchange);
            return;
        }

        if (repositorio.obterAnalise(entrada.analysisId()).isEmpty()) {
            throw new IllegalStateException("A análise ainda não foi registada: " + entrada.analysisId());
        }

        String msg04Json;
        try {
            msg04Json = avaliador.avaliarJson(msg03Json);
        } catch (IllegalArgumentException e) {
            repositorio.registarFalhaDefinitiva(
                    ETAPA.componentId(),
                    entrada.analysisId(),
                    entrada.messageId(),
                    OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO,
                    e.getMessage(),
                    entrada.deadlineAt(),
                    origem,
                    true,
                    clock.instant()
            );
            terminarSemPublicar(exchange);
            return;
        }

        // Revalida o prazo global antes de publicar a MSG04
        validacao = repositorio.verificarEntradaEtapa(ETAPA, entrada, origem, clock.instant());
        if (!validacao.deveProcessar()) {
            if (validacao.decisao() == DecisaoConsumoEtapa.FORA_DE_ORDEM_AGUARDAR) {
                throw new IllegalStateException(validacao.detalhe());
            }
            terminarSemPublicar(exchange);
            return;
        }

        exchange.setProperty(PROP_ENTRADA, entrada);
        exchange.getMessage().setHeader(KafkaConstants.KEY, entrada.analysisId());
        exchange.getMessage().setBody(msg04Json);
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
            throw new IllegalStateException("Não foi possível registar a conclusão de COMP04/B3.");
        }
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
