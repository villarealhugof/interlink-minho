package pt.interlink.rejeitados;

import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;

import java.util.Objects;

/**
 * Rota Apache Camel para publicação de ocorrências em {@code analise.rejeitados}
 * (tanto sob demanda via {@code direct:} como em ciclo periódico de recuperação via {@code timer:}).
 */
public class RotaPublicacaoRejeitados extends RouteBuilder {

    public static final String ROUTE_ID = "rota-rejeitados-publicacao";
    public static final String URI_ENVIO_DIRETO = "direct:enviar-rejeitado";
    public static final String TOPICO_SAIDA = PublicadorRejeitados.TOPICO_REJEITADOS;

    private final String uriEntrada;
    private final String uriSaida;

    public RotaPublicacaoRejeitados(String uriEntrada, String uriSaida) {
        this.uriEntrada = Objects.requireNonNull(uriEntrada, "uriEntrada é obrigatório");
        this.uriSaida = Objects.requireNonNull(uriSaida, "uriSaida é obrigatório");
    }

    /** Cria a rota ligada diretamente ao tópico Kafka {@code analise.rejeitados}. */
    public static RotaPublicacaoRejeitados criarParaKafka(String brokers) {
        if (brokers == null || brokers.isBlank()) {
            throw new IllegalArgumentException("O endereço do broker Kafka é obrigatório.");
        }
        String saida = "kafka:" + TOPICO_SAIDA + "?brokers=" + brokers;
        return new RotaPublicacaoRejeitados(URI_ENVIO_DIRETO, saida);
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
    }
}
