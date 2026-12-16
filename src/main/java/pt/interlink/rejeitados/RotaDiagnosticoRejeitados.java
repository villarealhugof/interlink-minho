package pt.interlink.rejeitados;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pt.interlink.suporte.ConfiguracaoPipeline;

import java.util.Objects;

/**
 * Rota Apache Camel do consumidor de diagnóstico técnico do tópico {@code analise.rejeitados}.
 *
 * <p>Garante registo idempotente por {@code errorId}: reentregas da mesma rejeição mantêm
 * um único registo na tabela {@code diagnostico_rejeitados}.</p>
 */
public class RotaDiagnosticoRejeitados extends RouteBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(RotaDiagnosticoRejeitados.class);
    private static final String PROP_COMMIT = "diagnostico.commitKafka";
    public static final String ROUTE_ID = "rota-rejeitados-diagnostico";
    public static final String TOPICO_ENTRADA = PublicadorRejeitados.TOPICO_REJEITADOS;
    public static final String GRUPO_CONSUMIDOR = "interlink-diagnostico-rejeitados";

    private final String uriEntrada;
    private final String uriConfirmacao;
    private final ConsumidorDiagnosticoRejeitados consumidor;

    public RotaDiagnosticoRejeitados(
            String uriEntrada,
            String uriConfirmacao,
            ConsumidorDiagnosticoRejeitados consumidor
    ) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriConfirmacao = uriConfirmacao;
        this.consumidor = Objects.requireNonNull(consumidor, "consumidor é obrigatório");
    }

    public static RotaDiagnosticoRejeitados criarParaKafka(
            String brokers,
            ConsumidorDiagnosticoRejeitados consumidor
    ) {
        return criarParaKafka(brokers, ConfiguracaoPipeline.groupId(GRUPO_CONSUMIDOR), null, consumidor);
    }

    public static RotaDiagnosticoRejeitados criarParaKafka(
            String brokers,
            String groupId,
            String uriConfirmacao,
            ConsumidorDiagnosticoRejeitados consumidor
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
                + "&breakOnFirstError=true&autoCommitEnable=false&allowManualCommit=true"
                + "&maxPartitionFetchBytes=" + ConfiguracaoPipeline.limiteEventos();
        return new RotaDiagnosticoRejeitados(entrada, uriConfirmacao, consumidor);
    }

    @Override
    public void configure() {
        var definicao = from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(exchange -> {
                    var commit = exchange.getMessage().getHeader(KafkaConstants.MANUAL_COMMIT,
                            org.apache.camel.component.kafka.consumer.KafkaManualCommit.class);
                    if (commit != null) {
                        exchange.setProperty(PROP_COMMIT, commit);
                    }
                    String ocorrenciaJson = exchange.getMessage().getBody(String.class);
                    try {
                        OcorrenciaRejeicao oc = OcorrenciaJson.ler(ocorrenciaJson);
                        if (oc == null) throw new IllegalArgumentException("Ocorrência nula");
                        boolean novoRegisto = consumidor.registar(oc);
                        LOG.info("[DIAGNOSTICO] replica={} errorId={} analysisId={} code={} evento={}",
                                ConfiguracaoPipeline.identificadorReplica(), oc.errorId(), oc.analysisId(),
                                oc.code(), novoRegisto ? "DIAGNOSTICO_REGISTADO" : "DIAGNOSTICO_DUPLICADO");
                        exchange.getMessage().setHeader("diagnosticoNovoRegisto", novoRegisto);
                    } catch (JsonProcessingException | IllegalArgumentException e) {
                        LOG.error("[DIAGNOSTICO] replica={} evento=MENSAGEM_REJEITADA_ILEGIVEL motivo={}",
                                ConfiguracaoPipeline.identificadorReplica(), e.getMessage());
                        exchange.getMessage().setHeader("diagnosticoNovoRegisto", false);
                        if (commit != null) commit.commit();
                        exchange.setRouteStop(true);
                    }
                });

        if (uriConfirmacao != null && !uriConfirmacao.isBlank()) {
            definicao = definicao.to(uriConfirmacao);
        }

        definicao.process(exchange -> {
            var commit = exchange.getProperty(PROP_COMMIT,
                    org.apache.camel.component.kafka.consumer.KafkaManualCommit.class);
            if (commit != null) {
                commit.commit();
            }
        });
    }
}
