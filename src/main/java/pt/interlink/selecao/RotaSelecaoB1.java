package pt.interlink.selecao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;

import java.util.Objects;

/**
 * Rota Apache Camel do componente COMP02 / Filtro B1 (Seleção de serviços ativos).
 *
 * <p>Consome mensagens {@code MSG01} do tópico {@code analise.pedido}, delega a seleção em
 * {@link SeletorServicosB1}, define {@code analysisId} como chave de partição Kafka
 * ({@link KafkaConstants#KEY}) e publica a {@code MSG02} em {@code analise.servicos-ativos}.</p>
 *
 * <p>Segue o mesmo padrão de {@code RotaAvaliacaoB3}: os URIs de entrada e saída são
 * parametrizáveis no construtor para permitir:</p>
 * <ul>
 *   <li>Execução real sobre Kafka ({@link #criarParaKafka(String, SeletorServicosB1)});</li>
 *   <li>Testes unitários em memória com {@code direct:} e {@code mock:} sem precisar de broker externo.</li>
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

    /** URI Camel de origem (Kafka em execução real ou {@code direct:} em testes). */
    private final String uriEntrada;

    /** URI Camel de destino (Kafka em execução real ou {@code mock:} em testes). */
    private final String uriSaida;

    /** Lógica de negócio do filtro B1. */
    private final SeletorServicosB1 seletor;

    /** Parser JSON usado para extrair {@code analysisId} como chave Kafka. */
    private final ObjectMapper mapper;

    /**
     * Construtor genérico com endpoints Camel configuráveis.
     *
     * @param uriEntrada endpoint Camel de consumo (MSG01).
     * @param uriSaida   endpoint Camel de publicação (MSG02).
     * @param seletor    instância do seletor de serviços ativos B1.
     */
    public RotaSelecaoB1(String uriEntrada, String uriSaida, SeletorServicosB1 seletor) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriSaida = Objects.requireNonNull(uriSaida, "uriSaida é obrigatório");
        this.seletor = Objects.requireNonNull(seletor, "seletor é obrigatório");
        this.mapper = new ObjectMapper();
    }

    /**
     * Fábrica pronta para ligar ao broker Kafka do ambiente Docker Compose.
     *
     * @param brokers endereço do broker Kafka (ex.: {@code "kafka:29092"} ou {@code "localhost:9092"}).
     * @param seletor instância do seletor B1.
     * @return rota configurada entre {@value #TOPICO_ENTRADA} e {@value #TOPICO_SAIDA}.
     */
    public static RotaSelecaoB1 criarParaKafka(String brokers, SeletorServicosB1 seletor) {
        String entrada = "kafka:" + TOPICO_ENTRADA
                + "?brokers=" + brokers
                + "&groupId=" + GRUPO_CONSUMIDOR
                + "&autoOffsetReset=earliest";
        String saida = "kafka:" + TOPICO_SAIDA + "?brokers=" + brokers;
        return new RotaSelecaoB1(entrada, saida, seletor);
    }

    /**
     * Configura o fluxo Camel {@code MSG01 -> B1 -> MSG02}, garantindo que o cabeçalho
     * {@link KafkaConstants#KEY} corresponde sempre ao {@code analysisId}.
     */
    @Override
    public void configure() {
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
    }
}