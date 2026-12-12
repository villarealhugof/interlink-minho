package pt.interlink.pesquisa;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.apache.camel.CamelContext;
import org.apache.camel.CamelExecutionException;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.EstadoAnalise;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.RepositorioPipelineMemoria;
import pt.interlink.rejeitados.OcorrenciaRejeicao;

class RotaPesquisaB2Test {

    private static final ObjectMapper MAPPER =
            new ObjectMapper();

    private static final Instant AGORA =
            Instant.parse("2026-11-25T12:00:02Z");

    private RepositorioPipelineMemoria repositorio;

    private EnvelopeMensagem msg01;
    private String msg02Json;

    @BeforeEach
    void preparar() throws Exception {

        repositorio = new RepositorioPipelineMemoria();

        msg01 = MensagemJson.ler(
                Files.readString(
                        Path.of("exemplos/186-16/MSG01.json")));

        msg02Json = Files.readString(
                Path.of("exemplos/186-16/MSG02.json"));

        repositorio.registarAnalisePendente(
                msg01, AGORA);
    }

    private void concluirB1() {

        assertTrue(repositorio.registarConclusaoEtapa(
                EtapaPipeline.COMP02_B1,
                msg01.analysisId(),
                msg01.messageId(),
                AGORA));
    }

    private CamelContext criarContexto(Instant instante)
            throws Exception {

        Clock clock = Clock.fixed(
                instante, ZoneOffset.UTC);

        CamelContext context = new DefaultCamelContext();

        context.addRoutes(new RotaPesquisaB2(
                "direct:msg02",
                "mock:msg03",
                new PesquisadorAlternativasB2(
                        clock, () -> "MSG-003"),
                repositorio,
                clock));

        context.start();

        return context;
    }

    @Test
    void devePublicarMsg03ComChaveAnalysisId()
            throws Exception {

        concluirB1();

        try (CamelContext context = criarContexto(AGORA)) {

            MockEndpoint saida = context.getEndpoint(
                    "mock:msg03", MockEndpoint.class);

            saida.expectedMessageCount(1);

            context.createProducerTemplate()
                    .sendBody("direct:msg02", msg02Json);

            saida.assertIsSatisfied();

            Exchange exchange = saida.getExchanges().get(0);

            assertEquals("ANA-001",
                    exchange.getMessage().getHeader(
                            KafkaConstants.KEY, String.class));

            JsonNode msg03 = MAPPER.readTree(
                    exchange.getMessage()
                            .getBody(String.class));

            JsonNode esperado = MAPPER.readTree(
                    Files.readString(
                            Path.of("exemplos/186-16/MSG03.json")));

            assertEquals(esperado, msg03);

            assertTrue(repositorio.jaConsumiu(
                    "COMP03", "MSG-002"));

            var analise = repositorio
                    .obterAnalise("ANA-001")
                    .orElseThrow();

            assertEquals(3, analise.ultimaSequencia());

            assertEquals("COMP03",
                    analise.ultimaEtapaConcluida());

            assertEquals(EstadoAnalise.EM_PROCESSAMENTO,
                    analise.estado());
        }
    }

    @Test
    void naoDeveRepublicarMensagemDuplicada()
            throws Exception {

        concluirB1();

        try (CamelContext context = criarContexto(AGORA)) {

            MockEndpoint saida = context.getEndpoint(
                    "mock:msg03", MockEndpoint.class);

            var produtor = context.createProducerTemplate();

            produtor.sendBody("direct:msg02", msg02Json);
            produtor.sendBody("direct:msg02", msg02Json);

            assertEquals(1, saida.getExchanges().size());

            assertEquals(3, repositorio
                    .obterAnalise("ANA-001")
                    .orElseThrow()
                    .ultimaSequencia());
        }
    }

    @Test
    void deveRejeitarMensagemExpirada()
            throws Exception {

        concluirB1();

        Instant depoisDoPrazo =
                Instant.parse("2026-11-25T12:01:01Z");

        try (CamelContext context =
                     criarContexto(depoisDoPrazo)) {

            MockEndpoint saida = context.getEndpoint(
                    "mock:msg03", MockEndpoint.class);

            context.createProducerTemplate()
                    .sendBody("direct:msg02", msg02Json);

            assertEquals(0, saida.getExchanges().size());

            assertEquals(EstadoAnalise.EXPIRADA,
                    repositorio.obterAnalise("ANA-001")
                            .orElseThrow().estado());

            assertFalse(repositorio.jaConsumiu(
                    "COMP03", "MSG-002"));

            assertEquals(1,
                    repositorio.listarOcorrenciasPendentes()
                            .size());

            assertEquals(
                    OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO,
                    repositorio.listarOcorrenciasPendentes()
                            .get(0).ocorrencia().code());
        }
    }

    @Test
    void deveAguardarDependenciaAnterior()
            throws Exception {

        // B1 ainda não terminou.

        try (CamelContext context = criarContexto(AGORA)) {

            MockEndpoint saida = context.getEndpoint(
                    "mock:msg03", MockEndpoint.class);

            var produtor = context.createProducerTemplate();

            assertThrows(CamelExecutionException.class,
                    () -> produtor.sendBody(
                            "direct:msg02", msg02Json));

            assertEquals(0, saida.getExchanges().size());

            assertFalse(repositorio.jaConsumiu(
                    "COMP03", "MSG-002"));

            concluirB1();

            // Reentrega após conclusão da dependência.
            produtor.sendBody("direct:msg02", msg02Json);

            assertEquals(1, saida.getExchanges().size());

            assertTrue(repositorio.jaConsumiu(
                    "COMP03", "MSG-002"));
        }
    }

    @Test
    void deveRegistarEnvelopeDanificado()
            throws Exception {

        concluirB1();

        try (CamelContext context = criarContexto(AGORA)) {

            MockEndpoint saida = context.getEndpoint(
                    "mock:msg03", MockEndpoint.class);

            context.createProducerTemplate()
                    .sendBody("direct:msg02", "{");

            assertEquals(0, saida.getExchanges().size());

            assertEquals(1,
                    repositorio.listarOcorrenciasPendentes()
                            .size());

            var ocorrencia = repositorio
                    .listarOcorrenciasPendentes()
                    .get(0).ocorrencia();

            assertEquals(
                    OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO,
                    ocorrencia.code());

            assertEquals("COMP03", ocorrencia.componentId());

            assertEquals(
                    ocorrencia.errorId(),
                    ocorrencia.chaveKafka());
        }
    }

    @Test
    void deveRegistarFalhaDefinitivaComPayloadInvalido()
            throws Exception {

        concluirB1();

        ObjectNode invalida =
                (ObjectNode) MAPPER.readTree(msg02Json);

        invalida.set("payload",
                MAPPER.createObjectNode());

        try (CamelContext context = criarContexto(AGORA)) {

            MockEndpoint saida = context.getEndpoint(
                    "mock:msg03", MockEndpoint.class);

            context.createProducerTemplate()
                    .sendBody(
                            "direct:msg02",
                            invalida.toString());

            assertEquals(0, saida.getExchanges().size());

            assertEquals(EstadoAnalise.FALHADA,
                    repositorio.obterAnalise("ANA-001")
                            .orElseThrow().estado());

            assertEquals(
                    OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO,
                    repositorio.listarOcorrenciasPendentes()
                            .get(0).ocorrencia().code());
        }
    }

    @Test
    void naoDeveConcluirEtapaSePublicacaoFalhar()
            throws Exception {

        concluirB1();

        Clock clock = Clock.fixed(
                AGORA, ZoneOffset.UTC);

        try (CamelContext context = new DefaultCamelContext()) {

            context.addRoutes(new RotaPesquisaB2(
                    "direct:msg02",
                    "direct:falha",
                    new PesquisadorAlternativasB2(clock,
                            () -> "MSG-003"),
                    repositorio,
                    clock));

            context.addRoutes(new RouteBuilder() {

                @Override
                public void configure() {

                    from("direct:falha")
                            .process(exchange -> {

                                throw new IllegalStateException(
                                        "Falha de publicação simulada");
                            });
                }
            });

            context.start();

            var produtor = context.createProducerTemplate();

            assertThrows(CamelExecutionException.class,
                    () -> produtor.sendBody(
                            "direct:msg02", msg02Json));

            assertFalse(repositorio.jaConsumiu(
                    "COMP03", "MSG-002"));

            assertEquals(2, repositorio
                    .obterAnalise("ANA-001")
                    .orElseThrow()
                    .ultimaSequencia());
        }
    }
}
