package pt.interlink.pesquisa;

import java.time.Clock;
import java.util.Objects;

import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;

import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.ControloFiltro;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.ResultadoValidacaoEtapa;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.suporte.ConfiguracaoPipeline;

/**
 * Rota Apache Camel do componente COMP03 / B2.
 *
 * Consome MSG02 e publica MSG03 com analysisId
 * como chave Kafka.
 */
public class RotaPesquisaB2 extends RouteBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(RotaPesquisaB2.class);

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

    private static final String PROP_INICIO_NS =
            "b2.inicioNs";

    private static final String PROP_PARTICAO =
            "b2.particao";

    private final String uriEntrada;
    private final String uriSaida;

    private final PesquisadorAlternativasB2 pesquisador;
    private final ControloFiltro repositorio;
    private final Clock clock;

    public RotaPesquisaB2(
            String uriEntrada,
            String uriSaida,
            PesquisadorAlternativasB2 pesquisador,
            ControloFiltro repositorio,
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
            ControloFiltro repositorio) {

        if (brokers == null || brokers.isBlank()) {

            throw new IllegalArgumentException(
                    "Endereço Kafka obrigatório.");
        }

        String topicoIn = ConfiguracaoPipeline.topicoEntrada(TOPICO_ENTRADA);
        String topicoOut = ConfiguracaoPipeline.topicoSaida(TOPICO_SAIDA);
        String grupo = ConfiguracaoPipeline.groupId(GRUPO_CONSUMIDOR);
        int maxBytes = ConfiguracaoPipeline.kafkaMaxRequestBytes();

        String entrada = "kafka:" + topicoIn
                + "?brokers=" + brokers
                + "&groupId=" + grupo
                + "&autoOffsetReset=earliest"
                + "&autoCommitEnable=false"
                + "&allowManualCommit=true"
                + "&breakOnFirstError=true"
                + "&maxPartitionFetchBytes=" + maxBytes;

        String saida = "kafka:" + topicoOut
                + "?brokers=" + brokers
                + "&synchronous=true"
                + "&maxRequestSize=" + maxBytes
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

        exchange.setProperty(PROP_INICIO_NS, System.nanoTime());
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

        exchange.setProperty(PROP_PARTICAO, particao);

        OrigemMensagem origem = new OrigemMensagem(
                topico, particao, offset);

        String json = exchange.getMessage()
                .getBody(String.class);

        if (json == null || json.isBlank()) {
            LOG.warn("[COMP03] replica={} particao={} offset={} evento=ENVELOPE_DANIFICADO motivo=MSG02_VAZIA",
                    ConfiguracaoPipeline.identificadorReplica(), particao, offset);
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "MSG02 vazia ou nula.",
                    origem,
                    clock.instant(),
                    json);

            terminarSemPublicar(exchange);
            return;
        }

        EnvelopeMensagem entrada;

        try {

            entrada = MensagemJson.ler(json);

        } catch (JsonProcessingException e) {
            LOG.warn("[COMP03] replica={} particao={} offset={} evento=ENVELOPE_DANIFICADO motivo={}",
                    ConfiguracaoPipeline.identificadorReplica(), particao, offset, e.getOriginalMessage());
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "MSG02 ilegível: " + e.getOriginalMessage(),
                    origem,
                    clock.instant(),
                    json);

            terminarSemPublicar(exchange);
            return;
        }

        if (entrada == null
                || entrada.analysisId() == null
                || entrada.analysisId().isBlank()
                || entrada.messageId() == null
                || entrada.messageId().isBlank()
                || entrada.deadlineAt() == null) {
            LOG.warn("[COMP03] replica={} particao={} offset={} evento=ENVELOPE_DANIFICADO motivo=CAMPOS_OBRIGATORIOS_AUSENTES",
                    ConfiguracaoPipeline.identificadorReplica(), particao, offset);
            repositorio.registarEnvelopeDanificado(
                    ETAPA.componentId(),
                    "Envelope MSG02 inválido.",
                    origem,
                    clock.instant(),
                    json);

            terminarSemPublicar(exchange);
            return;
        }

        ResultadoValidacaoEtapa validacao =
                repositorio.verificarEntradaEtapa(ETAPA, entrada, origem, clock.instant(), json);

        if (!validacao.deveProcessar()) {
            LOG.info("[COMP03] replica={} analysisId={} messageId={} particao={} evento={}",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(),
                    particao, validacao.decisao());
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


        String msg03;

        try {

            msg03 = pesquisador.pesquisarJson(json);

        } catch (IllegalArgumentException e) {

            LOG.warn("[COMP03] replica={} analysisId={} messageId={} evento=REJEITADA_CONTRATO motivo={}",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(), e.getMessage());
            repositorio.registarFalhaDefinitiva(
                    ETAPA.componentId(),
                    entrada.analysisId(),
                    entrada.messageId(),
                    OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO,
                    e.getMessage(),
                    entrada.deadlineAt(),
                    origem,
                    true,
                    clock.instant(),
                    json);

            terminarSemPublicar(exchange);
            return;
        } catch (RuntimeException e) {
            LOG.error("[COMP03] replica={} analysisId={} messageId={} evento=FALHA_TECNICA motivo={}",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(), e.getMessage());
            repositorio.registarFalhaDefinitiva(
                    ETAPA.componentId(),
                    entrada.analysisId(),
                    entrada.messageId(),
                    OcorrenciaRejeicao.CODIGO_FALHA_TECNICA,
                    "Erro inesperado em B2: " + e.getMessage(),
                    entrada.deadlineAt(),
                    origem,
                    true,
                    clock.instant(),
                    json);

            terminarSemPublicar(exchange);
            return;
        }

        // Revalidar o prazo antes da publicação.
        validacao = repositorio.verificarEntradaEtapa(ETAPA, entrada, origem, clock.instant(), json);

        if (!validacao.deveProcessar()) {
            LOG.info("[COMP03] replica={} analysisId={} messageId={} particao={} evento={} fase=PRE_PUBLICACAO",
                    ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(),
                    particao, validacao.decisao());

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

        Long inicioNs = exchange.getProperty(PROP_INICIO_NS, Long.class);
        long duracaoMs = inicioNs == null ? -1 : (System.nanoTime() - inicioNs) / 1_000_000L;
        LOG.info("[COMP03] replica={} analysisId={} messageId={} particao={} duracaoMs={} evento=MSG03_PUBLICADA",
                ConfiguracaoPipeline.identificadorReplica(), entrada.analysisId(), entrada.messageId(),
                exchange.getProperty(PROP_PARTICAO), duracaoMs);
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
