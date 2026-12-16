package pt.interlink.auditoria;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.camel.CamelContext;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.component.kafka.KafkaConstants;
import org.apache.camel.component.mock.MockEndpoint;
import org.apache.camel.impl.DefaultCamelContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.classificacao.ClassificadorTransbordosB4;
import pt.interlink.classificacao.RotaClassificacaoB4;
import pt.interlink.persistencia.RepositorioPipelineMemoria;
import pt.interlink.rejeitados.ConsumidorDiagnosticoRejeitados;
import pt.interlink.rejeitados.OcorrenciaJson;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.rejeitados.RotaDiagnosticoRejeitados;
import pt.interlink.suporte.RepositorioCriterios;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class RotaAuditoriaRecombinacaoTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("Propriedade 5 (Recombinação): inserir filtro de auditoria entre B3 e B4 sem alterar B4")
    void recombinacaoComFiltroAuditoriaEntreB3EB4() throws Exception {
        String msg04 = Files.readString(Path.of("exemplos/186-16/MSG04.json"));
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios);

        try (CamelContext ctx = new DefaultCamelContext()) {
            ctx.addRoutes(new RotaAuditoriaRecombinacao("direct:b3-saida", "direct:b4-entrada"));
            ctx.addRoutes(new RotaClassificacaoB4("direct:b4-entrada", "mock:b4-saida", b4));
            ctx.start();

            MockEndpoint saida = ctx.getEndpoint("mock:b4-saida", MockEndpoint.class);
            saida.expectedMessageCount(1);

            try (ProducerTemplate producer = ctx.createProducerTemplate()) {
                producer.sendBodyAndHeader("direct:b3-saida", msg04, KafkaConstants.KEY, "ANA-001");
            }

            saida.assertIsSatisfied();
            String msg05 = saida.getExchanges().getFirst().getMessage().getBody(String.class);
            assertEquals("ANA-001", saida.getExchanges().getFirst().getMessage().getHeader(KafkaConstants.KEY));
            assertNotNull(saida.getExchanges().getFirst().getMessage().getHeader("X-Auditoria-Replica"));
            assertEquals("VIAVEL", MAPPER.readTree(msg05).path("payload").path("alternativas").get(1)
                    .path("transbordos").get(0).path("classificacao").asText());
        }
    }

    @Test
    @DisplayName("B4 rejeita MSG04 com tempoDisponivelSeg ausente em vez de assumir 0 silenciosamente")
    void b4RejeitaTempoDisponivelAusente() throws Exception {
        RepositorioCriterios criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        ClassificadorTransbordosB4 b4 = new ClassificadorTransbordosB4(criterios);
        ObjectNode msg04 = (ObjectNode) MAPPER.readTree(Files.readString(Path.of("exemplos/186-16/MSG04.json")));
        ((ObjectNode) msg04.path("payload").path("alternativas").get(1).path("transbordos").get(0))
                .remove("tempoDisponivelSeg");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> b4.classificar(msg04));
        assertTrue(ex.getMessage().contains("tempoDisponivelSeg"));
    }

    @Test
    @DisplayName("OcorrenciaRejeicao preserva originalPayload completo e compatibilidade quando nulo")
    void ocorrenciaRejeicaoComPayloadOriginal() throws Exception {
        OcorrenciaRejeicao base = new OcorrenciaRejeicao(
                "ERR-1", "1.0", Instant.parse("2026-12-16T12:00:00Z"),
                "ANA-1", "MSG-1", "COMP04", "CONTRATO_INVALIDO", "Campo inválido",
                Instant.parse("2026-12-16T12:01:00Z"), new OrigemMensagem("analise.alternativas-candidatas", 0, 1L)
        );
        assertFalse(OcorrenciaJson.escrever(base).contains("originalPayload"));

        String grande = "ç🚍\\\"".repeat(9000);
        OcorrenciaRejeicao comPayload = base.comMensagemOriginal(grande);
        assertNotNull(comPayload.originalPayload());
        assertEquals(grande, comPayload.originalPayload());
        assertEquals("  ", base.comMensagemOriginal("  ").originalPayload());
        String json = OcorrenciaJson.escrever(comPayload);
        assertTrue(json.contains("originalPayload"));
        assertEquals(comPayload.originalPayload(), OcorrenciaJson.ler(json).originalPayload());
    }

    @Test
    @DisplayName("RotaDiagnosticoRejeitados não bloqueia perante JSON corrompido no canal de rejeitados")
    void diagnosticoNaoBloqueiaComJsonInvalido() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        ConsumidorDiagnosticoRejeitados consumidor = new ConsumidorDiagnosticoRejeitados(repo);
        try (CamelContext ctx = new DefaultCamelContext()) {
            ctx.addRoutes(new RotaDiagnosticoRejeitados("direct:rejeitados", "mock:confirmado", consumidor));
            ctx.start();
            MockEndpoint mock = ctx.getEndpoint("mock:confirmado", MockEndpoint.class);
            mock.expectedMessageCount(0);

            try (ProducerTemplate producer = ctx.createProducerTemplate()) {
                assertDoesNotThrow(() -> producer.sendBody("direct:rejeitados", "{json-corrompido"));
            }
            mock.assertIsSatisfied();
        }
    }

    @Test
    @DisplayName("COMP06 anexa a mensagem original (originalPayload) na ocorrência pendente quando recebe envelope danificado")
    void comp06PreencheOriginalPayloadEmEnvelopeDanificado() {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        var comp06 = new pt.interlink.persistencia.ProcessadorPersistenciaComp06(repo);
        var res = comp06.processarJson("{payload-corrompido-teste", new OrigemMensagem("analise.resultados-classificados", 0, 99L));
        assertNotNull(res.ocorrencia());
        assertEquals("{payload-corrompido-teste", res.ocorrencia().originalPayload());
        assertEquals("{payload-corrompido-teste", repo.listarOcorrenciasPendentes().getFirst().ocorrencia().originalPayload());
    }

    @Test
    @DisplayName("COMP06 e verificarEntradaEtapa preservam originalPayload em SEQUENCIA_INVALIDA e payload inválido")
    void originalPayloadEmSequenciaInvalidaEComp06Contrato() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria();
        var origem = new OrigemMensagem("analise.resultados-classificados", 1, 10L);
        Instant agora = Instant.parse("2026-12-16T12:00:00Z");

        // 1. SEQUENCIA_INVALIDA em verificarEntradaEtapa (B3 espera seq=3, recebe seq=2)
        String msg02Json = Files.readString(Path.of("exemplos/186-16/MSG02.json"));
        var msg02 = pt.interlink.mensagens.MensagemJson.ler(msg02Json);
        var validacao = repo.verificarEntradaEtapa(pt.interlink.persistencia.EtapaPipeline.COMP04_B3, msg02, origem, agora);
        assertEquals(pt.interlink.persistencia.ResultadoValidacaoEtapa.DecisaoConsumoEtapa.SEQUENCIA_INVALIDA_REJEITAR, validacao.decisao());
        assertNotNull(validacao.ocorrencia().originalPayload());
        assertTrue(validacao.ocorrencia().originalPayload().contains(msg02.messageId()));

        // 2. SEQUENCIA_INVALIDA em COMP06 (espera seq=5, recebe seq=2)
        var comp06 = new pt.interlink.persistencia.ProcessadorPersistenciaComp06(repo);
        var resSeq = comp06.processarJson(msg02Json, origem);
        assertEquals(OcorrenciaRejeicao.CODIGO_SEQUENCIA_INVALIDA, resSeq.ocorrencia().code());
        assertEquals(msg02Json, resSeq.ocorrencia().originalPayload());

        // 3. Payload sem alternativas em COMP06
        ObjectNode msg05SemAlt = (ObjectNode) MAPPER.readTree(Files.readString(Path.of("exemplos/186-16/MSG05.json")));
        ((ObjectNode) msg05SemAlt.path("payload")).remove("alternativas");
        String msg05SemAltJson = MAPPER.writeValueAsString(msg05SemAlt);
        var resAlt = comp06.processarJson(msg05SemAltJson, origem);
        assertEquals(OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO, resAlt.ocorrencia().code());
        assertEquals(msg05SemAltJson, resAlt.ocorrencia().originalPayload());

        // 4. MSG05 sem deadlineAt em COMP06 -> rejeitada como envelope danificado (sem erro SQL NOT NULL)
        ObjectNode msg05SemPrazo = (ObjectNode) MAPPER.readTree(Files.readString(Path.of("exemplos/186-16/MSG05.json")));
        msg05SemPrazo.remove("deadlineAt");
        var resSemPrazo = comp06.processarJson(MAPPER.writeValueAsString(msg05SemPrazo), origem);
        assertEquals(pt.interlink.persistencia.ResultadoPersistenciaComp06.DecisaoPersistencia.ENVELOPE_DANIFICADO_REJEITADO,
                resSemPrazo.decisao());
        assertNotNull(resSemPrazo.ocorrencia().originalPayload());
    }

    @Test
    @DisplayName("B1 classifica dataAnalise malformada e horaFim < horaInicio como IllegalArgumentException (CONTRATO_INVALIDO)")
    void b1ValidaDataEIntervaloHorario() throws Exception {
        var oferta = pt.interlink.suporte.RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra.json"));
        var b1 = new pt.interlink.selecao.SeletorServicosB1(oferta);

        ObjectNode dataInvalida = (ObjectNode) MAPPER.readTree(Files.readString(Path.of("exemplos/186-16/MSG01.json")));
        ((ObjectNode) dataInvalida.path("payload")).put("dataAnalise", "2026-99-99");
        IllegalArgumentException exData = assertThrows(IllegalArgumentException.class, () -> b1.selecionar(dataInvalida));
        assertTrue(exData.getMessage().contains("dataAnalise"));

        ObjectNode intervaloInvertido = (ObjectNode) MAPPER.readTree(Files.readString(Path.of("exemplos/186-16/MSG01.json")));
        ((ObjectNode) intervaloInvertido.path("payload")).put("horaInicio", "10:00:00");
        ((ObjectNode) intervaloInvertido.path("payload")).put("horaFim", "09:00:00");
        IllegalArgumentException exHora = assertThrows(IllegalArgumentException.class, () -> b1.selecionar(intervaloInvertido));
        assertTrue(exHora.getMessage().contains("horaFim"));
    }

    @Test
    @DisplayName("ClassificadorRealtimeB4 explica lacunas nos dados base sem escrever 0 s na justificação")
    void b4RealtimeExplicaLacunasBaseSemZeroSegundos() throws Exception {
        var criterios = RepositorioCriterios.carregarDeFicheiro(Path.of("dados/criterios.json"));
        var classificador = new pt.interlink.classificacao.ClassificadorRealtimeB4(criterios);
        ObjectNode avaliacao = MAPPER.createObjectNode();
        avaliacao.put("criteriosVersion", "1.0");
        avaliacao.put("instanteCaptura", "2026-10-19T16:27:08Z");
        avaliacao.put("tempoPlaneadoSeg", 512);
        avaliacao.put("tempoPrevistoSeg", 604);
        avaliacao.put("dadosOperacionaisSuficientes", true);
        avaliacao.put("percursoVerificavel", false);
        avaliacao.putNull("tempoMinimoSeg");
        avaliacao.putNull("tempoPedonalSeg");
        avaliacao.putArray("lacunasDados").add("PERCURSO_PEDONAL_NAO_VERIFICAVEL");

        ObjectNode res = classificador.classificar(avaliacao);
        assertEquals("NAO_AVALIAVEL", res.path("classificacaoPlaneada").asText());
        assertEquals("NAO_AVALIAVEL", res.path("classificacaoPrevista").asText());
        String just = res.path("justificacaoComparativa").asText();
        assertTrue(just.contains("PERCURSO_PEDONAL_NAO_VERIFICAVEL"));
        assertFalse(just.contains("mínimo exigido de 0 s"));
    }
}
