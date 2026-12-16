package pt.interlink.rejeitados;

import org.apache.camel.builder.RouteBuilder;

import java.util.Objects;

/**
 * Rota Apache Camel do consumidor de diagnóstico técnico do tópico {@code analise.rejeitados}.
 *
 * <p>Garante registo idempotente por {@code errorId}: reentregas da mesma rejeição mantêm
 * um único registo na tabela {@code diagnostico_rejeitados}.</p>
 */
public class RotaDiagnosticoRejeitados extends RouteBuilder {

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
        return criarParaKafka(brokers, GRUPO_CONSUMIDOR, null, consumidor);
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
        String grupo = (groupId == null || groupId.isBlank()) ? GRUPO_CONSUMIDOR : groupId;
        String entrada = "kafka:" + TOPICO_ENTRADA
                + "?brokers=" + brokers
                + "&groupId=" + grupo
                + "&autoOffsetReset=earliest"
                + "&breakOnFirstError=true"
                + "&maxPartitionFetchBytes=10485760";
        return new RotaDiagnosticoRejeitados(entrada, uriConfirmacao, consumidor);
    }

    @Override
    public void configure() {
        var definicao = from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(exchange -> {
                    String ocorrenciaJson = exchange.getMessage().getBody(String.class);
                    boolean novoRegisto = consumidor.registarJson(ocorrenciaJson);
                    exchange.getMessage().setHeader("diagnosticoNovoRegisto", novoRegisto);
                });

        if (uriConfirmacao != null && !uriConfirmacao.isBlank()) {
            definicao.to(uriConfirmacao);
        }
    }
}
