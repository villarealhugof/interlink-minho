
package pt.interlink.pedido;

import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.CamelExecutionException;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;

import org.junit.jupiter.api.Test;

import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class RotaSubmissaoPedidoTest {

    private static EnvelopeMensagem carregarMsg01()
            throws Exception {

        String json = Files.readString(
                Path.of("exemplos/186-16/MSG01.json")
        );

        return MensagemJson.ler(json);
    }

    @Test
    void rotaRegistadaNoCamel() throws Exception {

        try (CamelContext context = new DefaultCamelContext()) {

            context.addRoutes(new RotaSubmissaoPedido(
                    "direct:msg01",
                    "mock:pedido"
            ));

            context.start();

            assertNotNull(
                    context.getRoute(
                            RotaSubmissaoPedido.ROUTE_ID
                    )
            );
        }
    }

    @Test
    void chaveKafkaCorrespondeAoAnalysisId()
            throws Exception {

        EnvelopeMensagem mensagem = carregarMsg01();

        try (CamelContext context = new DefaultCamelContext()) {

            context.addRoutes(new RotaSubmissaoPedido(
                    "direct:msg01",
                    "mock:pedido"
            ));

            context.start();

            MockEndpoint destino = context.getEndpoint(
                    "mock:pedido",
                    MockEndpoint.class
            );

            destino.expectedMessageCount(1);

            try (ProducerTemplate producer =
                         context.createProducerTemplate()) {

                producer.sendBody("direct:msg01", mensagem);

                destino.assertIsSatisfied();

                Exchange exchange = destino.getExchanges().get(0);

                String chaveKafka = exchange.getMessage()
                        .getHeader(KafkaConstants.KEY, String.class);

                assertEquals(mensagem.analysisId(), chaveKafka);
            }
        }
    }

    @Test
    void conteudoDaMensagemPreservado()
            throws Exception {

        EnvelopeMensagem original = carregarMsg01();

        try (CamelContext context = new DefaultCamelContext()) {

            context.addRoutes(new RotaSubmissaoPedido(
                    "direct:msg01",
                    "mock:pedido"
            ));

            context.start();

            MockEndpoint destino = context.getEndpoint(
                    "mock:pedido",
                    MockEndpoint.class
            );

            destino.expectedMessageCount(1);

            try (ProducerTemplate producer =
                         context.createProducerTemplate()) {

                producer.sendBody("direct:msg01", original);

                destino.assertIsSatisfied();

                String jsonPublicado = destino.getExchanges()
                        .get(0)
                        .getMessage()
                        .getBody(String.class);

                EnvelopeMensagem publicada =
                        MensagemJson.ler(jsonPublicado);

                assertEquals(original, publicada);
            }
        }
    }

    @Test
    void rejeitaMensagemSemAnalysisId()
            throws Exception {

        EnvelopeMensagem original = carregarMsg01();

        EnvelopeMensagem invalida = new EnvelopeMensagem(
                original.messageId(),
                null,
                original.timestamp(),
                original.sequenceNumber(),
                original.causationId(),
                original.deadlineAt(),
                original.schemaVersion(),
                original.ofertaVersion(),
                original.criteriosVersion(),
                original.payload()
        );

        try (CamelContext context = new DefaultCamelContext()) {

            context.addRoutes(new RotaSubmissaoPedido(
                    "direct:msg01",
                    "mock:pedido"
            ));

            context.start();

            MockEndpoint destino = context.getEndpoint(
                    "mock:pedido",
                    MockEndpoint.class
            );

            destino.expectedMessageCount(0);

            try (ProducerTemplate producer =
                         context.createProducerTemplate()) {

                CamelExecutionException erro = assertThrows(
                        CamelExecutionException.class,
                        () -> producer.sendBody(
                                "direct:msg01",
                                invalida
                        )
                );

                assertInstanceOf(
                        IllegalArgumentException.class,
                        erro.getCause()
                );

                assertEquals(
                        "O analysisId é obrigatório.",
                        erro.getCause().getMessage()
                );

                destino.assertIsSatisfied();
            }
        }
    }

    @Test
    void rejeitaBrokerInvalido() {

        assertThrows(
                IllegalArgumentException.class,
                () -> RotaSubmissaoPedido.criarParaKafka(null)
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> RotaSubmissaoPedido.criarParaKafka("")
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> RotaSubmissaoPedido.criarParaKafka(" ")
        );
    }
}
