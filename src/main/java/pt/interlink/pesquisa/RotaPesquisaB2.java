package pt.interlink.pesquisa;

import java.time.Clock;
import java.util.Objects;

import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;

import com.fasterxml.jackson.core.JsonProcessingException;

import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.ContratoEstadoPipeline;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.ResultadoValidacaoEtapa;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;

/**
 * Rota Apache Camel do componente COMP03 / B2.
 *
 * Consome MSG02 e publica MSG03 com analysisId
 * como chave Kafka.
 */
public class RotaPesquisaB2 extends RouteBuilder {

    public static final String ROUTE_ID =
            "rota-comp03-b2-pesquisa";

    public static final String TOPICO_ENTRADA =
            "analise.servicos-ativos";

    public static final String TOPICO_SAIDA =
            "analise.alternativas-candidatas";

    public static final String GRUPO_CONSUMIDOR =
            "interlink-comp03-b2";

    private static final EtapaPipeline ETAPA =
            EtapaPipeline.COMP03_B2;

    private static final String PROP_ENTRADA =
            "b2.envelopeEntrada";

    private static final String PROP_COMMIT =
            "b2.commitKafka";

    private final String uriEntrada;
    private final String uriSaida;

    private final PesquisadorAlternativasB2 pesquisador;
    private final ContratoEstadoPipeline repositorio;
    private final Clock clock;

    public RotaPesquisaB2(
            String uriEntrada,
            String uriSaida,
            PesquisadorAlternativasB2 pesquisador,
            ContratoEstadoPipeline repositorio,
            Clock clock) {

        this.uriEntrada = Objects.requireNonNull(uriEntrada);
        this.uriSaida = Objects.requireNonNull(uriSaida);
        this.pesquisador = Objects.requireNonNull(pesquisador);
        this.repositorio = Objects.requireNonNull(repositorio);
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * Configuração da rota para Kafka.
     */
    public static RotaPesquisaB2 criarParaKafka(
            String brokers,
            PesquisadorAlternativasB2 pesquisador,
            ContratoEstadoPipeline repositorio) {

        if (brokers == null || brokers.isBlank()) {

            throw new IllegalArgumentException(
                    "Endereço Kafka obrigatório.");
        }

        String entrada = "kafka:" + TOPICO_ENTRADA
                + "?brokers=" + brokers
                + "&groupId=" + GRUPO_CONSUMIDOR
                + "&autoOffsetReset=earliest"
                + "&autoCommitEnable=false"
                + "&allowManualCommit=true"
                + "&breakOnFirstError=true"
                + "&maxPartitionFetchBytes=10485760";

        String saida = "kafka:" + TOPICO_SAIDA
                + "?brokers=" + brokers
                + "&synchronous=true"
                + "&maxRequestSize=10485760"
                + "&compressionCodec=gzip";

        return new RotaPesquisaB2(
                entrada,
                saida,
                pesquisador,
                repositorio,
                Clock.systemUTC()
        );
    }

    @Override
    public void configure() {

        from(uriEntrada)
                .routeId(ROUTE_ID)
                .process(this::prepararMensagem)
                .to(uriSaida)
                .process(this::concluirEtapa);
    }

    private void prepararMensagem(Exchange exchange)
            throws Exception {

        KafkaManualCommit commit = exchange.getMessage()
                .getHeader(
                        KafkaConstants.MANUAL_COMMIT,
                        KafkaManualCommit.class);

        if (commit != null) {
            exchange.setProperty(PROP_COMMIT, commit);
        }

        String topico = exchange.getMessage()
                .getHeader(KafkaConstants.TOPIC, String.class);

        if (topico == null || topico.isBlank()) {
            topico = TOPICO_ENTRADA;
        }

        Integer particao = exchange.getMessage()
                .getHeader(KafkaConstants.PARTITION, Integer.class);

        Long offset = exchange.getMessage()
                .getHeader(KafkaConstants.OFFSET, Long.class);

        OrigemMensagem origem = new OrigemMensagem(
                topico, particao, offset);

        String json = exchange.getMessage()
                .getBody(String.class);

        if (json == null || json.isBlank()) {

            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "MSG02 vazia ou nula.",
                    origem,
                    clock.instant());

            terminarSemPublicar(exchange);
            return;
        }

        EnvelopeMensagem entrada;

        try {

            entrada = MensagemJson.ler(json);

        } catch (JsonProcessingException e) {

            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "MSG02 ilegível: " + e.getOriginalMessage(),
                    origem,
                    clock.instant());

            terminarSemPublicar(exchange);
            return;
        }

        if (entrada == null
                || entrada.analysisId() == null
                || entrada.analysisId().isBlank()
                || entrada.messageId() == null
                || entrada.messageId().isBlank()
                || entrada.deadlineAt() == null) {

            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "Envelope MSG02 inválido.",
                    origem,
                    clock.instant());

            terminarSemPublicar(exchange);
            return;
        }

        ResultadoValidacaoEtapa validacao =
                repositorio.verificarEntradaEtapa(
                        ETAPA,
                        entrada,
                        origem,
                        clock.instant());

        if (!validacao.deveProcessar()) {

            if (validacao.decisao()
                    == ResultadoValidacaoEtapa.DecisaoConsumoEtapa
                    .FORA_DE_ORDEM_AGUARDAR) {

                // Não confirmar o consumo:
                // a dependência anterior ainda não terminou.
                throw new IllegalStateException(
                        validacao.detalhe());
            }

            terminarSemPublicar(exchange);
            return;
        }

        if (repositorio.obterAnalise(
                entrada.analysisId()).isEmpty()) {

            throw new IllegalStateException(
                    "A análise ainda não foi registada.");
        }

        String msg03;

        try {

            msg03 = pesquisador.pesquisarJson(json);

        } catch (IllegalArgumentException e) {

            repositorio.registarFalhaDefinitiva(
                    ETAPA.componentId(),
                    entrada.analysisId(),
                    entrada.messageId(),
                    OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO,
                    e.getMessage(),
                    entrada.deadlineAt(),
                    origem,
                    true,
                    clock.instant());

            terminarSemPublicar(exchange);
            return;
        }

        // Revalidar o prazo antes da publicação.
        validacao = repositorio.verificarEntradaEtapa(
                ETAPA,
                entrada,
                origem,
                clock.instant());

        if (!validacao.deveProcessar()) {

            if (validacao.decisao()
                    == ResultadoValidacaoEtapa.DecisaoConsumoEtapa
                    .FORA_DE_ORDEM_AGUARDAR) {

                throw new IllegalStateException(
                        validacao.detalhe());
            }

            terminarSemPublicar(exchange);
            return;
        }

        exchange.setProperty(PROP_ENTRADA, entrada);

        exchange.getMessage().setHeader(
                KafkaConstants.KEY,
                entrada.analysisId());

        exchange.getMessage().setBody(msg03);
    }

    /**
     * Regista a conclusão após a publicação da MSG03.
     */
    private void concluirEtapa(Exchange exchange) {

        EnvelopeMensagem entrada = exchange.getProperty(
                PROP_ENTRADA, EnvelopeMensagem.class);

        boolean registada =
                repositorio.registarConclusaoEtapa(
                        ETAPA,
                        entrada.analysisId(),
                        entrada.messageId(),
                        clock.instant());

        if (!registada && !repositorio.jaConsumiu(
                ETAPA.componentId(), entrada.messageId())) {

            throw new IllegalStateException(
                    "Não foi possível registar a conclusão do B2.");
        }

        confirmarConsumo(exchange);
    }

    private void terminarSemPublicar(Exchange exchange) {

        confirmarConsumo(exchange);
        exchange.setRouteStop(true);
    }

    private void confirmarConsumo(Exchange exchange) {

        KafkaManualCommit commit = exchange.getProperty(
                PROP_COMMIT,
                KafkaManualCommit.class);

        if (commit != null) {
            commit.commit();
        }
    }
}
