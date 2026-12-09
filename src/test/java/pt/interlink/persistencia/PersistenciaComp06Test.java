package pt.interlink.persistencia;

import org.apache.camel.CamelContext;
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
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.ResultadoPersistenciaComp06.DecisaoPersistencia;
import pt.interlink.rejeitados.OcorrenciaPendente;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes unitários de COMP06 ({@link ProcessadorPersistenciaComp06} e {@link RotaPersistenciaComp06})
 * cobrindo persistência nominal de {@code exemplos/186-16/MSG05.json}, duplicação após conclusão (T03),
 * expiração em {@code A persistir} (T05), envelope danificado e encadeamento Camel {@code B3 -> B4 -> COMP06}.
 */
class PersistenciaComp06Test {

    private static final OrigemMensagem ORIGEM_EXEMPLO =
            new OrigemMensagem("analise.resultados-classificados", 0, 42L);

    @Test
    @DisplayName("Caso nominal MSG05.json: grava resultado único, consumo e estado Concluída em transação única")
    void casoNominalPersisteResultadoEConcluiAnalise() throws Exception {
        String msg05Json = Files.readString(Path.of("exemplos/186-16/MSG05.json"));
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        Clock relogioValido = Clock.fixed(Instant.parse("2026-11-25T12:00:05Z"), ZoneOffset.UTC);

        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(repo, relogioValido);
        ResultadoPersistenciaComp06 res = comp06.processarJson(msg05Json, ORIGEM_EXEMPLO);

        assertEquals(DecisaoPersistencia.CONCLUIDA_PERSISTIDA, res.decisao());
        assertEquals("ANA-001", res.analysisId());
        assertEquals(EstadoAnalise.CONCLUIDA, res.estadoFinal());
        assertNull(res.ocorrencia());

        assertEquals(1, repo.contarResultados("ANA-001"));
        assertTrue(repo.jaConsumiu("COMP06", "MSG-005"));
        assertTrue(repo.listarOcorrenciasPendentes().isEmpty());

        ResultadoAnalisePersistido guardado = repo.obterResultado("ANA-001").orElseThrow();
        assertEquals("TUB-2026-v1", guardado.ofertaVersion());
        assertEquals("1.0", guardado.criteriosVersion());
        assertEquals("08:28:12", guardado.alternativas().get(0).path("segmentos").get(0).path("horaChegada").asText());
        assertEquals("08:46:00", guardado.alternativas().get(1).path("segmentos").get(1).path("horaChegada").asText());
        assertEquals("VIAVEL", guardado.alternativas().get(1).path("transbordos").get(0).path("classificacao").asText());
    }

    @Test
    @DisplayName("T03: MSG05 repetida após conclusão preserva o resultado e o estado Concluída mesmo após deadlineAt")
    void t03Msg05RepetidaAposConclusaoPreservaResultadoMesmoDepoisDoPrazo() throws Exception {
        String msg05Json = Files.readString(Path.of("exemplos/186-16/MSG05.json"));
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();

        // 1. Primeira entrega dentro do prazo (12:00:05Z <= 12:01:00Z)
        ProcessadorPersistenciaComp06 dentroPrazo = new ProcessadorPersistenciaComp06(
                repo, Clock.fixed(Instant.parse("2026-11-25T12:00:05Z"), ZoneOffset.UTC)
        );
        assertEquals(DecisaoPersistencia.CONCLUIDA_PERSISTIDA, dentroPrazo.processarJson(msg05Json, ORIGEM_EXEMPLO).decisao());

        // 2. Reentrega exatamente igual DEPOIS de deadlineAt (12:01:30Z > 12:01:00Z)
        ProcessadorPersistenciaComp06 aposPrazo = new ProcessadorPersistenciaComp06(
                repo, Clock.fixed(Instant.parse("2026-11-25T12:01:30Z"), ZoneOffset.UTC)
        );
        ResultadoPersistenciaComp06 repetida = aposPrazo.processarJson(msg05Json, ORIGEM_EXEMPLO);

        assertEquals(DecisaoPersistencia.DUPLICADA_PRESERVADA, repetida.decisao());
        assertEquals(EstadoAnalise.CONCLUIDA, repetida.estadoFinal());
        assertEquals(EstadoAnalise.CONCLUIDA, repo.obterAnalise("ANA-001").orElseThrow().estado());
        assertEquals(1, repo.contarResultados("ANA-001"));
        assertTrue(repo.listarOcorrenciasPendentes().isEmpty(), "Duplicação após conclusão não deve gerar rejeição");
    }

    @Test
    @DisplayName("T05: Prazo expirado em 'A persistir' marca Expirada, grava 0 resultados e cria ocorrência PRAZO_EXPIRADO")
    void t05PrazoExpiradoEmAPersistirGeraOcorrenciaPendenteESemResultados() throws Exception {
        String msg05Json = Files.readString(Path.of("exemplos/186-16/MSG05.json"));
        EnvelopeMensagem msg01 = MensagemJson.ler(Files.readString(Path.of("exemplos/186-16/MSG01.json")));
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria(() -> "ERR-001");

        // Colocar análise explicitamente no estado 'A persistir' (fim de B4)
        Instant t0 = Instant.parse("2026-11-25T12:00:00Z");
        repo.registarAnalisePendente(msg01, t0);
        repo.registarConclusaoEtapa(EtapaPipeline.COMP02_B1, "ANA-001", "MSG-001", t0.plusSeconds(1));
        repo.registarConclusaoEtapa(EtapaPipeline.COMP03_B2, "ANA-001", "MSG-002", t0.plusSeconds(2));
        repo.registarConclusaoEtapa(EtapaPipeline.COMP04_B3, "ANA-001", "MSG-003", t0.plusSeconds(3));
        repo.registarConclusaoEtapa(EtapaPipeline.COMP05_B4, "ANA-001", "MSG-004", t0.plusSeconds(4));
        assertEquals(EstadoAnalise.A_PERSISTIR, repo.obterAnalise("ANA-001").orElseThrow().estado());

        // COMP06 recebe MSG-005 às 12:01:02Z (2 segundos após deadlineAt = 12:01:00Z, secção 5.3 M3)
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(
                repo, Clock.fixed(Instant.parse("2026-11-25T12:01:02Z"), ZoneOffset.UTC)
        );
        ResultadoPersistenciaComp06 res = comp06.processarJson(msg05Json, ORIGEM_EXEMPLO);

        assertEquals(DecisaoPersistencia.EXPIRADA_REJEITADA, res.decisao());
        assertEquals(EstadoAnalise.EXPIRADA, repo.obterAnalise("ANA-001").orElseThrow().estado());
        assertEquals(0, repo.contarResultados("ANA-001"), "Expiração tem de impedir gravação do resultado");

        assertEquals(1, repo.listarOcorrenciasPendentes().size());
        OcorrenciaPendente pendente = repo.listarOcorrenciasPendentes().getFirst();
        OcorrenciaRejeicao oc = pendente.ocorrencia();
        assertEquals("ERR-001", oc.errorId());
        assertEquals("ANA-001", oc.analysisId());
        assertEquals("MSG-005", oc.messageId());
        assertEquals("COMP06", oc.componentId());
        assertEquals(OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO, oc.code());
        assertEquals(Instant.parse("2026-11-25T12:01:00Z"), oc.deadlineAt());
        assertEquals("ANA-001", pendente.chaveKafka());
        assertEquals(42L, oc.source().offset());
    }

    @Test
    @DisplayName("Envelope danificado em COMP06 regista ocorrência pendente com chave Kafka igual a errorId")
    void envelopeDanificadoUsaErrorIdComoChaveKafka() {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria(() -> "ERR-DANIFICADO-01");
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(
                repo, Clock.fixed(Instant.parse("2026-11-25T12:00:10Z"), ZoneOffset.UTC)
        );

        ResultadoPersistenciaComp06 res = comp06.processarJson("{json-invalido", ORIGEM_EXEMPLO);

        assertEquals(DecisaoPersistencia.ENVELOPE_DANIFICADO_REJEITADO, res.decisao());
        assertNull(res.analysisId());
        assertEquals(1, repo.listarOcorrenciasPendentes().size());

        OcorrenciaPendente pendente = repo.listarOcorrenciasPendentes().getFirst();
        assertEquals("ERR-DANIFICADO-01", pendente.chaveKafka());
        assertNull(pendente.ocorrencia().analysisId());
        assertNull(pendente.ocorrencia().messageId());
        assertNull(pendente.ocorrencia().deadlineAt());
        assertEquals(OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO, pendente.ocorrencia().code());
    }

    @Test
    @DisplayName("Encadeamento Camel B3 -> B4 -> COMP06 persiste a MSG05 real produzida pelas rotas do Hugo")
    void encadeamentoCamelB3B4Comp06() throws Exception {
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        RepositorioGeografiaPedonal geografia = RepositorioGeografiaPedonal.carregarDeFicheiro(Path.of("dados/geografia_pedonal.json"));

        AvaliadorTransbordosB3 b3 = new AvaliadorTransbordosB3(criterios, geografia);
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios);

        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(
                repo, Clock.fixed(Instant.parse("2026-11-25T12:00:10Z"), ZoneOffset.UTC)
        );

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaAvaliacaoB3("direct:msg03", "direct:msg04", b3));
            context.addRoutes(new RotaClassificacaoB4("direct:msg04", "direct:msg05", b4));
            context.addRoutes(new RotaPersistenciaComp06("direct:msg05", "mock:confirmacao", comp06));
            context.start();

            assertNotNull(context.getRoute(RotaPersistenciaComp06.ROUTE_ID));

            MockEndpoint confirmacao = context.getEndpoint("mock:confirmacao", MockEndpoint.class);
            confirmacao.expectedMessageCount(1);

            String msg03Json = Files.readString(Path.of("exemplos/186-16/MSG03.json"));
            try (ProducerTemplate producer = context.createProducerTemplate()) {
                producer.sendBodyAndHeaders("direct:msg03", msg03Json, Map.of(
                        KafkaConstants.TOPIC, "analise.resultados-classificados",
                        KafkaConstants.PARTITION, 0,
                        KafkaConstants.OFFSET, 7L
                ));
            }

            confirmacao.assertIsSatisfied();
            ResultadoPersistenciaComp06 resultado = confirmacao.getExchanges().getFirst()
                    .getMessage().getBody(ResultadoPersistenciaComp06.class);

            assertEquals(DecisaoPersistencia.CONCLUIDA_PERSISTIDA, resultado.decisao());
            assertEquals(EstadoAnalise.CONCLUIDA, repo.obterAnalise("ANA-001").orElseThrow().estado());
            assertEquals(1, repo.contarResultados("ANA-001"));
        }
    }
}
