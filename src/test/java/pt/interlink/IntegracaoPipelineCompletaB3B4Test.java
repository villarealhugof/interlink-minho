package pt.interlink;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.avaliacao.AvaliadorRealtimeB3;
import pt.interlink.avaliacao.AvaliadorTransbordosB3;
import pt.interlink.avaliacao.RotaAvaliacaoB3;
import pt.interlink.classificacao.ClassificadorRealtimeB4;
import pt.interlink.classificacao.ClassificadorTransbordosB4;
import pt.interlink.classificacao.RotaClassificacaoB4;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.pedido.PedidoAnalise;
import pt.interlink.pedido.RotaSubmissaoPedido;
import pt.interlink.pedido.SubmissaoPedido;
import pt.interlink.persistencia.ConfiguracaoPostgres;
import pt.interlink.persistencia.EstadoAnalise;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.PersistenciaRealtimeComp06;
import pt.interlink.persistencia.ProcessadorPersistenciaComp06;
import pt.interlink.persistencia.ProtecaoBaseDados;
import pt.interlink.persistencia.RepositorioPipelineMemoria;
import pt.interlink.persistencia.RepositorioPipelinePostgres;
import pt.interlink.persistencia.ResultadoAnalisePersistido;
import pt.interlink.persistencia.ResultadoPersistenciaComp06;
import pt.interlink.persistencia.ResultadoPersistenciaComp06.DecisaoPersistencia;
import pt.interlink.persistencia.RotaPersistenciaComp06;
import pt.interlink.pesquisa.PesquisadorAlternativasB2;
import pt.interlink.pesquisa.RotaPesquisaB2;
import pt.interlink.realtime.CapturaRealtime;
import pt.interlink.realtime.LeitorGtfsRealtime;
import pt.interlink.selecao.RotaSelecaoB1;
import pt.interlink.selecao.SeletorServicosB1;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;
import pt.interlink.suporte.RepositorioOfertaGtfs;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes de integração ponta-a-ponta confirmando a ligação de B3 (COMP04) e B4 (COMP05)
 * com os restantes componentes da Pipeline B (COMP01, B1, B2 e COMP06 — tarefas 23, 24 e 25):
 * <ul>
 *   <li>Encadeamento completo Camel em memória ({@code COMP01 -> B1 -> B2 -> B3 -> B4 -> COMP06})
 *       com {@code ContratoEstadoPipeline} ativo;</li>
 *   <li>Encadeamento real sobre Apache Kafka 3.9.1 e PostgreSQL 17 ({@code B1 -> B2 -> B3 -> B4 -> COMP06})
 *       com {@code ContratoEstadoPipeline} ativo em B2, B3, B4 e COMP06 e reavaliação Realtime
 *       de outubro ({@code RT01} e {@code RT03}) persistida em PostgreSQL.</li>
 * </ul>
 */
class IntegracaoPipelineCompletaB3B4Test {

    private static final String BROKER = ProtecaoBaseDados.brokerTestes();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("Pipeline completa Camel (COMP01 -> B1 -> B2 -> B3 -> B4 -> COMP06) com ContratoEstadoPipeline")
    void pipelineCompletaCamelComContratoDeEstado() throws Exception {
        Instant t0 = Instant.parse("2026-11-25T12:00:00Z");
        Clock clock = Clock.fixed(t0.plusSeconds(5), ZoneOffset.UTC);

        RepositorioOfertaGtfs oferta = RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra.json"));
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        RepositorioGeografiaPedonal geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));

        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();

        SubmissaoPedido submissao = new SubmissaoPedido(Clock.fixed(t0, ZoneOffset.UTC));
        EnvelopeMensagem msg01 = submissao.criarMensagem(
                new PedidoAnalise("186", "16", LocalDate.of(2026, 6, 15), LocalTime.of(8, 0), LocalTime.of(9, 0), 1),
                "1.0", "TUB-2026-v1", "1.0"
        );
        repo.registarAnalisePendente(msg01, t0);
        assertEquals(EstadoAnalise.PENDENTE, repo.obterAnalise(msg01.analysisId()).orElseThrow().estado());

        SeletorServicosB1 b1 = new SeletorServicosB1(oferta, clock, () -> "MSG-002");
        PesquisadorAlternativasB2 b2 = new PesquisadorAlternativasB2(clock, () -> "MSG-003");
        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia, clock, () -> "MSG-004");
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios, clock, () -> "MSG-005");
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(repo, clock);

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaSubmissaoPedido("direct:comp01", "direct:b1"));
            context.addRoutes(new RotaSelecaoB1("direct:b1", "mock:saida-b1", b1, repo, clock));
            context.addRoutes(new RotaPesquisaB2("direct:b2", "mock:saida-b2", b2, repo, clock));
            context.addRoutes(new RotaAvaliacaoB3("direct:b3", "mock:saida-b3", b3, repo, clock));
            context.addRoutes(new RotaClassificacaoB4("direct:b4", "mock:saida-b4", b4, repo, clock));
            context.addRoutes(new RotaPersistenciaComp06("direct:comp06", "mock:comp06-fim", comp06));
            context.start();

            MockEndpoint saidaB1 = context.getEndpoint("mock:saida-b1", MockEndpoint.class);
            MockEndpoint saidaB2 = context.getEndpoint("mock:saida-b2", MockEndpoint.class);
            MockEndpoint saidaB3 = context.getEndpoint("mock:saida-b3", MockEndpoint.class);
            MockEndpoint saidaB4 = context.getEndpoint("mock:saida-b4", MockEndpoint.class);
            MockEndpoint fimComp06 = context.getEndpoint("mock:comp06-fim", MockEndpoint.class);
            saidaB1.expectedMessageCount(1);
            saidaB2.expectedMessageCount(1);
            saidaB3.expectedMessageCount(1);
            saidaB4.expectedMessageCount(1);
            fimComp06.expectedMessageCount(1);

            try (ProducerTemplate producer = context.createProducerTemplate()) {
                // 1. COMP01 -> B1 (com ContratoEstadoPipeline)
                producer.sendBody("direct:comp01", msg01);
                saidaB1.assertIsSatisfied();

                // 2. B2 -> B3 -> B4 -> COMP06 (cada etapa conclui o estado antes do consumo seguinte)
                String msg02Json = saidaB1.getExchanges().get(0).getMessage().getBody(String.class);
                producer.sendBody("direct:b2", msg02Json);
                saidaB2.assertIsSatisfied();

                String msg03Json = saidaB2.getExchanges().get(0).getMessage().getBody(String.class);
                producer.sendBody("direct:b3", msg03Json);
                saidaB3.assertIsSatisfied();

                String msg04Json = saidaB3.getExchanges().get(0).getMessage().getBody(String.class);
                producer.sendBody("direct:b4", msg04Json);
                saidaB4.assertIsSatisfied();

                String msg05Json = saidaB4.getExchanges().get(0).getMessage().getBody(String.class);
                producer.sendBody("direct:comp06", msg05Json);
                fimComp06.assertIsSatisfied();
            }

            ResultadoPersistenciaComp06 resFinal = fimComp06.getExchanges().get(0)
                    .getMessage().getBody(ResultadoPersistenciaComp06.class);
            assertEquals(DecisaoPersistencia.CONCLUIDA_PERSISTIDA, resFinal.decisao());
            assertEquals(EstadoAnalise.CONCLUIDA, repo.obterAnalise(msg01.analysisId()).orElseThrow().estado());
            assertTrue(repo.jaConsumiu("COMP03", "MSG-002"));
            assertTrue(repo.jaConsumiu("COMP04", "MSG-003"));
            assertTrue(repo.jaConsumiu("COMP05", "MSG-004"));
            assertTrue(repo.jaConsumiu("COMP06", "MSG-005"));
            assertEquals(1, repo.contarResultados(msg01.analysisId()));

            ResultadoAnalisePersistido guardado = repo.obterResultado(msg01.analysisId()).orElseThrow();
            assertEquals("08:28:12", guardado.alternativas().get(0).path("segmentos").get(0).path("horaChegada").asText());
            JsonNode tr = guardado.alternativas().get(1).path("transbordos").get(0);
            assertEquals(900, tr.path("tempoDisponivelSeg").asInt());
            assertEquals(120, tr.path("tempoMinimoSeg").asInt());
            assertEquals("VIAVEL", tr.path("classificacao").asText());
            assertFalse(tr.path("esperaProlongada").asBoolean());
        }
    }

    @Test
    @DisplayName("Kafka 3.9.1 + PostgreSQL 17: B1 -> B2 -> B3 (com estado) -> B4 (com estado) -> COMP06 + Realtime Outubro")
    void integracaoRealKafkaPostgresB1B2B3B4Comp06ERealtime() throws Exception {
        ConfiguracaoPostgres cfg = ProtecaoBaseDados.configuracaoTestes();
        ProtecaoBaseDados.exigirBaseDeTestes(cfg.jdbcUrl());
        boolean postgresUp;
        try (Connection conn = cfg.abrirLigacao()) {
            postgresUp = conn.isValid(2);
        } catch (Exception e) {
            postgresUp = false;
        }
        String[] hostPorta = BROKER.split(":", 2);
        String host = hostPorta[0];
        int porta = hostPorta.length > 1 ? Integer.parseInt(hostPorta[1]) : 9094;
        boolean kafkaUp;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, porta), 1500);
            kafkaUp = true;
        } catch (Exception e) {
            kafkaUp = false;
        }
        Assumptions.assumeTrue(postgresUp && kafkaUp,
                "Infraestrutura Docker de testes (compose.test.yaml) inativa; teste de integração ignorado.");

        RepositorioPipelinePostgres repoPg = new RepositorioPipelinePostgres(cfg);
        repoPg.inicializarEsquema();

        RepositorioOfertaGtfs ofertaJunho = RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra.json"));
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        RepositorioGeografiaPedonal geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));

        Instant agora = Instant.now();
        Clock relogio = Clock.systemUTC();

        String analysisId = "ANA-E2E-" + UUID.randomUUID();
        String msg01Id = "MSG01-" + UUID.randomUUID();

        ObjectNode msg01Node = (ObjectNode) MAPPER.readTree(Path.of("exemplos/186-16/MSG01.json").toFile());
        msg01Node.put("analysisId", analysisId);
        msg01Node.put("messageId", msg01Id);
        msg01Node.put("timestamp", agora.toString());
        msg01Node.put("deadlineAt", agora.plusSeconds(180).toString());
        EnvelopeMensagem msg01 = MensagemJson.ler(MAPPER.writeValueAsString(msg01Node));

        repoPg.registarAnalisePendente(msg01, agora);

        SeletorServicosB1 b1 = new SeletorServicosB1(ofertaJunho);
        PesquisadorAlternativasB2 b2 = new PesquisadorAlternativasB2();
        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios);
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(repoPg, relogio);

        String sufixo = UUID.randomUUID().toString().substring(0, 8);

        try (CamelContext context = new DefaultCamelContext();
             ProducerTemplate eventos = context.createProducerTemplate()) {
            var ctrlB1 = pt.interlink.persistencia.RotaEstadoComp06.emissor(EtapaPipeline.COMP02_B1, cfg, BROKER, eventos);
            var ctrlB2 = pt.interlink.persistencia.RotaEstadoComp06.emissor(EtapaPipeline.COMP03_B2, cfg, BROKER, eventos);
            var ctrlB3 = pt.interlink.persistencia.RotaEstadoComp06.emissor(EtapaPipeline.COMP04_B3, cfg, BROKER, eventos);
            var ctrlB4 = pt.interlink.persistencia.RotaEstadoComp06.emissor(EtapaPipeline.COMP05_B4, cfg, BROKER, eventos);

            context.addRoutes(RotaSubmissaoPedido.criarParaKafka(BROKER));
            context.addRoutes(new RotaSelecaoB1(
                    "kafka:" + RotaSelecaoB1.TOPICO_ENTRADA + "?brokers=" + BROKER + "&groupId=g-b1-" + sufixo
                            + "&autoOffsetReset=earliest&autoCommitEnable=false&allowManualCommit=true&breakOnFirstError=true",
                    "kafka:" + RotaSelecaoB1.TOPICO_SAIDA + "?brokers=" + BROKER + "&synchronous=true",
                    b1, ctrlB1, relogio
            ));
            context.addRoutes(new RotaPesquisaB2(
                    "kafka:" + RotaPesquisaB2.TOPICO_ENTRADA + "?brokers=" + BROKER + "&groupId=g-b2-" + sufixo
                            + "&autoOffsetReset=earliest&autoCommitEnable=false&allowManualCommit=true&breakOnFirstError=true",
                    "kafka:" + RotaPesquisaB2.TOPICO_SAIDA + "?brokers=" + BROKER + "&synchronous=true",
                    b2, ctrlB2, relogio
            ));
            context.addRoutes(RotaAvaliacaoB3.criarParaKafka(BROKER, "g-b3-" + sufixo, b3, ctrlB3, relogio));
            context.addRoutes(RotaClassificacaoB4.criarParaKafka(BROKER, "g-b4-" + sufixo, b4, ctrlB4, relogio));
            context.addRoutes(new pt.interlink.persistencia.RotaEstadoComp06(BROKER, "g-est-" + sufixo, repoPg));
            context.addRoutes(RotaPersistenciaComp06.criarParaKafka(BROKER, "g-c6-" + sufixo, null, comp06));
            context.start();

            try (ProducerTemplate producer = context.createProducerTemplate()) {
                producer.sendBody(RotaSubmissaoPedido.URI_ENTRADA, msg01);
            }

            long limite = System.currentTimeMillis() + 35_000;
            while (repoPg.contarResultados(analysisId) == 0 && System.currentTimeMillis() < limite) {
                Thread.sleep(250);
            }

            assertEquals(1, repoPg.contarResultados(analysisId),
                    "O fluxo Kafka COMP01 -> B1 -> B2 -> B3 -> B4 -> COMP06 deve persistir 1 resultado em PostgreSQL");
            assertEquals(EstadoAnalise.CONCLUIDA, repoPg.obterAnalise(analysisId).orElseThrow().estado());
            assertEquals(5, repoPg.obterAnalise(analysisId).orElseThrow().ultimaSequencia());

            ResultadoAnalisePersistido persistido = repoPg.obterResultado(analysisId).orElseThrow();
            JsonNode tr = persistido.alternativas().get(1).path("transbordos").get(0);
            assertEquals(900, tr.path("tempoDisponivelSeg").asInt());
            assertEquals("VIAVEL", tr.path("classificacao").asText());
        }

        // Incremento 2 sobre PostgreSQL 17 a partir da MSG03 gerada por B1 -> B2 para os pares reais de 2026-10-19
        RepositorioOfertaGtfs amostraOut = RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra_2026-10-19.json"));
        CapturaRealtime captura = new LeitorGtfsRealtime().ler(
                Path.of("dados/realtime/trip_updates (2).pb"),
                "REPRODUCAO_CAPTURA_REAL_2026-10-19"
        );
        AvaliadorRealtimeB3 b3Rt = new AvaliadorRealtimeB3(criterios, geografia);
        ClassificadorRealtimeB4 b4Rt = new ClassificadorRealtimeB4(criterios);
        PersistenciaRealtimeComp06 comp06Rt = new PersistenciaRealtimeComp06(repoPg);

        ObjectNode pedidoRt03 = msg01Node.deepCopy();
        pedidoRt03.put("analysisId", analysisId);
        pedidoRt03.put("messageId", "MSG01-OUT-" + UUID.randomUUID());
        pedidoRt03.put("ofertaVersion", "TUB-2026-v1-amostra-20261019");
        ObjectNode pl = (ObjectNode) pedidoRt03.path("payload");
        pl.put("origemId", "12");
        pl.put("destinoId", "15");
        pl.put("dataAnalise", "2026-10-19");
        pl.put("horaInicio", "17:30:00");
        pl.put("horaFim", "18:00:00");

        JsonNode msg03Outubro = b2.pesquisar(new SeletorServicosB1(amostraOut).selecionar(pedidoRt03));
        ObjectNode rt03Classificado = b4Rt.classificar(
                b3Rt.avaliarTransbordoDeMsg03(msg03Outubro, "85_27", "90_260", "275", amostraOut, captura)
        );
        String rtId = "RT-PG-B2-" + UUID.randomUUID();
        comp06Rt.persistir(rtId, analysisId, rt03Classificado);

        assertEquals(rt03Classificado, comp06Rt.reproduzirDocumentoEstruturado(rtId).orElseThrow());
        assertEquals(-833, comp06Rt.obter(rtId).orElseThrow().tempoPrevistoSeg());
    }
}
