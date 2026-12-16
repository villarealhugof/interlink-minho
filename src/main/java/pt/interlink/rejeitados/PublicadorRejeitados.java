package pt.interlink.rejeitados;

import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.kafka.KafkaConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pt.interlink.persistencia.ContratoEstadoPipeline;

import java.time.Clock;
import java.util.List;
import java.util.Objects;

/**
 * Publicador recuperável de ocorrências pendentes (padrão Transactional Outbox) para o
 * tópico {@code analise.rejeitados} (secção 5.4 do documento M3).
 *
 * <p>Lê as ocorrências ainda em estado {@code PENDENTE}, envia cada uma com a chave Kafka
 * adequada ({@code analysisId}, ou {@code errorId} se o envelope original estava danificado)
 * e só marca a ocorrência como {@code PUBLICADA} após confirmação de envio. Em caso de
 * interrupção ou reinício, uma nova instância retoma automaticamente as pendentes.</p>
 */
public class PublicadorRejeitados {

    private static final Logger LOG = LoggerFactory.getLogger(PublicadorRejeitados.class);
    public static final String TOPICO_REJEITADOS = "analise.rejeitados";

    /** Abstração de envio para permitir ligação a Apache Camel/Kafka ou simulação de falhas em testes. */
    @FunctionalInterface
    public interface EnviadorRejeitados {
        void enviar(String chaveKafka, String payloadJson) throws Exception;
    }

    private final ContratoEstadoPipeline repositorio;
    private final EnviadorRejeitados enviador;
    private final Clock clock;

    public PublicadorRejeitados(
            ContratoEstadoPipeline repositorio,
            EnviadorRejeitados enviador
    ) {
        this(repositorio, enviador, Clock.systemUTC());
    }

    public PublicadorRejeitados(
            ContratoEstadoPipeline repositorio,
            EnviadorRejeitados enviador,
            Clock clock
    ) {
        this.repositorio = Objects.requireNonNull(repositorio, "repositorio é obrigatório");
        this.enviador = Objects.requireNonNull(enviador, "enviador é obrigatório");
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
    }

    /**
     * Cria um {@link EnviadorRejeitados} apoiado num {@link ProducerTemplate} do Apache Camel,
     * fixando {@link KafkaConstants#KEY} com a chave Kafka definida pela ocorrência.
     */
    public static EnviadorRejeitados enviadorCamel(ProducerTemplate producer, String uriDestino) {
        Objects.requireNonNull(producer, "producer é obrigatório");
        Objects.requireNonNull(uriDestino, "uriDestino é obrigatório");
        return (chaveKafka, payloadJson) ->
                producer.sendBodyAndHeader(uriDestino, payloadJson, KafkaConstants.KEY, chaveKafka);
    }

    /**
     * Percorre todas as ocorrências pendentes e tenta publicá-las em {@code analise.rejeitados}.
     *
     * <p>Se o envio de uma ocorrência falhar (ex.: interrupção antes de publicar), essa ocorrência
     * permanece {@code PENDENTE} na base de dados para ser retomada após reinício, e a exceção
     * é propagada para o chamador.</p>
     *
     * @return número de ocorrências publicadas e confirmadas neste ciclo.
     */
    public int publicarPendentes() throws Exception {
        List<OcorrenciaPendente> pendentes = repositorio.listarOcorrenciasPendentes();
        int publicadas = 0;
        Exception ultimaFalha = null;

        for (OcorrenciaPendente pendente : pendentes) {
            try {
                String json = OcorrenciaJson.escrever(pendente.ocorrencia());
                enviador.enviar(pendente.chaveKafka(), json);

                // Só marca como PUBLICADA depois de o envio ser confirmado sem erro
                repositorio.marcarOcorrenciaPublicada(pendente.ocorrencia().errorId(), clock.instant());
                publicadas++;
                LOG.info("[OUTBOX] errorId={} analysisId={} code={} evento=REJEICAO_PUBLICADA",
                        pendente.ocorrencia().errorId(), pendente.ocorrencia().analysisId(), pendente.ocorrencia().code());
            } catch (Exception e) {
                ultimaFalha = e;
                LOG.warn("[OUTBOX] errorId={} analysisId={} evento=FALHA_PUBLICACAO motivo={}",
                        pendente.ocorrencia().errorId(), pendente.ocorrencia().analysisId(), e.getMessage());
            }
        }
        if (ultimaFalha != null) {
            throw ultimaFalha;
        }
        return publicadas;
    }
}
