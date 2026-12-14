package pt.interlink.selecao;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.camel.CamelContext;
import org.apache.camel.CamelExecutionException;
import org.apache.camel.Exchange;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.EstadoAnalise;
import pt.interlink.persistencia.RepositorioPipelineMemoria;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.suporte.RepositorioOfertaGtfs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tarefa 10: rota de COMP02/B1 integrada no {@code ContratoEstadoPipeline}
 * (mesmos cenários de {@code RotaPesquisaB2Test}, aplicados a B1).
 */
class RotaSelecaoB1EstadoTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Instant AGORA = Instant.parse("2026-11-25T12:00:01Z");

    private RepositorioPipelineMemoria repositorio;
    private RepositorioOfertaGtfs amostra;
    private EnvelopeMensagem msg01;
    private String msg01Json;

    @BeforeEach
    void preparar() throws Exception {
        repositorio = new RepositorioPipelineMemoria();
        amostra = RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra.json"));
        msg01Json = Files.readString(Path.of("exemplos/186-16/MSG01.json"));
        msg01 = MensagemJson.ler(msg01Json);
    }

    /** Simula COMP01: regista a análise no estado Pendente. */
    private void registarPedido() {
        repositorio.registarAnalisePendente(msg01, AGORA);
    }

    private CamelContext criarContexto(Instant instante, String uriSaida) throws Exception {
        Clock clock = Clock.fixed(instante, ZoneOffset.UTC);
        CamelContext context = new DefaultCamelContext();
        context.addRoutes(new RotaSelecaoB1(
                "direct:msg01",
                uriSaida,
                new SeletorServicosB1(amostra, clock, () -> "MSG-002"),
                repositorio,
                clock));
        return context;
    }

    @Test
    @DisplayName("Publica MSG02 com chave analysisId e regista a conclusão de COMP02")
    void publicaERegistaConclusao() throws Exception {
        registarPedido();

        try (CamelContext context = criarContexto(AGORA, "mock:msg02")) {
            context.start();
            MockEndpoint saida = context.getEndpoint("mock:msg02", MockEndpoint.class);
            saida.expectedMessageCount(1);

            context.createProducerTemplate().sendBody("direct:msg01", msg01Json);

            saida.assertIsSatisfied();
            Exchange exchange = saida.getExchanges().get(0);
            assertEquals("ANA-001", exchange.getMessage().getHeader(KafkaConstants.KEY, String.class));
            assertEquals(2, MAPPER.readTree(exchange.getMessage().getBody(String.class))
                    .path("sequenceNumber").asInt());

            assertTrue(repositorio.jaConsumiu("COMP02", "MSG-001"));
            var analise = repositorio.obterAnalise("ANA-001").orElseThrow();
            assertEquals(2, analise.ultimaSequencia());
            assertEquals("COMP02", analise.ultimaEtapaConcluida());
            assertEquals(EstadoAnalise.EM_PROCESSAMENTO, analise.estado());
        }
    }

    @Test
    @DisplayName("Não republica a MSG02 quando a MSG01 é reentregue")
    void naoRepublicaDuplicado() throws Exception {
        registarPedido();

        try (CamelContext context = criarContexto(AGORA, "mock:msg02")) {
            context.start();
            MockEndpoint saida = context.getEndpoint("mock:msg02", MockEndpoint.class);
            var produtor = context.createProducerTemplate();

            produtor.sendBody("direct:msg01", msg01Json);
            produtor.sendBody("direct:msg01", msg01Json);

            assertEquals(1, saida.getExchanges().size());
            assertEquals(2, repositorio.obterAnalise("ANA-001").orElseThrow().ultimaSequencia());
        }
    }

    @Test
    @DisplayName("Rejeita MSG01 depois do deadlineAt: análise Expirada e PRAZO_EXPIRADO pendente")
    void rejeitaExpirada() throws Exception {
        registarPedido();
        Instant depoisDoPrazo = Instant.parse("2026-11-25T12:01:01Z");

        try (CamelContext context = criarContexto(depoisDoPrazo, "mock:msg02")) {
            context.start();
            MockEndpoint saida = context.getEndpoint("mock:msg02", MockEndpoint.class);

            context.createProducerTemplate().sendBody("direct:msg01", msg01Json);

            assertEquals(0, saida.getExchanges().size());
            assertEquals(EstadoAnalise.EXPIRADA, repositorio.obterAnalise("ANA-001").orElseThrow().estado());
            assertFalse(repositorio.jaConsumiu("COMP02", "MSG-001"));
            assertEquals(OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO,
                    repositorio.listarOcorrenciasPendentes().get(0).ocorrencia().code());
        }
    }

    @Test
    @DisplayName("Sem a análise registada por COMP01 não confirma o consumo; processa na reentrega")
    void aguardaRegistoDaAnalise() throws Exception {
        try (CamelContext context = criarContexto(AGORA, "mock:msg02")) {
            context.start();
            MockEndpoint saida = context.getEndpoint("mock:msg02", MockEndpoint.class);
            var produtor = context.createProducerTemplate();

            assertThrows(CamelExecutionException.class, () -> produtor.sendBody("direct:msg01", msg01Json));
            assertEquals(0, saida.getExchanges().size());
            assertFalse(repositorio.jaConsumiu("COMP02", "MSG-001"));

            registarPedido();
            produtor.sendBody("direct:msg01", msg01Json);

            assertEquals(1, saida.getExchanges().size());
            assertTrue(repositorio.jaConsumiu("COMP02", "MSG-001"));
        }
    }

    @Test
    @DisplayName("Envelope ilegível é registado como CONTRATO_INVALIDO sem publicar")
    void registaEnvelopeDanificado() throws Exception {
        try (CamelContext context = criarContexto(AGORA, "mock:msg02")) {
            context.start();
            MockEndpoint saida = context.getEndpoint("mock:msg02", MockEndpoint.class);

            context.createProducerTemplate().sendBody("direct:msg01", "{");

            assertEquals(0, saida.getExchanges().size());
            var ocorrencia = repositorio.listarOcorrenciasPendentes().get(0).ocorrencia();
            assertEquals(OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO, ocorrencia.code());
            assertEquals("COMP02", ocorrencia.componentId());
        }
    }

    @Test
    @DisplayName("ofertaVersion diferente da carregada: falha definitiva, análise Falhada")
    void falhaDefinitivaComVersaoDiferente() throws Exception {
        registarPedido();
        ObjectNode outraVersao = (ObjectNode) MAPPER.readTree(msg01Json);
        outraVersao.put("ofertaVersion", "TUB-2026-v2");

        try (CamelContext context = criarContexto(AGORA, "mock:msg02")) {
            context.start();
            MockEndpoint saida = context.getEndpoint("mock:msg02", MockEndpoint.class);

            context.createProducerTemplate().sendBody("direct:msg01", outraVersao.toString());

            assertEquals(0, saida.getExchanges().size());
            assertEquals(EstadoAnalise.FALHADA, repositorio.obterAnalise("ANA-001").orElseThrow().estado());
            assertEquals(OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO,
                    repositorio.listarOcorrenciasPendentes().get(0).ocorrencia().code());
        }
    }

    @Test
    @DisplayName("Se a publicação da MSG02 falhar, COMP02 não fica registado como concluído")
    void naoConcluiSePublicacaoFalhar() throws Exception {
        registarPedido();

        try (CamelContext context = criarContexto(AGORA, "direct:falha")) {
            context.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:falha").process(exchange -> {
                        throw new IllegalStateException("Falha de publicação simulada");
                    });
                }
            });
            context.start();

            var produtor = context.createProducerTemplate();
            assertThrows(CamelExecutionException.class, () -> produtor.sendBody("direct:msg01", msg01Json));

            assertFalse(repositorio.jaConsumiu("COMP02", "MSG-001"));
            assertEquals(1, repositorio.obterAnalise("ANA-001").orElseThrow().ultimaSequencia());
        }
    }
}