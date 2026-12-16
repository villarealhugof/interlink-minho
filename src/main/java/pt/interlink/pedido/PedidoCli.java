
package pt.interlink.pedido;

import com.fasterxml.jackson.databind.JsonNode;

import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.impl.DefaultCamelContext;

import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.ConfiguracaoPostgres;
import pt.interlink.persistencia.RepositorioPipelinePostgres;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

public final class PedidoCli {

    private static final String FICHEIRO_PADRAO =
            "exemplos/186-16/MSG01.json";

    private static final String BROKER_PADRAO =
            "localhost:9092";

    private PedidoCli() {
    }

    public static void main(String[] args) {

        try {
            boolean publicar = false;
            String caminhoFicheiro = FICHEIRO_PADRAO;
            boolean ficheiroIndicado = false;

            for (String arg : args) {

                if ("--publicar".equals(arg) && !publicar) {
                    publicar = true;

                } else if (!arg.startsWith("--")
                        && !ficheiroIndicado) {

                    caminhoFicheiro = arg;
                    ficheiroIndicado = true;

                } else {
                    throw new IllegalArgumentException(
                            "Utilização: PedidoCli "
                            + "[ficheiro MSG01.json] [--publicar]"
                    );
                }
            }

            Path ficheiro = Path.of(caminhoFicheiro);

            String json = Files.readString(ficheiro);

            // Suporte para ficheiros UTF-8 com BOM.
            if (json.startsWith("\uFEFF")) {
                json = json.substring(1);
            }

            EnvelopeMensagem modelo = MensagemJson.ler(json);

            JsonNode payload = modelo.payload();

            PedidoAnalise pedido = new PedidoAnalise(
                    lerTexto(payload, "origemId"),
                    lerTexto(payload, "destinoId"),
                    LocalDate.parse(
                            lerTexto(payload, "dataAnalise")
                    ),
                    LocalTime.parse(
                            lerTexto(payload, "horaInicio")
                    ),
                    LocalTime.parse(
                            lerTexto(payload, "horaFim")
                    ),
                    lerInteiro(payload, "maxTransbordos")
            );

            SubmissaoPedido submissao = new SubmissaoPedido();

            EnvelopeMensagem mensagem =
                    submissao.criarMensagem(
                            pedido,
                            modelo.schemaVersion(),
                            modelo.ofertaVersion(),
                            modelo.criteriosVersion()
                    );

            if (publicar) {
                registarAnalisePendente(mensagem);
                publicarMensagem(mensagem);
            }

            System.out.println(
                    MensagemJson.escrever(mensagem)
            );

        } catch (Exception e) {

            System.err.println(
                    "Erro na submissão do pedido: "
                            + e.getMessage()
            );

            System.exit(1);
        }
    }

    /**
     * Regista a análise no PostgreSQL com o estado Pendente
     * antes da publicação da MSG01 no Kafka.
     */
    private static void registarAnalisePendente(
            EnvelopeMensagem mensagem
    ) {

        ConfiguracaoPostgres configuracao =
                ConfiguracaoPostgres.deAmbiente();

        RepositorioPipelinePostgres repositorio =
                new RepositorioPipelinePostgres(configuracao);

        repositorio.registarAnalisePendente(
                mensagem,
                Instant.now()
        );

        System.err.println(
                "Análise registada com estado Pendente: "
                        + mensagem.analysisId()
        );
    }

    /**
     * Publica a MSG01 através da rota Apache Camel.
     */
    private static void publicarMensagem(
            EnvelopeMensagem mensagem
    ) throws Exception {

        String brokers = System.getenv("BROKERS");

        if (brokers == null || brokers.isBlank()) {
            brokers = BROKER_PADRAO;
        }

        try (CamelContext context = new DefaultCamelContext()) {

            context.addRoutes(
                    RotaSubmissaoPedido.criarParaKafka(brokers)
            );

            context.start();

            try (ProducerTemplate producer =
                         context.createProducerTemplate()) {

                producer.sendBody(
                        RotaSubmissaoPedido.URI_ENTRADA,
                        mensagem
                );
            }
        }

        System.err.println(
                "MSG01 publicada em "
                        + pt.interlink.suporte.ConfiguracaoPipeline.topicoSaida(RotaSubmissaoPedido.TOPICO_SAIDA)
        );

        System.err.println(
                "Chave Kafka: " + mensagem.analysisId()
        );
    }

    private static String lerTexto(
            JsonNode payload,
            String campo
    ) {

        JsonNode valor =
                payload == null ? null : payload.get(campo);

        if (valor == null
                || !valor.isTextual()
                || valor.asText().isBlank()) {

            throw new IllegalArgumentException(
                    "Campo inválido ou ausente: " + campo
            );
        }

        return valor.asText();
    }

    private static int lerInteiro(
            JsonNode payload,
            String campo
    ) {

        JsonNode valor =
                payload == null ? null : payload.get(campo);

        if (valor == null
                || !valor.isIntegralNumber()
                || !valor.canConvertToInt()) {

            throw new IllegalArgumentException(
                    "Campo inteiro inválido: " + campo
            );
        }

        return valor.asInt();
    }
}
