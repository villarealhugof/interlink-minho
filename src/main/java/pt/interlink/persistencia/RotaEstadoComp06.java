package pt.interlink.persistencia;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.suporte.ConfiguracaoPipeline;

/** COMP06 é o único consumidor que projeta eventos de B1–B4 no estado global e na outbox. */
public final class RotaEstadoComp06 extends RouteBuilder {
    private static final Logger LOG = LoggerFactory.getLogger(RotaEstadoComp06.class);
    private final String brokers;
    private final String groupId;
    private final RepositorioPipelinePostgres repositorio;

    public RotaEstadoComp06(String brokers, RepositorioPipelinePostgres repositorio) {
        this(brokers, ConfiguracaoPipeline.ambiente("GRUPO_ESTADO", "interlink-comp06-estado"), repositorio);
    }

    public RotaEstadoComp06(String brokers, String groupId, RepositorioPipelinePostgres repositorio) {
        this.brokers = brokers;
        this.groupId = (groupId == null || groupId.isBlank())
                ? ConfiguracaoPipeline.ambiente("GRUPO_ESTADO", "interlink-comp06-estado")
                : groupId;
        this.repositorio = repositorio;
    }

    private static String uri(String brokers) {
        return "kafka:" + ConfiguracaoPipeline.ambiente("TOPICO_ESTADO", "analise.estado") + "?brokers=" + brokers;
    }

    public static ControloFiltro emissor(EtapaPipeline etapa, ConfiguracaoPostgres cfg, String brokers,
            ProducerTemplate produtor) {
        String destino = uri(brokers) + "&synchronous=true&compressionCodec=gzip&maxRequestSize="
                + ConfiguracaoPipeline.limiteEventos() + "&bufferMemorySize=" + ConfiguracaoPipeline.limiteEventos();
        return new ControloFiltroKafka(etapa, ConsumosFiltro.postgres(cfg, etapa),
                evento -> produtor.sendBodyAndHeader(destino, evento.json(), KafkaConstants.KEY, evento.chave()));
    }

    @Override
    public void configure() {
        from(uri(brokers) + "&groupId=" + groupId + "&autoOffsetReset=earliest&autoCommitEnable=false"
                + "&allowManualCommit=true&breakOnFirstError=true&maxPartitionFetchBytes=" + ConfiguracaoPipeline.limiteEventos())
                .routeId("comp06-estado")
                .process(exchange -> {
                    var msg = exchange.getMessage();
                    var commit = msg.getHeader(KafkaConstants.MANUAL_COMMIT, KafkaManualCommit.class);
                    String corpo = msg.getBody(String.class);
                    EventoFiltro evento;
                    try {
                        evento = EventoFiltro.ler(corpo);
                        if (evento == null) throw new IllegalArgumentException("Evento nulo");
                    } catch (JsonProcessingException | IllegalArgumentException e) {
                        var origem = new OrigemMensagem(msg.getHeader(KafkaConstants.TOPIC, String.class),
                                msg.getHeader(KafkaConstants.PARTITION, Integer.class),
                                msg.getHeader(KafkaConstants.OFFSET, Long.class));
                        LOG.warn("[COMP06-ESTADO] replica={} evento=EVENTO_DANIFICADO motivo={}",
                                ConfiguracaoPipeline.identificadorReplica(), e.getMessage());
                        repositorio.registarEnvelopeDanificado("COMP06", "Evento de estado inválido",
                                origem, java.time.Instant.now(), corpo);
                        if (commit != null) commit.commit();
                        return;
                    }
                    repositorio.aplicarEvento(evento);
                    LOG.info("[COMP06-ESTADO] replica={} analysisId={} messageId={} etapa={} tipo={}",
                            ConfiguracaoPipeline.identificadorReplica(), evento.analysisId(), evento.messageId(),
                            evento.etapa().componentId(), evento.erro() == null ? "PROGRESSO" : evento.erro().code());
                    if (commit != null) commit.commit();
                });
    }
}
