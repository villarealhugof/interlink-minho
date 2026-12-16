package pt.interlink.auditoria;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pt.interlink.suporte.ConfiguracaoPipeline;

import java.util.Objects;

/**
 * Filtro autónomo de auditoria/observabilidade concebido para demonstrar a Propriedade 5
 * (recombinação do pipeline — Secção 7 do guião M3): pode ser inserido entre quaisquer
 * dois tópicos Kafka através de {@code TOPICO_ENTRADA} e {@code TOPICO_SAIDA} sem alterar
 * nenhuma linha de código dos restantes filtros.
 */
public class RotaAuditoriaRecombinacao extends RouteBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(RotaAuditoriaRecombinacao.class);
    public static final String ROUTE_ID = "rota-auditoria-recombinacao";
    public static final String GRUPO_PADRAO = "interlink-auditoria-recombinacao";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String COMMIT = ROUTE_ID + ".commit";

    private final String uriEntrada;
    private final String uriSaida;

    public RotaAuditoriaRecombinacao(String uriEntrada, String uriSaida) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriSaida = Objects.requireNonNull(uriSaida, "uriSaida é obrigatório");
    }

    public static RotaAuditoriaRecombinacao criarParaKafka(String brokers, String topicoEntrada, String topicoSaida, String groupId) {
        if (brokers == null || brokers.isBlank()) {
            throw new IllegalArgumentException("O endereço do broker Kafka é obrigatório.");
        }
        if (topicoEntrada == null || topicoEntrada.isBlank() || topicoSaida == null
                || topicoSaida.isBlank() || topicoEntrada.strip().equals(topicoSaida.strip())) {
            throw new IllegalArgumentException("A auditoria requer dois tópicos distintos.");
        }
        String grupo = (groupId == null || groupId.isBlank()) ? GRUPO_PADRAO : groupId;
        int maxBytes = ConfiguracaoPipeline.kafkaMaxRequestBytes();
        String entrada = "kafka:" + topicoEntrada
                + "?brokers=" + brokers
                + "&groupId=" + grupo
                + "&autoOffsetReset=earliest"
                + "&autoCommitEnable=false&allowManualCommit=true&breakOnFirstError=true"
                + "&maxPartitionFetchBytes=" + maxBytes;
        String saida = "kafka:" + topicoSaida
                + "?brokers=" + brokers
                + "&synchronous=true"
                + "&maxRequestSize=" + maxBytes
                + "&compressionCodec=gzip";
        return new RotaAuditoriaRecombinacao(entrada, saida);
    }

    @Override
    public void configure() {
        from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(exchange -> {
                    exchange.setProperty(COMMIT, exchange.getMessage().getHeader(KafkaConstants.MANUAL_COMMIT));
                    exchange.getMessage().removeHeader(KafkaConstants.MANUAL_COMMIT);
                    String body = exchange.getMessage().getBody(String.class);
                    String analysisId = exchange.getMessage().getHeader(KafkaConstants.KEY, String.class);
                    String messageId = "desconhecido";
                    int seq = -1;
                    if (body != null && !body.isBlank()) {
                        try {
                            JsonNode n = MAPPER.readTree(body);
                            if (analysisId == null || analysisId.isBlank()) {
                                analysisId = n.path("analysisId").asText("");
                            }
                            messageId = n.path("messageId").asText("desconhecido");
                            seq = n.path("sequenceNumber").asInt(-1);
                        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                            LOG.warn("[AUDITORIA] JSON inválido, a encaminhar para validação no destino");
                        }
                    }
                    if (analysisId != null && !analysisId.isBlank()) {
                        exchange.getMessage().setHeader(KafkaConstants.KEY, analysisId);
                    }
                    exchange.getMessage().setHeader("X-Auditoria-Replica", ConfiguracaoPipeline.identificadorReplica());
                    exchange.setProperty("auditoria.analysisId", analysisId);
                    exchange.setProperty("auditoria.messageId", messageId);
                    exchange.setProperty("auditoria.seq", seq);
                })
                .to(uriSaida)
                .process(exchange -> {
                    KafkaManualCommit commit = exchange.getProperty(COMMIT, KafkaManualCommit.class);
                    if (commit != null) {
                        commit.commit();
                    }
                    LOG.info("[AUDITORIA] replica={} analysisId={} messageId={} seq={} evento=REENCAMINHADA",
                            ConfiguracaoPipeline.identificadorReplica(), exchange.getProperty("auditoria.analysisId"),
                            exchange.getProperty("auditoria.messageId"), exchange.getProperty("auditoria.seq"));
                });
    }
}
