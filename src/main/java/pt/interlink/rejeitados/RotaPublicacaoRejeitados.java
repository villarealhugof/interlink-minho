package pt.interlink.rejeitados;

import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.support.LifecycleStrategySupport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pt.interlink.persistencia.ContratoEstadoPipeline;
import pt.interlink.suporte.ConfiguracaoPipeline;

import java.time.Clock;
import java.util.Objects;

/**
 * Rota Apache Camel para publicação de ocorrências em {@code analise.rejeitados}.
 *
 * <p>Suporta dois modos complementares:</p>
 * <ul>
 *   <li><b>Envio sob demanda ({@code direct:}):</b> recebe o JSON da ocorrência, assegura o
 *       cabeçalho {@link KafkaConstants#KEY} ({@code analysisId} ou {@code errorId}) e publica
 *       em {@code analise.rejeitados};</li>
 *   <li><b>Recuperação periódica automática ({@code timer:}):</b> quando instanciada com
 *       {@link ContratoEstadoPipeline}, ativa uma segunda rota {@code timer:} que consulta
 *       periodicamente {@code ocorrencias_pendentes} através de {@link PublicadorRejeitados},
 *       publicando pendentes automaticamente em runtime e após reinício da aplicação.</li>
 * </ul>
 */
public class RotaPublicacaoRejeitados extends RouteBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(RotaPublicacaoRejeitados.class);
    public static final String ROUTE_ID = "rota-rejeitados-publicacao";
    public static final String ROUTE_ID_TIMER = "rota-rejeitados-outbox-timer";
    public static final String URI_ENVIO_DIRETO = "direct:enviar-rejeitado";
    public static final String TOPICO_SAIDA = PublicadorRejeitados.TOPICO_REJEITADOS;

    /** Intervalo por omissão entre ciclos de verificação da caixa de saída (2 segundos). */
    public static final long PERIODO_PADRAO_MS = 2_000L;

    /** Atraso inicial por omissão do temporizador (arranque imediato após reinício). */
    public static final long DELAY_INICIAL_PADRAO_MS = 0L;

    private final String uriEntrada;
    private final String uriSaida;
    private final ContratoEstadoPipeline repositorio;
    private final long delayInicialMs;
    private final long periodoMs;
    private final Clock clock;

    /**
     * Construtor simples (apenas rota de envio sob demanda {@code direct: -> uriSaida}).
     */
    public RotaPublicacaoRejeitados(String uriEntrada, String uriSaida) {
        this(uriEntrada, uriSaida, null, DELAY_INICIAL_PADRAO_MS, PERIODO_PADRAO_MS, Clock.systemUTC());
    }

    /**
     * Construtor com publicação periódica automática ({@code timer:}) sobre {@link ContratoEstadoPipeline}.
     */
    public RotaPublicacaoRejeitados(
            String uriEntrada,
            String uriSaida,
            ContratoEstadoPipeline repositorio,
            long periodoMs
    ) {
        this(uriEntrada, uriSaida, repositorio, DELAY_INICIAL_PADRAO_MS, periodoMs, Clock.systemUTC());
    }

    /**
     * Construtor completo com controlo de atraso inicial, período do temporizador e relógio UTC.
     */
    public RotaPublicacaoRejeitados(
            String uriEntrada,
            String uriSaida,
            ContratoEstadoPipeline repositorio,
            long delayInicialMs,
            long periodoMs,
            Clock clock
    ) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriSaida = Objects.requireNonNull(uriSaida, "uriSaida é obrigatório");
        this.repositorio = repositorio;
        if (delayInicialMs < 0) {
            throw new IllegalArgumentException("delayInicialMs não pode ser negativo.");
        }
        if (periodoMs <= 0) {
            throw new IllegalArgumentException("periodoMs tem de ser positivo.");
        }
        this.delayInicialMs = delayInicialMs;
        this.periodoMs = periodoMs;
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
    }

    /** Cria a rota de envio sob demanda ligada diretamente ao tópico Kafka {@code analise.rejeitados}. */
    public static RotaPublicacaoRejeitados criarParaKafka(String brokers) {
        validarBrokers(brokers);
        String topico = ConfiguracaoPipeline.topicoSaida(TOPICO_SAIDA);
        String saida = "kafka:" + topico + "?brokers=" + brokers
                + "&synchronous=true&maxRequestSize=" + ConfiguracaoPipeline.limiteEventos()
                + "&compressionCodec=gzip&bufferMemorySize=" + ConfiguracaoPipeline.limiteEventos();
        return new RotaPublicacaoRejeitados(URI_ENVIO_DIRETO, saida);
    }

    /**
     * Cria a rota ligada ao tópico Kafka {@code analise.rejeitados} com recuperação automática
     * periódica ({@code timer:}) de {@code ocorrencias_pendentes}.
     */
    public static RotaPublicacaoRejeitados criarParaKafkaComTimer(
            String brokers,
            ContratoEstadoPipeline repositorio
    ) {
        return criarParaKafkaComTimer(brokers, repositorio, ConfiguracaoPipeline.outboxPeriodoMs(), Clock.systemUTC());
    }

    /**
     * Cria a rota ligada ao tópico Kafka {@code analise.rejeitados} com recuperação automática
     * periódica ({@code timer:}) parametrizável.
     */
    public static RotaPublicacaoRejeitados criarParaKafkaComTimer(
            String brokers,
            ContratoEstadoPipeline repositorio,
            long periodoMs,
            Clock clock
    ) {
        validarBrokers(brokers);
        Objects.requireNonNull(repositorio, "repositorio é obrigatório para ativar a rota timer");
        String topico = ConfiguracaoPipeline.topicoSaida(TOPICO_SAIDA);
        String saida = "kafka:" + topico + "?brokers=" + brokers
                + "&synchronous=true&maxRequestSize=" + ConfiguracaoPipeline.limiteEventos()
                + "&compressionCodec=gzip&bufferMemorySize=" + ConfiguracaoPipeline.limiteEventos();
        return new RotaPublicacaoRejeitados(
                URI_ENVIO_DIRETO,
                saida,
                repositorio,
                DELAY_INICIAL_PADRAO_MS,
                periodoMs,
                clock
        );
    }

    private static void validarBrokers(String brokers) {
        if (brokers == null || brokers.isBlank()) {
            throw new IllegalArgumentException("O endereço do broker Kafka é obrigatório.");
        }
    }

    @Override
    public void configure() {
        from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(exchange -> {
                    String chave = exchange.getMessage().getHeader(KafkaConstants.KEY, String.class);
                    if (chave == null || chave.isBlank()) {
                        String body = exchange.getMessage().getBody(String.class);
                        OcorrenciaRejeicao ocorrencia = OcorrenciaJson.ler(body);
                        exchange.getMessage().setHeader(KafkaConstants.KEY, ocorrencia.chaveKafka());
                    }
                })
                .to(uriSaida);

        if (repositorio != null) {
            ProducerTemplate producer = getContext().createProducerTemplate();
            getContext().addLifecycleStrategy(new LifecycleStrategySupport() {
                @Override
                public void onContextStopping(CamelContext context) {
                    try {
                        producer.close();
                    } catch (Exception ignored) {
                        // Encerramento limpo
                    }
                }
            });
            PublicadorRejeitados publicador = new PublicadorRejeitados(
                    repositorio,
                    PublicadorRejeitados.enviadorCamel(producer, uriEntrada),
                    clock
            );

            String uriTimer = "timer:outbox-rejeitados?delay=" + delayInicialMs + "&period=" + periodoMs;
            from(uriTimer)
                    .routeId(ROUTE_ID_TIMER)
                    .process(exchange -> {
                        int publicadas = publicador.publicarPendentes();
                        if (publicadas > 0) {
                            LOG.info("[OUTBOX] replica={} evento=CICLO_OUTBOX publicadas={}",
                                    ConfiguracaoPipeline.identificadorReplica(), publicadas);
                        }
                        exchange.getMessage().setHeader("ocorrenciasPublicadas", publicadas);
                    });
        }
    }
}
