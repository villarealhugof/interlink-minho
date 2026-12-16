package pt.interlink.auditoria;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.camel.CamelExecutionException;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.kafka.consumer.KafkaManualCommit;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import pt.interlink.avaliacao.AvaliadorTransbordosB3;
import pt.interlink.avaliacao.RotaAvaliacaoB3;
import pt.interlink.classificacao.ClassificadorTransbordosB4;
import pt.interlink.classificacao.RotaClassificacaoB4;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class EntregaAuditoriaTest {
    @Test
    void impedeCicloDeRepublicacao() {
        assertThrows(IllegalArgumentException.class, () ->
                RotaAuditoriaRecombinacao.criarParaKafka("localhost:9092", "a", "a", "g"));
    }

    @Test
    void confirmaApenasDepoisDaPublicacaoBemSucedida() throws Exception {
        var eventos = new ArrayList<String>();
        KafkaManualCommit commit = () -> eventos.add("commit");
        try (var ctx = new DefaultCamelContext()) {
            ctx.addRoutes(new RotaAuditoriaRecombinacao("direct:entrada", "direct:destino"));
            ctx.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:destino").process(e -> {
                        assertNull(e.getMessage().getHeader(KafkaConstants.MANUAL_COMMIT));
                        if ("falha".equals(e.getMessage().getBody(String.class))) {
                            throw new IllegalStateException("Publicação indisponível");
                        }
                        eventos.add("publicada");
                    });
                }
            });
            ctx.start();
            try (var p = ctx.createProducerTemplate()) {
                assertThrows(CamelExecutionException.class, () ->
                        p.sendBodyAndHeader("direct:entrada", "falha", KafkaConstants.MANUAL_COMMIT, commit));
                assertTrue(eventos.isEmpty());
                p.sendBodyAndHeader("direct:entrada", "{}", KafkaConstants.MANUAL_COMMIT, commit);
                assertEquals(List.of("publicada", "commit"), eventos);
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TEST_BROKERS", matches = ".+")
    void b3AuditoriaB4ComDoisTopicosKafka() throws Exception {
        String brokers = System.getenv("TEST_BROKERS");
        String id = UUID.randomUUID().toString();
        String entrada = "analise.teste-auditoria-entrada";
        String saida = "analise.teste-auditoria-saida";
        var mapper = new ObjectMapper();
        var msg = (ObjectNode) mapper.readTree(Path.of("exemplos/186-16/MSG03.json").toFile());
        var agora = Instant.now();
        msg.put("analysisId", id).put("messageId", UUID.randomUUID().toString())
                .put("timestamp", agora.toString()).put("deadlineAt", agora.plusSeconds(120).toString());
        var criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        var geo = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));
        try (var ctx = new DefaultCamelContext()) {
            ctx.addRoutes(new RotaAvaliacaoB3("direct:b3", "kafka:" + entrada + "?brokers=" + brokers
                    + "&synchronous=true", new AvaliadorTransbordosB3(criterios, geo)));
            ctx.addRoutes(RotaAuditoriaRecombinacao.criarParaKafka(brokers, entrada, saida, "teste-auditoria"));
            ctx.addRoutes(new RotaClassificacaoB4("kafka:" + saida + "?brokers=" + brokers
                    + "&groupId=teste-auditoria-b4-" + id + "&autoOffsetReset=earliest",
                    "direct:resultado", new ClassificadorTransbordosB4(criterios)));
            ctx.addRoutes(new RouteBuilder() {
                public void configure() {
                    from("direct:resultado").filter(header(KafkaConstants.KEY).isEqualTo(id)).to("mock:fim");
                }
            });
            var fim = ctx.getEndpoint("mock:fim", MockEndpoint.class);
            fim.expectedMessageCount(1);
            fim.setResultWaitTime(45000);
            ctx.start();
            try (var p = ctx.createProducerTemplate()) {
                p.sendBody("direct:b3", msg.toString());
            }
            fim.assertIsSatisfied();
            var resultado = fim.getExchanges().getFirst().getMessage();
            assertNotNull(resultado.getHeader("X-Auditoria-Replica"));
            var json = mapper.readTree(resultado.getBody(String.class));
            assertEquals(id, json.path("analysisId").asText());
            assertEquals(5, json.path("sequenceNumber").asInt());
            assertEquals("VIAVEL", json.at("/payload/alternativas/1/transbordos/0/classificacao").asText());
        }
    }
}
