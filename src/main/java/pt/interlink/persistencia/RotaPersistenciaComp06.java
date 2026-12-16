package pt.interlink.persistencia;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pt.interlink.persistencia.ResultadoPersistenciaComp06.DecisaoPersistencia;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.suporte.ConfiguracaoPipeline;

import java.util.Objects;

/**
 * Rota Apache Camel independente do componente COMP06 (Persistência dos resultados).
 *
 * <p>Consome mensagens {@code MSG05} do tópico {@code analise.resultados-classificados},
 * extrai os metadados de entrega ({@code topic}, {@code partition}, {@code offset}) e
 * delega o processamento transacional em {@link ProcessadorPersistenciaComp06}.</p>
 *
 * <p>Utiliza confirmação manual de offset Kafka ({@link KafkaManualCommit}):
 * quando recebe {@link DecisaoPersistencia#FORA_DE_ORDEM_AGUARDAR} (ex.: {@code MSG05}
 * recebida antes da conclusão de B4 dentro de {@code deadlineAt}, cenário T06), lança
 * exceção sem confirmar o offset para permitir reentrega controlada; nos restantes casos,
 * só confirma o consumo depois do commit da transação em PostgreSQL.</p>
 */
public class RotaPersistenciaComp06 extends RouteBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(RotaPersistenciaComp06.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    public static final String ROUTE_ID = "rota-comp06-persistencia";
    public static final String TOPICO_ENTRADA = ProcessadorPersistenciaComp06.TOPICO_ENTRADA;
    public static final String GRUPO_CONSUMIDOR = "interlink-comp06-persistencia";

    private static final String PROP_COMMIT = "comp06.commitKafka";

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
        return criarParaKafka(brokers, ConfiguracaoPipeline.groupId(GRUPO_CONSUMIDOR), null, processador);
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
        String topico = ConfiguracaoPipeline.topicoEntrada(TOPICO_ENTRADA);
        String grupo = (groupId == null || groupId.isBlank()) ? ConfiguracaoPipeline.groupId(GRUPO_CONSUMIDOR) : groupId;
        String entrada = "kafka:" + topico
                + "?brokers=" + brokers
                + "&groupId=" + grupo
                + "&autoOffsetReset=earliest"
                + "&autoCommitEnable=false"
                + "&allowManualCommit=true"
                + "&breakOnFirstError=true"
                + "&maxPartitionFetchBytes=" + ConfiguracaoPipeline.kafkaMaxRequestBytes();
        return new RotaPersistenciaComp06(entrada, uriConfirmacao, processador);
    }

    private static final class ProgressoPendente extends IllegalStateException {
        ProgressoPendente(String detalhe) { super(detalhe); }
    }

    @Override
    public void configure() {
        // MSG05 pode chegar antes do evento de conclusão de B4 no outro tópico.
        // Tentar localmente por um intervalo curto antes da reentrega Kafka.
        onException(ProgressoPendente.class)
                .maximumRedeliveries(ConfiguracaoPipeline.inteiroPositivo("ESTADO_TENTATIVAS", 5))
                .redeliveryDelay(ConfiguracaoPipeline.ambienteLong("ESTADO_ESPERA_MS", 100))
                .handled(false);

        var definicao = from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(exchange -> {
                    KafkaManualCommit commit = exchange.getMessage()
                            .getHeader(KafkaConstants.MANUAL_COMMIT, KafkaManualCommit.class);
                    if (commit != null) {
                        exchange.setProperty(PROP_COMMIT, commit);
                    }

                    String msg05Json = exchange.getMessage().getBody(String.class);

                    String topico = exchange.getMessage().getHeader(KafkaConstants.TOPIC, String.class);
                    if (topico == null || topico.isBlank()) {
                        topico = TOPICO_ENTRADA;
                    }
                    Integer particao = exchange.getMessage().getHeader(KafkaConstants.PARTITION, Integer.class);
                    Long offset = exchange.getMessage().getHeader(KafkaConstants.OFFSET, Long.class);

                    long inicioNs = System.nanoTime();
                    OrigemMensagem origem = new OrigemMensagem(topico, particao, offset);
                    ResultadoPersistenciaComp06 resultado = processador.processarJson(msg05Json, origem);
                    long duracaoMs = (System.nanoTime() - inicioNs) / 1_000_000L;

                    LOG.info("[COMP06] replica={} analysisId={} messageId={} decisao={} particao={} offset={} duracaoMs={}",
                            ConfiguracaoPipeline.identificadorReplica(),
                            resultado.analysisId(),
                            extrairMessageId(msg05Json),
                            resultado.decisao(), particao, offset, duracaoMs);

                    if (resultado.decisao() == DecisaoPersistencia.FORA_DE_ORDEM_AGUARDAR) {
                        // Não confirmar o consumo: aguardar conclusão de B4 até deadlineAt (T06)
                        throw new ProgressoPendente(resultado.detalhe());
                    }

                    exchange.getMessage().setBody(resultado);
                });

        if (uriConfirmacao != null && !uriConfirmacao.isBlank()) {
            definicao = definicao.to(uriConfirmacao);
        }

        definicao.process(this::confirmarConsumo);
    }

    private void confirmarConsumo(Exchange exchange) {
        KafkaManualCommit commit = exchange.getProperty(PROP_COMMIT, KafkaManualCommit.class);
        if (commit != null) {
            commit.commit();
        }
    }

    private static String extrairMessageId(String msg05Json) {
        if (msg05Json == null || msg05Json.isBlank()) {
            return "desconhecido";
        }
        try {
            String id = MAPPER.readTree(msg05Json).path("messageId").asText("");
            return id.isBlank() ? "desconhecido" : id;
        } catch (Exception e) {
            return "desconhecido";
        }
    }
}
