package pt.interlink.avaliacao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;

import java.util.Objects;

/**
 * Rota Apache Camel independente do componente COMP04 / Filtro B3 (Avaliação de transbordos).
 *
 * <p>Consome mensagens {@code MSG03} do tópico {@code analise.alternativas-candidatas},
 * delega o cálculo temporal e geográfico em {@link AvaliadorTransbordosB3}, define
 * {@code analysisId} como chave de partição Kafka ({@link KafkaConstants#KEY}) e publica
 * a {@code MSG04} em {@code analise.transbordos-avaliados}.</p>
 *
 * <p>Os URIs de entrada e saída são parametrizáveis no construtor para permitir:</p>
 * <ul>
 *   <li>Execução real em produção/Docker sobre Kafka ({@link #criarParaKafka(String, AvaliadorTransbordosB3)});</li>
 *   <li>Testes unitários em memória com {@code direct:} e {@code mock:} sem precisar de broker externo.</li>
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

    /** URI Camel de origem (Kafka em produção ou {@code direct:} em testes). */
    private final String uriEntrada;

    /** URI Camel de destino (Kafka em produção ou {@code mock:} em testes). */
    private final String uriSaida;

    /** Lógica pura de negócio do filtro B3. */
    private final AvaliadorTransbordosB3 avaliador;

    /** Parser JSON usado para extrair {@code analysisId} como chave Kafka. */
    private final ObjectMapper mapper;

    /**
     * Construtor genérico com endpoints Camel configuráveis.
     *
     * @param uriEntrada endpoint Camel de consumo (MSG03).
     * @param uriSaida   endpoint Camel de publicação (MSG04).
     * @param avaliador  instância do avaliador de transbordos B3.
     */
    public RotaAvaliacaoB3(String uriEntrada, String uriSaida, AvaliadorTransbordosB3 avaliador) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriSaida = Objects.requireNonNull(uriSaida, "uriSaida é obrigatório");
        this.avaliador = Objects.requireNonNull(avaliador, "avaliador é obrigatório");
        this.mapper = new ObjectMapper();
    }

    /**
     * Fábrica pronta para ligar ao broker Kafka do ambiente Docker Compose.
     *
     * @param brokers   endereço do broker Kafka (ex.: {@code "kafka:29092"} ou {@code "localhost:9092"}).
     * @param avaliador instância do avaliador B3.
     * @return rota configurada entre {@value #TOPICO_ENTRADA} e {@value #TOPICO_SAIDA}.
     */
    public static RotaAvaliacaoB3 criarParaKafka(String brokers, AvaliadorTransbordosB3 avaliador) {
        String entrada = "kafka:" + TOPICO_ENTRADA
                + "?brokers=" + brokers
                + "&groupId=" + GRUPO_CONSUMIDOR
                + "&autoOffsetReset=earliest";
        String saida = "kafka:" + TOPICO_SAIDA + "?brokers=" + brokers;
        return new RotaAvaliacaoB3(entrada, saida, avaliador);
    }

    /**
     * Configura o fluxo Camel {@code MSG03 -> B3 -> MSG04}, garantindo que o cabeçalho
     * {@link KafkaConstants#KEY} corresponde sempre ao {@code analysisId}.
     */
    @Override
    public void configure() {
        from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(exchange -> {
                    String msg03Json = exchange.getMessage().getBody(String.class);
                    String msg04Json = avaliador.avaliarJson(msg03Json);

                    // Extrai analysisId para o fixar como chave de partição Kafka (Desafio 4, secção 4.3)
                    JsonNode msg04 = mapper.readTree(msg04Json);
                    String analysisId = msg04.path("analysisId").asText();

                    exchange.getMessage().setHeader(KafkaConstants.KEY, analysisId);
                    exchange.getMessage().setBody(msg04Json);
                })
                .to(uriSaida);
    }
}
