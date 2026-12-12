package pt.interlink.pesquisa;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import pt.interlink.avaliacao.AvaliadorTransbordosB3;
import pt.interlink.avaliacao.RotaAvaliacaoB3;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.RepositorioPipelineMemoria;
import pt.interlink.selecao.RotaSelecaoB1;
import pt.interlink.selecao.SeletorServicosB1;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;
import pt.interlink.suporte.RepositorioOfertaGtfs;

class IntegracaoB1B2B3Test {

    private static final ObjectMapper MAPPER =
            new ObjectMapper();

    @Test
    void deveIntegrarB1B2EB3ComOfertaReal()
            throws Exception {

        Instant agora =
                Instant.parse("2026-11-25T12:00:02Z");

        Clock clock = Clock.fixed(
                agora, ZoneOffset.UTC);

        var oferta =
                RepositorioOfertaGtfs.carregarDeAmostra(
                        Path.of("dados/amostra.json"));

        var criterios =
                RepositorioCriterios.carregarDeFicheiro(
                        Path.of("dados/criterios.json"));

        var geografia =
                RepositorioGeografiaPedonal.carregarDeFicheiro(
                        Path.of("dados/geografia_pedonal.json"));

        var repositorio =
                new RepositorioPipelineMemoria();

        String msg01Json = Files.readString(
                Path.of("exemplos/186-16/MSG01.json"));

        var msg01 = MensagemJson.ler(msg01Json);

        repositorio.registarAnalisePendente(
                msg01, agora);

        var b1 = new SeletorServicosB1(
                oferta, clock, () -> "MSG-002");

        var b2 = new PesquisadorAlternativasB2(
                clock, () -> "MSG-003");

        var b3 = new AvaliadorTransbordosB3(
                criterios, geografia);

        try (CamelContext context =
                     new DefaultCamelContext()) {

            context.addRoutes(new RotaSelecaoB1(
                    "direct:msg01",
                    "mock:msg02",
                    b1));

            context.addRoutes(new RotaPesquisaB2(
                    "direct:msg02",
                    "mock:msg03",
                    b2,
                    repositorio,
                    clock));

            context.addRoutes(new RotaAvaliacaoB3(
                    "direct:msg03",
                    "mock:msg04",
                    b3));

            context.start();

            var produtor = context.createProducerTemplate();

            MockEndpoint saidaB1 = context.getEndpoint(
                    "mock:msg02", MockEndpoint.class);

            MockEndpoint saidaB2 = context.getEndpoint(
                    "mock:msg03", MockEndpoint.class);

            MockEndpoint saidaB3 = context.getEndpoint(
                    "mock:msg04", MockEndpoint.class);

            saidaB1.expectedMessageCount(1);
            saidaB2.expectedMessageCount(1);
            saidaB3.expectedMessageCount(1);

            // 1. Executar B1 com os dados reais da amostra.
            produtor.sendBody("direct:msg01", msg01Json);

            saidaB1.assertIsSatisfied();

            Exchange ex02 = saidaB1.getExchanges().get(0);

            String msg02Json = ex02.getMessage()
                    .getBody(String.class);

            JsonNode msg02 = MAPPER.readTree(msg02Json);

            assertEquals(2,
                    msg02.path("sequenceNumber").asInt());

            assertEquals("ANA-001",
                    ex02.getMessage().getHeader(
                            KafkaConstants.KEY, String.class));

            // A rota atual de B1 ainda não regista
            // automaticamente a conclusão da etapa.
            assertTrue(repositorio.registarConclusaoEtapa(
                    EtapaPipeline.COMP02_B1,
                    msg01.analysisId(),
                    msg01.messageId(),
                    agora));

            // 2. Entregar ao B2 a MSG02 produzida por B1.
            produtor.sendBody("direct:msg02", msg02Json);

            saidaB2.assertIsSatisfied();

            Exchange ex03 = saidaB2.getExchanges().get(0);

            String msg03Json = ex03.getMessage()
                    .getBody(String.class);

            JsonNode msg03 = MAPPER.readTree(msg03Json);

            assertEquals(3,
                    msg03.path("sequenceNumber").asInt());

            assertEquals(
                    msg02.path("messageId").asText(),
                    msg03.path("causationId").asText());

            assertEquals("ANA-001",
                    ex03.getMessage().getHeader(
                            KafkaConstants.KEY, String.class));

            assertEquals(3, repositorio
                    .obterAnalise("ANA-001")
                    .orElseThrow().ultimaSequencia());

            // 3. Entregar ao B3 a MSG03 produzida por B2.
            produtor.sendBody("direct:msg03", msg03Json);

            saidaB3.assertIsSatisfied();

            Exchange ex04 = saidaB3.getExchanges().get(0);

            JsonNode msg04 = MAPPER.readTree(
                    ex04.getMessage().getBody(String.class));

            assertEquals(4,
                    msg04.path("sequenceNumber").asInt());

            assertEquals(
                    msg03.path("messageId").asText(),
                    msg04.path("causationId").asText());

            assertEquals("ANA-001",
                    ex04.getMessage().getHeader(
                            KafkaConstants.KEY, String.class));

            boolean encontrouDireta = false;
            boolean encontrouTransbordo275 = false;

            JsonNode alternativas =
                    msg04.at("/payload/alternativas");

            for (JsonNode alternativa : alternativas) {

                JsonNode segmentos =
                        alternativa.path("segmentos");

                JsonNode transbordos =
                        alternativa.path("transbordos");

                if (segmentos.size() == 1
                        && "14_1".equals(segmentos.get(0)
                        .path("tripId").asText())) {

                    encontrouDireta = true;
                }

                for (JsonNode transbordo : transbordos) {

                    if ("275".equals(transbordo
                            .path("paragemChegadaId").asText())
                            && "14_1".equals(transbordo
                            .path("tripChegadaId").asText())
                            && "96_5".equals(transbordo
                            .path("tripPartidaId").asText())) {

                        encontrouTransbordo275 = true;

                        assertEquals(900, transbordo
                                .path("tempoDisponivelSeg")
                                .asInt());

                        assertEquals(120, transbordo
                                .path("tempoMinimoSeg")
                                .asInt());

                        assertTrue(transbordo
                                .path("percursoVerificavel")
                                .asBoolean());
                    }
                }
            }

            assertTrue(encontrouDireta);
            assertTrue(encontrouTransbordo275);

            System.out.println(
                    "Integracao B1 -> B2 -> B3 validada.");

            System.out.println(
                    "Alternativas encontradas: "
                            + alternativas.size());
        }
    }
}
