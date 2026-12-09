package pt.interlink.selecao;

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
import pt.interlink.suporte.RepositorioOfertaGtfs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Teste da rota Apache Camel de COMP02/B1 ({@link RotaSelecaoB1}) em memória,
 * sem precisar de broker Kafka ativo (mesmo padrão de {@code RotasCamelB3B4Test}).
 */
class RotaSelecaoB1Test {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("A rota de B1 processa MSG01 -> MSG02 e publica com analysisId como chave Kafka")
    void rotaPublicaMsg02ComChaveAnalysisId() throws Exception {
        RepositorioOfertaGtfs amostra = RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra.json"));
        SeletorServicosB1 b1 = new SeletorServicosB1(amostra);

        try (CamelContext context = new DefaultCamelContext()) {
            // Simula analise.pedido -> analise.servicos-ativos
            context.addRoutes(new RotaSelecaoB1("direct:msg01", "mock:msg02", b1));
            context.start();

            assertNotNull(context.getRoute(RotaSelecaoB1.ROUTE_ID));

            MockEndpoint mockMsg02 = context.getEndpoint("mock:msg02", MockEndpoint.class);
            mockMsg02.expectedMessageCount(1);

            String msg01Json = Files.readString(Path.of("exemplos/186-16/MSG01.json"));
            ProducerTemplate producer = context.createProducerTemplate();
            producer.sendBody("direct:msg01", msg01Json);

            mockMsg02.assertIsSatisfied();

            Exchange ex02 = mockMsg02.getExchanges().get(0);
            String chaveKafka = ex02.getMessage().getHeader(KafkaConstants.KEY, String.class);
            JsonNode msg02 = MAPPER.readTree(ex02.getMessage().getBody(String.class));

            assertEquals("ANA-001", chaveKafka, "A chave Kafka de B1 deve ser analysisId");
            assertEquals("ANA-001", msg02.path("analysisId").asText());
            assertEquals(2, msg02.path("sequenceNumber").asInt());
            assertEquals("MSG-001", msg02.path("causationId").asText());

            List<String> tripIds = new ArrayList<>();
            msg02.path("payload").path("servicosAtivos").forEach(v -> tripIds.add(v.path("tripId").asText()));
            assertEquals(List.of("14_1", "96_5"), tripIds);
        }
    }
}