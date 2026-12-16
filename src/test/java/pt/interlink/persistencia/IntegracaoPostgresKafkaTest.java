package pt.interlink.persistencia;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import pt.interlink.persistencia.ResultadoPersistenciaComp06.DecisaoPersistencia;
import pt.interlink.realtime.CapturaRealtime;
import pt.interlink.realtime.LeitorGtfsRealtime;
import pt.interlink.rejeitados.ConsumidorDiagnosticoRejeitados;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.rejeitados.PublicadorRejeitados;
import pt.interlink.rejeitados.RotaDiagnosticoRejeitados;
import pt.interlink.rejeitados.RotaPublicacaoRejeitados;
import pt.interlink.suporte.PrevisaoOperacionalTransbordo;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes de integração reais contra a infraestrutura Docker isolada de testes
 * ({@code compose.test.yaml}: PostgreSQL 17 em {@code interlink_test} e Apache Kafka 3.9.1).
 *
 * <p>Protegido por {@link ProtecaoBaseDados#exigirBaseDeTestes(String)} para nunca
 * limpar ou alterar a base principal de demonstração ({@code compose.yaml}).</p>
 */
class IntegracaoPostgresKafkaTest {

    private static final String BROKER = ProtecaoBaseDados.brokerTestes();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static boolean postgresDisponivel;
    private static boolean kafkaDisponivel;
    private static ConfiguracaoPostgres configPostgres;
    private static RepositorioPipelinePostgres repoPostgres;

    @BeforeAll
    static void verificarServicosDocker() {
        configPostgres = ProtecaoBaseDados.configuracaoTestes();
        ProtecaoBaseDados.exigirBaseDeTestes(configPostgres.jdbcUrl());
        try (Connection conn = configPostgres.abrirLigacao()) {
            postgresDisponivel = conn.isValid(2);
        } catch (Exception e) {
            postgresDisponivel = false;
        }

        String[] hostPorta = BROKER.split(":", 2);
        String host = hostPorta[0];
        int porta = hostPorta.length > 1 ? Integer.parseInt(hostPorta[1]) : 9094;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, porta), 1500);
            kafkaDisponivel = true;
        } catch (Exception e) {
            kafkaDisponivel = false;
        }

        if (postgresDisponivel) {
            repoPostgres = new RepositorioPipelinePostgres(configPostgres);
            repoPostgres.inicializarEsquema();
        }
    }

    @BeforeEach
    void limparAntesDeCadaTeste() {
        Assumptions.assumeTrue(postgresDisponivel,
                "PostgreSQL de testes não acessível (" + configPostgres.jdbcUrl() + "); teste ignorado.");
        repoPostgres.limparTabelas();
    }

    @Test
    @DisplayName("PostgreSQL 17: T01 (nominal), T03 (duplicação pós-prazo) e T08 (isolamento de falha)")
    void postgresNominalDuplicacaoEIsolamento() throws Exception {
        EnvelopeMensagem msg01 = MensagemJson.ler(Files.readString(Path.of("exemplos/186-16/MSG01.json")));
        String msg05Json = Files.readString(Path.of("exemplos/186-16/MSG05.json"));
        OrigemMensagem origem = new OrigemMensagem("analise.resultados-classificados", 0, 1L);

        Instant t0 = Instant.parse("2026-11-25T12:00:00Z");
        repoPostgres.registarAnalisePendente(msg01, t0);
        assertTrue(repoPostgres.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, "ANA-001", "MSG-001", t0.plusSeconds(1)));
        assertTrue(repoPostgres.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, "ANA-001", "MSG-002", t0.plusSeconds(2)));
        assertTrue(repoPostgres.registarConclusaoEtapa(EtapaPipeline.COMP04_B3, "ANA-001", "MSG-003", t0.plusSeconds(3)));
        assertTrue(repoPostgres.registarConclusaoEtapa(EtapaPipeline.COMP05_B4, "ANA-001", "MSG-004", t0.plusSeconds(4)));
        assertEquals(EstadoAnalise.A_PERSISTIR, repoPostgres.obterAnalise("ANA-001").orElseThrow().estado());

        // Persistência nominal em transação única
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(
                repoPostgres, Clock.fixed(Instant.parse("2026-11-25T12:00:05Z"), ZoneOffset.UTC)
        );
        ResultadoPersistenciaComp06 res = comp06.processarJson(msg05Json, origem);
        assertEquals(DecisaoPersistencia.CONCLUIDA_PERSISTIDA, res.decisao());
        assertEquals(EstadoAnalise.CONCLUIDA, repoPostgres.obterAnalise("ANA-001").orElseThrow().estado());
        assertEquals(1, repoPostgres.contarResultados("ANA-001"));

        // T03: reentrega de MSG05 DEPOIS do prazo mantém 1 resultado e estado Concluída
        ProcessadorPersistenciaComp06 comp06Tardio = new ProcessadorPersistenciaComp06(
                repoPostgres, Clock.fixed(Instant.parse("2026-11-25T12:05:00Z"), ZoneOffset.UTC)
        );
        ResultadoPersistenciaComp06 repetida = comp06Tardio.processarJson(msg05Json, origem);
        assertEquals(DecisaoPersistencia.DUPLICADA_PRESERVADA, repetida.decisao());
        assertEquals(1, repoPostgres.contarResultados("ANA-001"));
        assertEquals(EstadoAnalise.CONCLUIDA, repoPostgres.obterAnalise("ANA-001").orElseThrow().estado());
        assertTrue(repoPostgres.listarOcorrenciasPendentes().isEmpty());

        // T08: falha noutra análise não afeta ANA-001
        EnvelopeMensagem msg01Outra = new EnvelopeMensagem(
                "MSG-OUTRA-01", "ANA-OUTRA", msg01.timestamp(), 1, null,
                msg01.deadlineAt(), msg01.schemaVersion(), msg01.ofertaVersion(),
                msg01.criteriosVersion(), msg01.payload()
        );
        repoPostgres.registarAnalisePendente(msg01Outra, t0);
        repoPostgres.registarFalhaDefinitiva(
                "COMP03", "ANA-OUTRA", "MSG-OUTRA-02",
                OcorrenciaRejeicao.CODIGO_FALHA_TECNICA, "Falha simulada T08",
                msg01Outra.deadlineAt(), origem, true, t0.plusSeconds(10)
        );
        assertEquals(EstadoAnalise.FALHADA, repoPostgres.obterAnalise("ANA-OUTRA").orElseThrow().estado());
        assertEquals(EstadoAnalise.CONCLUIDA, repoPostgres.obterAnalise("ANA-001").orElseThrow().estado());
        assertEquals(1, repoPostgres.contarResultados("ANA-001"));

        // T06 no PostgreSQL: guarda < 5 rejeita MSG05 enquanto análise está apenas em seq=4 (B3 concluído, B4 pendente)
        EnvelopeMensagem msg01T06 = new EnvelopeMensagem(
                "MSG-T06-01", "ANA-T06", msg01.timestamp(), 1, null,
                msg01.deadlineAt(), msg01.schemaVersion(), msg01.ofertaVersion(),
                msg01.criteriosVersion(), msg01.payload()
        );
        repoPostgres.registarAnalisePendente(msg01T06, t0);
        assertTrue(repoPostgres.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, "ANA-T06", "MSG-T06-01", t0.plusSeconds(1)));
        assertTrue(repoPostgres.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, "ANA-T06", "MSG-T06-02", t0.plusSeconds(2)));
        assertTrue(repoPostgres.registarConclusaoEtapa(EtapaPipeline.COMP04_B3, "ANA-T06", "MSG-T06-03", t0.plusSeconds(3)));

        ObjectNode msg05T06 = (ObjectNode) MAPPER.readTree(msg05Json);
        msg05T06.put("analysisId", "ANA-T06");
        msg05T06.put("messageId", "MSG-T06-05");
        ResultadoPersistenciaComp06 antesB4 = comp06.processarJson(MAPPER.writeValueAsString(msg05T06), origem);
        assertEquals(DecisaoPersistencia.FORA_DE_ORDEM_AGUARDAR, antesB4.decisao());
        assertEquals(0, repoPostgres.contarResultados("ANA-T06"));

        assertTrue(repoPostgres.registarConclusaoEtapa(EtapaPipeline.COMP05_B4, "ANA-T06", "MSG-T06-04", t0.plusSeconds(4)));
        ResultadoPersistenciaComp06 aposB4 = comp06.processarJson(MAPPER.writeValueAsString(msg05T06), origem);
        assertEquals(DecisaoPersistencia.CONCLUIDA_PERSISTIDA, aposB4.decisao());
        assertEquals(1, repoPostgres.contarResultados("ANA-T06"));
    }

    @Test
    @DisplayName("PostgreSQL 17 + Kafka 3.9.1: T05 (expiração) + Recuperação pós-reinício em analise.rejeitados + Diagnóstico idempotente")
    void postgresEKafkaExpiracaoRecuperacaoEDiagnostico() throws Exception {
        Assumptions.assumeTrue(kafkaDisponivel, "Kafka não acessível em " + BROKER + "; teste ignorado.");

        String analysisId = "ANA-EXP-" + UUID.randomUUID();
        String errorId = "ERR-EXP-" + UUID.randomUUID();
        RepositorioPipelinePostgres repoComErroFixo = new RepositorioPipelinePostgres(configPostgres, () -> errorId);

        ObjectNode msg05 = (ObjectNode) MAPPER.readTree(Files.readString(Path.of("exemplos/186-16/MSG05.json")));
        msg05.put("analysisId", analysisId);
        msg05.put("messageId", "MSG05-" + UUID.randomUUID());
        String msg05Json = MAPPER.writeValueAsString(msg05);

        Clock relogioExpirado = Clock.fixed(Instant.parse("2026-11-25T12:01:02Z"), ZoneOffset.UTC);

        // 1. COMP06 grava expiração + ocorrência pendente no PostgreSQL
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(repoComErroFixo, relogioExpirado);
        ResultadoPersistenciaComp06 res = comp06.processarJson(
                msg05Json, new OrigemMensagem("analise.resultados-classificados", 0, 42L)
        );
        assertEquals(DecisaoPersistencia.EXPIRADA_REJEITADA, res.decisao());
        assertEquals(EstadoAnalise.EXPIRADA, repoPostgres.obterAnalise(analysisId).orElseThrow().estado());
        assertEquals(0, repoPostgres.contarResultados(analysisId));
        assertEquals(1, repoPostgres.listarOcorrenciasPendentes().size());

        // 2. Interrupção simulada antes da publicação: falha mantém PENDENTE no PostgreSQL
        PublicadorRejeitados publicadorFalha = new PublicadorRejeitados(
                repoPostgres,
                (chave, payload) -> {
                    throw new RuntimeException("Interrupção simulada antes de publicar no Kafka");
                },
                relogioExpirado
        );
        assertThrows(RuntimeException.class, publicadorFalha::publicarPendentes);
        assertEquals(1, repoPostgres.listarOcorrenciasPendentes().size());

        // 3. Reinício: nova instância de RepositorioPipelinePostgres + rota timer: publica automaticamente em Kafka real
        RepositorioPipelinePostgres repoAposReinicio = new RepositorioPipelinePostgres(configPostgres);
        ConsumidorDiagnosticoRejeitados consumidor = new ConsumidorDiagnosticoRejeitados(repoAposReinicio, relogioExpirado);
        String grupoUnico = "test-diag-" + UUID.randomUUID();

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(RotaPublicacaoRejeitados.criarParaKafkaComTimer(
                    BROKER, repoAposReinicio, 200L, relogioExpirado
            ));
            context.addRoutes(RotaDiagnosticoRejeitados.criarParaKafka(BROKER, grupoUnico, "mock:diag", consumidor));
            context.start();

            // Aguardar publicação automática pela rota timer: + consumo em analise.rejeitados e commit no PostgreSQL
            long limite = System.currentTimeMillis() + 20_000;
            while ((repoAposReinicio.obterDiagnostico(errorId).isEmpty()
                    || !repoAposReinicio.listarOcorrenciasPendentes().isEmpty())
                    && System.currentTimeMillis() < limite) {
                Thread.sleep(250);
            }

            assertTrue(repoAposReinicio.listarOcorrenciasPendentes().isEmpty(),
                    "Rota timer deve publicar automaticamente a ocorrência pendente após reinício");

            // Reentregar a mesma ocorrência no consumidor para confirmar unicidade no Postgres
            OcorrenciaRejeicao mesma = repoAposReinicio.obterDiagnostico(errorId)
                    .orElseThrow(() -> new AssertionError(
                            "Ocorrência " + errorId + " não chegou a diagnostico_rejeitados via Kafka"))
                    .ocorrencia();
            assertFalse(consumidor.registar(mesma), "Segunda inserção com mesmo errorId deve ser ignorada");
        }

        assertEquals(1, repoPostgres.contarDiagnosticos(errorId));
        assertEquals(analysisId, repoPostgres.obterDiagnostico(errorId).orElseThrow().ocorrencia().analysisId());
    }

    @Test
    @DisplayName("PostgreSQL 17 + Kafka 3.9.1: Fluxo real B3 -> Kafka -> B4 -> Kafka -> COMP06 -> PostgreSQL")
    void fluxoRealCamelKafkaB3B4Comp06Postgres() throws Exception {
        Assumptions.assumeTrue(kafkaDisponivel, "Kafka não acessível em " + BROKER + "; teste ignorado.");

        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        RepositorioGeografiaPedonal geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));

        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios);
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(
                repoPostgres, Clock.fixed(Instant.parse("2026-11-25T12:00:10Z"), ZoneOffset.UTC)
        );

        String analysisId = "ANA-KFK-" + UUID.randomUUID();
        ObjectNode msg03 = (ObjectNode) MAPPER.readTree(Files.readString(Path.of("exemplos/186-16/MSG03.json")));
        msg03.put("analysisId", analysisId);
        msg03.put("messageId", "MSG03-" + UUID.randomUUID());
        String msg03Json = MAPPER.writeValueAsString(msg03);

        String sufixo = UUID.randomUUID().toString().substring(0, 8);

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaAvaliacaoB3(
                    "kafka:" + RotaAvaliacaoB3.TOPICO_ENTRADA + "?brokers=" + BROKER + "&groupId=g-b3-" + sufixo + "&autoOffsetReset=earliest",
                    "kafka:" + RotaAvaliacaoB3.TOPICO_SAIDA + "?brokers=" + BROKER,
                    b3
            ));
            context.addRoutes(new RotaClassificacaoB4(
                    "kafka:" + RotaClassificacaoB4.TOPICO_ENTRADA + "?brokers=" + BROKER + "&groupId=g-b4-" + sufixo + "&autoOffsetReset=earliest",
                    "kafka:" + RotaClassificacaoB4.TOPICO_SAIDA + "?brokers=" + BROKER,
                    b4
            ));
            context.addRoutes(RotaPersistenciaComp06.criarParaKafka(
                    BROKER, "g-comp06-" + sufixo, "mock:comp06-done", comp06
            ));
            context.start();

            try (ProducerTemplate producer = context.createProducerTemplate()) {
                producer.sendBodyAndHeader(
                        "kafka:" + RotaAvaliacaoB3.TOPICO_ENTRADA + "?brokers=" + BROKER,
                        msg03Json,
                        KafkaConstants.KEY,
                        analysisId
                );
            }

            // Esperar até o resultado aparecer no PostgreSQL (máx. 25 s)
            long limite = System.currentTimeMillis() + 25_000;
            while (repoPostgres.contarResultados(analysisId) == 0 && System.currentTimeMillis() < limite) {
                Thread.sleep(250);
            }

            assertEquals(1, repoPostgres.contarResultados(analysisId),
                    "MSG05 produzida por B3->B4 via Kafka deve ser persistida por COMP06 no PostgreSQL");
            assertEquals(EstadoAnalise.CONCLUIDA, repoPostgres.obterAnalise(analysisId).orElseThrow().estado());

            ResultadoAnalisePersistido persistido = repoPostgres.obterResultado(analysisId).orElseThrow();
            JsonNode transbordo = persistido.alternativas().get(1).path("transbordos").get(0);
            assertEquals(900, transbordo.path("tempoDisponivelSeg").asInt());
            assertEquals("VIAVEL", transbordo.path("classificacao").asText());
            assertFalse(transbordo.path("esperaProlongada").asBoolean());
        }
    }

    @Test
    @DisplayName("PostgreSQL 17: Incremento 2 (RT01, RT02 e RT03 com intervalo negativo -833 s) com reprodutibilidade integral")
    void postgresPersistenciaRealtimeIncremento2() throws Exception {
        CapturaRealtime captura = new LeitorGtfsRealtime().ler(
                Path.of("dados/realtime/trip_updates (2).pb"),
                "REPRODUCAO_CAPTURA_REAL_2026-10-19"
        );
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        RepositorioGeografiaPedonal geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));
        AvaliadorRealtimeB3 b3Rt = new AvaliadorRealtimeB3(criterios, geografia);
        ClassificadorRealtimeB4 b4Rt = new ClassificadorRealtimeB4(criterios);
        PersistenciaRealtimeComp06 comp06Rt = new PersistenciaRealtimeComp06(repoPostgres);

        // RT01: previsões disponíveis (19_79 -> 87_534)
        ObjectNode rt01 = b4Rt.classificar(b3Rt.avaliar(new PrevisaoOperacionalTransbordo(
                "275", "275", "19_79", "87_534", "2026-10-19",
                "17:29:18", "17:37:50", "17:30:09", "17:40:13",
                false, "TUB-2026-v1", "1.0", captura.instanteCaptura().toString(), captura.origemCaptura()
        )));
        comp06Rt.persistir("PG-RT01", "ANA-RT-PG", rt01);

        // RT02: previsão em falta (preserva análise planeada)
        ObjectNode rt02 = b4Rt.classificar(b3Rt.avaliar(new PrevisaoOperacionalTransbordo(
                "275", "275", "19_79", "87_534", "2026-10-19",
                "17:29:18", "17:37:50", "17:30:09", null,
                false, "TUB-2026-v1", "1.0", captura.instanteCaptura().toString(), "CENARIO_SINTETICO_PREVISAO_EM_FALTA"
        )));
        comp06Rt.persistir("PG-RT02", "ANA-RT-PG", rt02);

        // RT03: intervalo negativo (-833 s, perda de ligação em 85_27 -> 90_260)
        ObjectNode rt03 = b4Rt.classificar(b3Rt.avaliar(new PrevisaoOperacionalTransbordo(
                "275", "275", "85_27", "90_260", "2026-10-19",
                "17:35:42", "17:39:09", "18:00:26", "17:46:33",
                false, "TUB-2026-v1", "1.0", captura.instanteCaptura().toString(), captura.origemCaptura()
        )));
        comp06Rt.persistir("PG-RT03", "ANA-RT-PG", rt03);

        // Verificar leitura e reprodutibilidade integral a partir do PostgreSQL
        assertEquals(3, comp06Rt.listarPorAnalise("ANA-RT-PG").size());
        assertEquals(rt01, comp06Rt.reproduzirDocumentoEstruturado("PG-RT01").orElseThrow());
        assertEquals(rt02, comp06Rt.reproduzirDocumentoEstruturado("PG-RT02").orElseThrow());
        assertEquals(rt03, comp06Rt.reproduzirDocumentoEstruturado("PG-RT03").orElseThrow());

        ResultadoRealtimePersistido rt03Db = comp06Rt.obter("PG-RT03").orElseThrow();
        assertEquals(-833, rt03Db.tempoPrevistoSeg());
        assertEquals("INVIAVEL", rt03Db.classificacaoPrevista());
        assertEquals(Instant.parse("2026-10-19T16:27:08Z"), rt03Db.instanteCaptura());
    }
}
