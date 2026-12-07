package pt.interlink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.avaliacao.AvaliadorTransbordosB3;
import pt.interlink.avaliacao.RotaAvaliacaoB3;
import pt.interlink.classificacao.ClassificadorTransbordosB4;
import pt.interlink.classificacao.RotaClassificacaoB4;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Testes das rotas Apache Camel distintas de COMP04/B3 ({@link RotaAvaliacaoB3})
 * e COMP05/B4 ({@link RotaClassificacaoB4}) em memória (sem precisar de broker Kafka ativo).
 */
class RotasCamelB3B4Test {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("As duas rotas Camel distintas processam MSG03 -> MSG04 -> MSG05 preservando analysisId como chave Kafka")
    void encadeamentoDasDuasRotasCamelComChaveKafka() throws Exception {
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        RepositorioGeografiaPedonal geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));

        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios);

        try (CamelContext context = new DefaultCamelContext()) {
            // Rota 1 (COMP04 / B3): simula analise.alternativas-candidatas -> analise.transbordos-avaliados
            context.addRoutes(new RotaAvaliacaoB3("direct:msg03", "mock:msg04", b3));
            // Rota 2 (COMP05 / B4): simula analise.transbordos-avaliados -> analise.resultados-classificados
            context.addRoutes(new RotaClassificacaoB4("direct:msg04", "mock:msg05", b4));

            context.start();

            // Confirma que existem duas rotas distintas registadas no CamelContext
            assertNotNull(context.getRoute(RotaAvaliacaoB3.ROUTE_ID));
            assertNotNull(context.getRoute(RotaClassificacaoB4.ROUTE_ID));

            MockEndpoint mockMsg04 = context.getEndpoint("mock:msg04", MockEndpoint.class);
            MockEndpoint mockMsg05 = context.getEndpoint("mock:msg05", MockEndpoint.class);
            mockMsg04.expectedMessageCount(1);
            mockMsg05.expectedMessageCount(1);

            String msg03Json = java.nio.file.Files.readString(Path.of("exemplos/186-16/MSG03.json"));
            ProducerTemplate producer = context.createProducerTemplate();

            // 1. Envia MSG03 para a rota de B3
            producer.sendBody("direct:msg03", msg03Json);
            mockMsg04.assertIsSatisfied();

            Exchange ex04 = mockMsg04.getExchanges().get(0);
            String chaveKafka04 = ex04.getMessage().getHeader(KafkaConstants.KEY, String.class);
            String msg04Json = ex04.getMessage().getBody(String.class);
            JsonNode msg04 = MAPPER.readTree(msg04Json);

            assertEquals("ANA-001", chaveKafka04, "A chave Kafka de B3 deve ser analysisId");
            assertEquals(4, msg04.path("sequenceNumber").asInt());
            assertEquals("MSG-003", msg04.path("causationId").asText());

            // 2. Passa a MSG04 real produzida por B3 para a rota independente de B4
            producer.sendBody("direct:msg04", msg04Json);
            mockMsg05.assertIsSatisfied();

            Exchange ex05 = mockMsg05.getExchanges().get(0);
            String chaveKafka05 = ex05.getMessage().getHeader(KafkaConstants.KEY, String.class);
            JsonNode msg05 = MAPPER.readTree(ex05.getMessage().getBody(String.class));

            assertEquals("ANA-001", chaveKafka05, "A chave Kafka de B4 deve ser analysisId");
            assertEquals(5, msg05.path("sequenceNumber").asInt());
            assertEquals(msg04.path("messageId").asText(), msg05.path("causationId").asText());
            assertNotEquals(msg04.path("messageId").asText(), msg05.path("messageId").asText());

            JsonNode tr = msg05.path("payload").path("alternativas").get(1).path("transbordos").get(0);
            assertEquals("VIAVEL", tr.path("classificacao").asText());
            assertFalse(tr.path("esperaProlongada").asBoolean());
        }
    }
}
