package pt.interlink.selecao;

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
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;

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
 *   <li><b>Com estado</b> ({@link ContratoEstadoPipeline}, mesmo fluxo de {@code RotaPesquisaB2}):
 *       valida a entrada com {@code verificarEntradaEtapa(COMP02_B1, ...)}, não republica
 *       duplicados, regista a conclusão com {@code registarConclusaoEtapa(COMP02_B1, ...)} depois
 *       de publicar a MSG02 e só então confirma o offset Kafka (commit manual).</li>
 * </ul>
 */
public class RotaSelecaoB1 extends RouteBuilder {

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

    /** URI Camel de origem (Kafka em execução real ou {@code direct:} em testes). */
    private final String uriEntrada;

    /** URI Camel de destino (Kafka em execução real ou {@code mock:} em testes). */
    private final String uriSaida;

    /** Lógica de negócio do filtro B1. */
    private final SeletorServicosB1 seletor;

    /** Contrato de estado de COMP06; {@code null} no modo sem estado. */
    private final ContratoEstadoPipeline repositorio;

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
     * Construtor com estado, integrado no {@link ContratoEstadoPipeline}.
     *
     * @param repositorio contrato de estado de COMP06 ({@code null} equivale ao modo sem estado).
     * @param clock       relógio usado nas verificações de prazo.
     */
    public RotaSelecaoB1(String uriEntrada, String uriSaida, SeletorServicosB1 seletor,
                         ContratoEstadoPipeline repositorio, Clock clock) {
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
        String entrada = "kafka:" + TOPICO_ENTRADA
                + "?brokers=" + brokers
                + "&groupId=" + GRUPO_CONSUMIDOR
                + "&autoOffsetReset=earliest"
                + "&maxPartitionFetchBytes=10485760";
        String saida = "kafka:" + TOPICO_SAIDA
                + "?brokers=" + brokers
                + "&maxRequestSize=10485760"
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
                                               ContratoEstadoPipeline repositorio) {
        if (brokers == null || brokers.isBlank()) {
            throw new IllegalArgumentException("Endereço Kafka obrigatório.");
        }
        Objects.requireNonNull(repositorio, "repositorio é obrigatório na fábrica Kafka com estado");

        String entrada = "kafka:" + TOPICO_ENTRADA
                + "?brokers=" + brokers
                + "&groupId=" + GRUPO_CONSUMIDOR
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

        String json = exchange.getMessage().getBody(String.class);
        if (json == null || json.isBlank()) {
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(), "MSG01 vazia ou nula.", origem, clock.instant());
            terminarSemPublicar(exchange);
            return;
        }

        EnvelopeMensagem entrada;
        try {
            entrada = MensagemJson.ler(json);
        } catch (JsonProcessingException e) {
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(), "MSG01 ilegível: " + e.getOriginalMessage(), origem, clock.instant());
            terminarSemPublicar(exchange);
            return;
        }

        if (entrada == null
                || entrada.analysisId() == null || entrada.analysisId().isBlank()
                || entrada.messageId() == null || entrada.messageId().isBlank()
                || entrada.deadlineAt() == null) {
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(), "Envelope MSG01 inválido.", origem, clock.instant());
            terminarSemPublicar(exchange);
            return;
        }

        ResultadoValidacaoEtapa validacao =
                repositorio.verificarEntradaEtapa(ETAPA, entrada, origem, clock.instant());
        if (!validacao.deveProcessar()) {
            if (validacao.decisao() == ResultadoValidacaoEtapa.DecisaoConsumoEtapa.FORA_DE_ORDEM_AGUARDAR) {
                // Não confirmar o consumo: a dependência anterior ainda não terminou.
                throw new IllegalStateException(validacao.detalhe());
            }
            terminarSemPublicar(exchange);
            return;
        }

        if (repositorio.obterAnalise(entrada.analysisId()).isEmpty()) {
            // COMP01 ainda não registou a análise: não confirmar o consumo.
            throw new IllegalStateException("A análise ainda não foi registada.");
        }

        String msg02;
        try {
            msg02 = seletor.selecionarJson(json);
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
                    clock.instant());
            terminarSemPublicar(exchange);
            return;
        }

        // Revalidar o prazo antes da publicação.
        validacao = repositorio.verificarEntradaEtapa(ETAPA, entrada, origem, clock.instant());
        if (!validacao.deveProcessar()) {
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