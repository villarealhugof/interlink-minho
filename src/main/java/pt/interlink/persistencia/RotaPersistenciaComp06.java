package pt.interlink.persistencia;

import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import pt.interlink.rejeitados.OrigemMensagem;

import java.util.Objects;

/**
 * Rota Apache Camel independente do componente COMP06 (Persistência dos resultados).
 *
 * <p>Consome mensagens {@code MSG05} do tópico {@code analise.resultados-classificados},
 * extrai os metadados de entrega ({@code topic}, {@code partition}, {@code offset}) e
 * delega o processamento transacional em {@link ProcessadorPersistenciaComp06}. O consumo
 * em Kafka só é confirmado depois do commit da transação em PostgreSQL.</p>
 */
public class RotaPersistenciaComp06 extends RouteBuilder {

    public static final String ROUTE_ID = "rota-comp06-persistencia";
    public static final String TOPICO_ENTRADA = ProcessadorPersistenciaComp06.TOPICO_ENTRADA;
    public static final String GRUPO_CONSUMIDOR = "interlink-comp06-persistencia";

    private final String uriEntrada;
    private final String uriConfirmacao;
    private final ProcessadorPersistenciaComp06 processador;

    /**
     * Construtor com endpoint de entrada e endpoint opcional de confirmação (útil em testes).
     *
     * @param uriEntrada     endpoint Camel de consumo ({@code kafka:...} ou {@code direct:...}).
     * @param uriConfirmacao endpoint opcional que recebe {@link ResultadoPersistenciaComp06} (pode ser {@code null}).
     * @param processador    lógica transacional de COMP06.
     */
    public RotaPersistenciaComp06(
            String uriEntrada,
            String uriConfirmacao,
            ProcessadorPersistenciaComp06 processador
    ) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriConfirmacao = uriConfirmacao;
        this.processador = Objects.requireNonNull(processador, "processador é obrigatório");
    }

    /** Fábrica pronta para ligar ao broker Kafka do ambiente Docker Compose. */
    public static RotaPersistenciaComp06 criarParaKafka(
            String brokers,
            ProcessadorPersistenciaComp06 processador
    ) {
        return criarParaKafka(brokers, GRUPO_CONSUMIDOR, null, processador);
    }

    /** Fábrica Kafka parametrizável (permite indicar {@code groupId} e endpoint de confirmação). */
    public static RotaPersistenciaComp06 criarParaKafka(
            String brokers,
            String groupId,
            String uriConfirmacao,
            ProcessadorPersistenciaComp06 processador
    ) {
        if (brokers == null || brokers.isBlank()) {
            throw new IllegalArgumentException("O endereço do broker Kafka é obrigatório.");
        }
        String grupo = (groupId == null || groupId.isBlank()) ? GRUPO_CONSUMIDOR : groupId;
        String entrada = "kafka:" + TOPICO_ENTRADA
                + "?brokers=" + brokers
                + "&groupId=" + grupo
                + "&autoOffsetReset=earliest"
                + "&breakOnFirstError=true";
        return new RotaPersistenciaComp06(entrada, uriConfirmacao, processador);
    }

    @Override
    public void configure() {
        var definicao = from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(exchange -> {
                    String msg05Json = exchange.getMessage().getBody(String.class);

                    String topico = exchange.getMessage().getHeader(KafkaConstants.TOPIC, String.class);
                    if (topico == null || topico.isBlank()) {
                        topico = TOPICO_ENTRADA;
                    }
                    Integer particao = exchange.getMessage().getHeader(KafkaConstants.PARTITION, Integer.class);
                    Long offset = exchange.getMessage().getHeader(KafkaConstants.OFFSET, Long.class);

                    OrigemMensagem origem = new OrigemMensagem(topico, particao, offset);
                    ResultadoPersistenciaComp06 resultado = processador.processarJson(msg05Json, origem);

                    exchange.getMessage().setBody(resultado);
                });

        if (uriConfirmacao != null && !uriConfirmacao.isBlank()) {
            definicao.to(uriConfirmacao);
        }
    }
}
