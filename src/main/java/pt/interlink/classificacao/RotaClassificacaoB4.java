package pt.interlink.classificacao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;

import java.util.Objects;

/**
 * Rota Apache Camel independente do componente COMP05 / Filtro B4 (Classificação e explicação).
 *
 * <p>Consome mensagens {@code MSG04} do tópico {@code analise.transbordos-avaliados},
 * delega a classificação e justificação em {@link ClassificadorTransbordosB4}, define
 * {@code analysisId} como chave de partição Kafka ({@link KafkaConstants#KEY}) e publica
 * a {@code MSG05} em {@code analise.resultados-classificados} para consumo por COMP06.</p>
 *
 * <p>É deliberadamente separada de {@code RotaAvaliacaoB3} para respeitar a separação de
 * filtros definida na secção 1.2 e 2.1 do documento M3.</p>
 */
public class RotaClassificacaoB4 extends RouteBuilder {

    /** Identificador único da rota no CamelContext. */
    public static final String ROUTE_ID = "rota-comp05-b4-classificacao";

    /** Tópico Kafka de entrada definido no catálogo de mensagens (Desafio 3). */
    public static final String TOPICO_ENTRADA = "analise.transbordos-avaliados";

    /** Tópico Kafka de saída definido no catálogo de mensagens (Desafio 3). */
    public static final String TOPICO_SAIDA = "analise.resultados-classificados";

    /** Grupo de consumidores Kafka dedicado a COMP05/B4. */
    public static final String GRUPO_CONSUMIDOR = "interlink-comp05-b4";

    /** URI Camel de origem (Kafka em produção ou {@code direct:} em testes). */
    private final String uriEntrada;

    /** URI Camel de destino (Kafka em produção ou {@code mock:} em testes). */
    private final String uriSaida;

    /** Lógica pura de negócio do filtro B4. */
    private final ClassificadorTransbordosB4 classificador;

    /** Parser JSON usado para extrair {@code analysisId} como chave Kafka. */
    private final ObjectMapper mapper;

    /**
     * Construtor genérico com endpoints Camel configuráveis.
     *
     * @param uriEntrada    endpoint Camel de consumo (MSG04).
     * @param uriSaida      endpoint Camel de publicação (MSG05).
     * @param classificador instância do classificador de transbordos B4.
     */
    public RotaClassificacaoB4(String uriEntrada, String uriSaida, ClassificadorTransbordosB4 classificador) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriSaida = Objects.requireNonNull(uriSaida, "uriSaida é obrigatório");
        this.classificador = Objects.requireNonNull(classificador, "classificador é obrigatório");
        this.mapper = new ObjectMapper();
    }

    /**
     * Fábrica pronta para ligar ao broker Kafka do ambiente Docker Compose.
     *
     * @param brokers       endereço do broker Kafka (ex.: {@code "kafka:29092"} ou {@code "localhost:9092"}).
     * @param classificador instância do classificador B4.
     * @return rota configurada entre {@value #TOPICO_ENTRADA} e {@value #TOPICO_SAIDA}.
     */
    public static RotaClassificacaoB4 criarParaKafka(String brokers, ClassificadorTransbordosB4 classificador) {
        String entrada = "kafka:" + TOPICO_ENTRADA
                + "?brokers=" + brokers
                + "&groupId=" + GRUPO_CONSUMIDOR
                + "&autoOffsetReset=earliest";
        String saida = "kafka:" + TOPICO_SAIDA + "?brokers=" + brokers;
        return new RotaClassificacaoB4(entrada, saida, classificador);
    }

    /**
     * Configura o fluxo Camel {@code MSG04 -> B4 -> MSG05}, garantindo que o cabeçalho
     * {@link KafkaConstants#KEY} corresponde sempre ao {@code analysisId}.
     */
    @Override
    public void configure() {
        from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(exchange -> {
                    String msg04Json = exchange.getMessage().getBody(String.class);
                    String msg05Json = classificador.classificarJson(msg04Json);

                    // Extrai analysisId para o fixar como chave de partição Kafka
                    JsonNode msg05 = mapper.readTree(msg05Json);
                    String analysisId = msg05.path("analysisId").asText();

                    exchange.getMessage().setHeader(KafkaConstants.KEY, analysisId);
                    exchange.getMessage().setBody(msg05Json);
                })
                .to(uriSaida);
    }
}
