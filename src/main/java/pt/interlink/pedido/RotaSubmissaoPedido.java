
package pt.interlink.pedido;

import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.suporte.ConfiguracaoPipeline;

import java.util.Objects;

/**
 * Rota Apache Camel do componente COMP01.
 *
 * Recebe o envelope MSG01, define o analysisId como
 * chave Kafka e publica a mensagem em analise.pedido.
 *
 * Os endpoints são configuráveis para permitir testes
 * em memória e execução real através de Kafka.
 */
public class RotaSubmissaoPedido extends RouteBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(RotaSubmissaoPedido.class);

    public static final String ROUTE_ID =
            "rota-comp01-submissao";

    public static final String URI_ENTRADA =
            "direct:msg01";

    public static final String TOPICO_SAIDA =
            "analise.pedido";

    private final String uriEntrada;
    private final String uriSaida;

    /**
     * Construtor com endpoints Camel configuráveis.
     */
    public RotaSubmissaoPedido(
            String uriEntrada,
            String uriSaida
    ) {
        this.uriEntrada = Objects.requireNonNull(
                uriEntrada, "uriEntrada é obrigatório"
        );

        this.uriSaida = Objects.requireNonNull(
                uriSaida, "uriSaida é obrigatório"
        );
    }

    /**
     * Cria a rota para publicação num broker Kafka.
     */
    public static RotaSubmissaoPedido criarParaKafka(
            String brokers
    ) {
        if (brokers == null || brokers.isBlank()) {
            throw new IllegalArgumentException(
                    "O endereço do broker Kafka é obrigatório."
            );
        }

        String topico = ConfiguracaoPipeline.topicoSaida(TOPICO_SAIDA);
        String saida = "kafka:" + topico
                + "?brokers=" + brokers
                + "&synchronous=true&requestRequiredAcks=all&maxRequestSize=" + ConfiguracaoPipeline.kafkaMaxRequestBytes();

        return new RotaSubmissaoPedido(
                URI_ENTRADA,
                saida
        );
    }

    /**
     * Configura a publicação da MSG01.
     */
    @Override
    public void configure() {
        from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(exchange -> {

                    EnvelopeMensagem mensagem =
                            exchange.getMessage()
                                    .getBody(EnvelopeMensagem.class);

                    if (mensagem == null) {
                        throw new IllegalArgumentException(
                                "A mensagem é obrigatória."
                        );
                    }

                    String analysisId = mensagem.analysisId();

                    if (analysisId == null || analysisId.isBlank()) {
                        throw new IllegalArgumentException(
                                "O analysisId é obrigatório."
                        );
                    }

                    exchange.getMessage().setHeader(
                            KafkaConstants.KEY,
                            analysisId
                    );

                    exchange.setProperty("comp01.analysisId", analysisId);
                    exchange.setProperty("comp01.messageId", mensagem.messageId());
                    exchange.setProperty("comp01.oferta", mensagem.ofertaVersion());

                    exchange.getMessage().setBody(
                            MensagemJson.escrever(mensagem)
                    );
                })
                .to(uriSaida)
                .process(exchange -> LOG.info(
                        "[COMP01] replica={} analysisId={} messageId={} oferta={} evento=MSG01_PUBLICADA",
                        ConfiguracaoPipeline.identificadorReplica(),
                        exchange.getProperty("comp01.analysisId", String.class),
                        exchange.getProperty("comp01.messageId", String.class),
                        exchange.getProperty("comp01.oferta", String.class)
                ));
    }
}
