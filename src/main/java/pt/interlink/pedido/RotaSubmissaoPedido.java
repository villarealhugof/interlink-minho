
package pt.interlink.pedido;

import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;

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

        String saida = "kafka:" + TOPICO_SAIDA
                + "?brokers=" + brokers
                + "&maxRequestSize=10485760";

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

                    exchange.getMessage().setBody(
                            MensagemJson.escrever(mensagem)
                    );
                })
                .to(uriSaida);
    }
}
