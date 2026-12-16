package pt.interlink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.camel.CamelContext;
import org.apache.camel.CamelExecutionException;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.avaliacao.AvaliadorTransbordosB3;
import pt.interlink.avaliacao.RotaAvaliacaoB3;
import pt.interlink.classificacao.ClassificadorTransbordosB4;
import pt.interlink.classificacao.RotaClassificacaoB4;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.EstadoAnalise;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.RepositorioPipelineMemoria;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes das rotas Apache Camel distintas de COMP04/B3 ({@link RotaAvaliacaoB3})
 * e COMP05/B4 ({@link RotaClassificacaoB4}), tanto em modo autónomo como integradas
 * com {@link pt.interlink.persistencia.ContratoEstadoPipeline} (idempotência T02,
 * expiração T05, ordem de etapas T06 e falhas/envelopes danificados T08).
 */
class RotasCamelB3B4Test {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Instant T_B3 = Instant.parse("2026-11-25T12:00:03Z");
    private static final Instant T_B4 = Instant.parse("2026-11-25T12:00:04Z");

    private static RepositorioCriterios criterios;
    private static RepositorioGeografiaPedonal geografia;
    private static String msg01Json;
    private static String msg03Json;
    private static String msg04JsonExemplo;

    @BeforeAll
    static void prepararDados() throws Exception {
        criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));
        msg01Json = Files.readString(Path.of("exemplos/186-16/MSG01.json"));
        msg03Json = Files.readString(Path.of("exemplos/186-16/MSG03.json"));
        msg04JsonExemplo = Files.readString(Path.of("exemplos/186-16/MSG04.json"));
    }

    private static RepositorioPipelineMemoria prepararRepositorioAteB2() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        EnvelopeMensagem msg01 = MensagemJson.ler(msg01Json);
        Instant t0 = Instant.parse("2026-11-25T12:00:00Z");
        repo.registarAnalisePendente(msg01, t0);
        assertTrue(repo.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, "ANA-001", "MSG-001", t0.plusSeconds(1)));
        assertTrue(repo.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, "ANA-001", "MSG-002", t0.plusSeconds(2)));
        return repo;
    }

    @Test
    @DisplayName("Modo autónomo: as duas rotas Camel distintas processam MSG03 -> MSG04 -> MSG05 preservando analysisId como chave Kafka")
    void encadeamentoDasDuasRotasCamelComChaveKafka() throws Exception {
        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios);

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaAvaliacaoB3("direct:msg03", "mock:msg04", b3));
            context.addRoutes(new RotaClassificacaoB4("direct:msg04", "mock:msg05", b4));
            context.start();

            assertNotNull(context.getRoute(RotaAvaliacaoB3.ROUTE_ID));
            assertNotNull(context.getRoute(RotaClassificacaoB4.ROUTE_ID));

            MockEndpoint mockMsg04 = context.getEndpoint("mock:msg04", MockEndpoint.class);
            MockEndpoint mockMsg05 = context.getEndpoint("mock:msg05", MockEndpoint.class);
            mockMsg04.expectedMessageCount(1);
            mockMsg05.expectedMessageCount(1);

            ProducerTemplate producer = context.createProducerTemplate();

            producer.sendBody("direct:msg03", msg03Json);
            mockMsg04.assertIsSatisfied();

            Exchange ex04 = mockMsg04.getExchanges().get(0);
            String chaveKafka04 = ex04.getMessage().getHeader(KafkaConstants.KEY, String.class);
            String msg04Json = ex04.getMessage().getBody(String.class);
            JsonNode msg04 = MAPPER.readTree(msg04Json);

            assertEquals("ANA-001", chaveKafka04, "A chave Kafka de B3 deve ser analysisId");
            assertEquals(4, msg04.path("sequenceNumber").asInt());
            assertEquals("MSG-003", msg04.path("causationId").asText());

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

    @Test
    @DisplayName("ContratoEstadoPipeline: B3 atualiza para 'Em processamento' (seq=4) e B4 atualiza para 'A persistir' (seq=5)")
    void rotasComContratoEstadoAtualizamEstadosESequencias() throws Exception {
        RepositorioPipelineMemoria repo = prepararRepositorioAteB2();
        Clock clockB3 = Clock.fixed(T_B3, ZoneOffset.UTC);
        Clock clockB4 = Clock.fixed(T_B4, ZoneOffset.UTC);

        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia, clockB3, () -> "MSG-004");
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios, clockB4, () -> "MSG-005");

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaAvaliacaoB3("direct:msg03", "mock:msg04", b3, repo, clockB3));
            context.addRoutes(new RotaClassificacaoB4("direct:msg04", "mock:msg05", b4, repo, clockB4));
            context.start();

            MockEndpoint mockMsg04 = context.getEndpoint("mock:msg04", MockEndpoint.class);
            MockEndpoint mockMsg05 = context.getEndpoint("mock:msg05", MockEndpoint.class);
            mockMsg04.expectedMessageCount(1);
            mockMsg05.expectedMessageCount(1);

            ProducerTemplate producer = context.createProducerTemplate();

            producer.sendBody("direct:msg03", msg03Json);
            mockMsg04.assertIsSatisfied();

            assertTrue(repo.jaConsumiu("COMP04", "MSG-003"));
            assertEquals(EstadoAnalise.EM_PROCESSAMENTO, repo.obterAnalise("ANA-001").orElseThrow().estado());
            assertEquals(4, repo.obterAnalise("ANA-001").orElseThrow().ultimaSequencia());
            assertEquals("COMP04", repo.obterAnalise("ANA-001").orElseThrow().ultimaEtapaConcluida());

            String msg04Produzida = mockMsg04.getExchanges().get(0).getMessage().getBody(String.class);
            producer.sendBody("direct:msg04", msg04Produzida);
            mockMsg05.assertIsSatisfied();

            assertTrue(repo.jaConsumiu("COMP05", "MSG-004"));
            assertEquals(EstadoAnalise.A_PERSISTIR, repo.obterAnalise("ANA-001").orElseThrow().estado());
            assertEquals(5, repo.obterAnalise("ANA-001").orElseThrow().ultimaSequencia());
            assertEquals("COMP05", repo.obterAnalise("ANA-001").orElseThrow().ultimaEtapaConcluida());
        }
    }

    @Test
    @DisplayName("T02: Reentrega de MSG03 em B3 e de MSG04 em B4 é ignorada sem republicar")
    void naoRepublicaMensagensDuplicadasEmB3NemB4() throws Exception {
        RepositorioPipelineMemoria repo = prepararRepositorioAteB2();
        Clock clockB3 = Clock.fixed(T_B3, ZoneOffset.UTC);
        Clock clockB4 = Clock.fixed(T_B4, ZoneOffset.UTC);

        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia, clockB3, () -> "MSG-004");
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios, clockB4, () -> "MSG-005");

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaAvaliacaoB3("direct:msg03", "mock:msg04", b3, repo, clockB3));
            context.addRoutes(new RotaClassificacaoB4("direct:msg04", "mock:msg05", b4, repo, clockB4));
            context.start();

            MockEndpoint mockMsg04 = context.getEndpoint("mock:msg04", MockEndpoint.class);
            MockEndpoint mockMsg05 = context.getEndpoint("mock:msg05", MockEndpoint.class);
            ProducerTemplate producer = context.createProducerTemplate();

            producer.sendBody("direct:msg03", msg03Json);
            producer.sendBody("direct:msg03", msg03Json);
            assertEquals(1, mockMsg04.getExchanges().size(), "B3 não deve republicar MSG04 em duplicado");

            producer.sendBody("direct:msg04", msg04JsonExemplo);
            producer.sendBody("direct:msg04", msg04JsonExemplo);
            assertEquals(1, mockMsg05.getExchanges().size(), "B4 não deve republicar MSG05 em duplicado");
        }
    }

    @Test
    @DisplayName("T05: Prazo expirado em B3 ou B4 marca análise Expirada, não publica e regista PRAZO_EXPIRADO na outbox")
    void rejeitaMensagensExpiradasEmB3EB4() throws Exception {
        Instant aposPrazo = Instant.parse("2026-11-25T12:01:05Z");
        Clock clockExpirado = Clock.fixed(aposPrazo, ZoneOffset.UTC);

        // Caso A: Expiração em B3
        RepositorioPipelineMemoria repoB3 = prepararRepositorioAteB2();
        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaAvaliacaoB3(
                    "direct:msg03", "mock:msg04",
                    new AvaliadorTransbordosB3(criterios, geografia), repoB3, clockExpirado
            ));
            context.start();

            MockEndpoint mockMsg04 = context.getEndpoint("mock:msg04", MockEndpoint.class);
            context.createProducerTemplate().sendBody("direct:msg03", msg03Json);

            assertEquals(0, mockMsg04.getExchanges().size());
            assertEquals(EstadoAnalise.EXPIRADA, repoB3.obterAnalise("ANA-001").orElseThrow().estado());
            assertEquals(1, repoB3.listarOcorrenciasPendentes().size());
            assertEquals(OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO,
                    repoB3.listarOcorrenciasPendentes().get(0).ocorrencia().code());
            assertEquals("COMP04", repoB3.listarOcorrenciasPendentes().get(0).ocorrencia().componentId());
        }

        // Caso B: Expiração em B4
        RepositorioPipelineMemoria repoB4 = prepararRepositorioAteB2();
        assertTrue(repoB4.registarConclusaoEtapa(EtapaPipeline.COMP04_B3, "ANA-001", "MSG-003", T_B3));
        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaClassificacaoB4(
                    "direct:msg04", "mock:msg05",
                    new ClassificadorTransbordosB4(criterios), repoB4, clockExpirado
            ));
            context.start();

            MockEndpoint mockMsg05 = context.getEndpoint("mock:msg05", MockEndpoint.class);
            context.createProducerTemplate().sendBody("direct:msg04", msg04JsonExemplo);

            assertEquals(0, mockMsg05.getExchanges().size());
            assertEquals(EstadoAnalise.EXPIRADA, repoB4.obterAnalise("ANA-001").orElseThrow().estado());
            assertEquals(1, repoB4.listarOcorrenciasPendentes().size());
            assertEquals(OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO,
                    repoB4.listarOcorrenciasPendentes().get(0).ocorrencia().code());
            assertEquals("COMP05", repoB4.listarOcorrenciasPendentes().get(0).ocorrencia().componentId());
        }
    }

    @Test
    @DisplayName("T06 e T08: B3/B4 aguardam dependência anterior, tratam envelopes danificados e não concluem se a publicação falhar")
    void ordemDeEtapasEnvelopesDanificadosEFalhaDePublicacao() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        EnvelopeMensagem msg01 = MensagemJson.ler(msg01Json);
        Instant t0 = Instant.parse("2026-11-25T12:00:00Z");
        repo.registarAnalisePendente(msg01, t0);
        repo.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, "ANA-001", "MSG-001", t0.plusSeconds(1));
        // B2 ainda não concluiu -> B3 deve aguardar dependência sem marcar consumo

        Clock clockB3 = Clock.fixed(T_B3, ZoneOffset.UTC);
        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia, clockB3, () -> "MSG-004");

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaAvaliacaoB3("direct:msg03", "mock:msg04", b3, repo, clockB3));
            context.addRoutes(new RotaClassificacaoB4(
                    "direct:msg04-falha", "direct:erro-broker",
                    new ClassificadorTransbordosB4(criterios), repo, Clock.fixed(T_B4, ZoneOffset.UTC)
            ));
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:erro-broker").process(ex -> {
                        throw new IllegalStateException("Falha simulada no broker Kafka");
                    });
                }
            });
            context.start();

            MockEndpoint mockMsg04 = context.getEndpoint("mock:msg04", MockEndpoint.class);
            ProducerTemplate producer = context.createProducerTemplate();

            // 1. T06: Fora de ordem (B2 pendente) -> lança exceção para não confirmar offset
            assertThrows(CamelExecutionException.class, () -> producer.sendBody("direct:msg03", msg03Json));
            assertEquals(0, mockMsg04.getExchanges().size());
            assertFalse(repo.jaConsumiu("COMP04", "MSG-003"));

            // 2. Envelope danificado -> regista CONTRATO_INVALIDO com chave errorId sem falhar a rota
            producer.sendBody("direct:msg03", "{json-truncado");
            assertEquals(1, repo.listarOcorrenciasPendentes().size());
            var oc = repo.listarOcorrenciasPendentes().get(0).ocorrencia();
            assertEquals("COMP04", oc.componentId());
            assertEquals(OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO, oc.code());
            assertEquals(oc.errorId(), oc.chaveKafka());

            // 3. Conclui B2 -> B3 processa normalmente
            assertTrue(repo.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, "ANA-001", "MSG-002", t0.plusSeconds(2)));
            producer.sendBody("direct:msg03", msg03Json);
            assertEquals(1, mockMsg04.getExchanges().size());
            assertTrue(repo.jaConsumiu("COMP04", "MSG-003"));

            // 4. Se a publicação de B4 falhar, B4 não pode registar conclusão da etapa
            assertThrows(CamelExecutionException.class, () -> producer.sendBody("direct:msg04-falha", msg04JsonExemplo));
            assertFalse(repo.jaConsumiu("COMP05", "MSG-004"));
            assertEquals(4, repo.obterAnalise("ANA-001").orElseThrow().ultimaSequencia());
        }

        // 5. T08: Payload inválido em B4 marca a análise como Falhada e regista ocorrência
        RepositorioPipelineMemoria repoInvalido = prepararRepositorioAteB2();
        repoInvalido.registarConclusaoEtapa(EtapaPipeline.COMP04_B3, "ANA-001", "MSG-003", T_B3);
        ObjectNode msg04SemAlternativas = (ObjectNode) MAPPER.readTree(msg04JsonExemplo);
        msg04SemAlternativas.set("payload", MAPPER.createObjectNode());

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaClassificacaoB4(
                    "direct:msg04", "mock:msg05",
                    new ClassificadorTransbordosB4(criterios), repoInvalido, Clock.fixed(T_B4, ZoneOffset.UTC)
            ));
            context.start();

            context.createProducerTemplate().sendBody("direct:msg04", msg04SemAlternativas.toString());
            assertEquals(EstadoAnalise.FALHADA, repoInvalido.obterAnalise("ANA-001").orElseThrow().estado());
            assertEquals(1, repoInvalido.listarOcorrenciasPendentes().size());
        }
    }

    @Test
    @DisplayName("Serialização compacta em B3/B4 reduz payload Kafka sem alterar estrutura JSON")
    void serializacaoCompactaEmB3EB4SemQuebrasDeLinha() throws Exception {
        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios);

        String msg04Compacta = b3.avaliarJson(msg03Json);
        String msg05Compacta = b4.classificarJson(msg04Compacta);

        assertFalse(msg04Compacta.contains("\n"), "MSG04 serializada por avaliarJson deve ser JSON compacto");
        assertFalse(msg05Compacta.contains("\n"), "MSG05 serializada por classificarJson deve ser JSON compacto");
        assertEquals(4, MAPPER.readTree(msg04Compacta).path("sequenceNumber").asInt());
        assertEquals(5, MAPPER.readTree(msg05Compacta).path("sequenceNumber").asInt());
    }
}
