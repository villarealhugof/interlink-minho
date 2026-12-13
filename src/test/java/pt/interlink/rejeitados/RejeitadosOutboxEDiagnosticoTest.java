package pt.interlink.rejeitados;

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
import pt.interlink.persistencia.EstadoAnalise;
import pt.interlink.persistencia.ProcessadorPersistenciaComp06;
import pt.interlink.persistencia.RepositorioPipelineMemoria;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes do publicador recuperável (Transactional Outbox) para {@code analise.rejeitados}
 * e do consumidor de diagnóstico técnico idempotente por {@code errorId} (Tarefa 28).
 */
class RejeitadosOutboxEDiagnosticoTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    @DisplayName("Contrato JSON de OcorrenciaRejeicao coincide integralmente com o exemplo da secção 5.3 do documento M3")
    void contratoJsonCoincideComSeccao53M3() throws Exception {
        OcorrenciaRejeicao oc = new OcorrenciaRejeicao(
                "ERR-001",
                "1.0",
                Instant.parse("2026-11-25T12:01:02Z"),
                "ANA-001",
                "MSG-005",
                "COMP06",
                "PRAZO_EXPIRADO",
                "Prazo global ultrapassado antes da persistência.",
                Instant.parse("2026-11-25T12:01:00Z"),
                new OrigemMensagem("analise.resultados-classificados", 0, 42L)
        );

        String json = OcorrenciaJson.escrever(oc);
        JsonNode arvore = MAPPER.readTree(json);

        assertEquals("ERR-001", arvore.path("errorId").asText());
        assertEquals("1.0", arvore.path("schemaVersion").asText());
        assertEquals("2026-11-25T12:01:02Z", arvore.path("timestamp").asText());
        assertEquals("ANA-001", arvore.path("analysisId").asText());
        assertEquals("MSG-005", arvore.path("messageId").asText());
        assertEquals("COMP06", arvore.path("componentId").asText());
        assertEquals("PRAZO_EXPIRADO", arvore.path("code").asText());
        assertEquals("2026-11-25T12:01:00Z", arvore.path("deadlineAt").asText());
        assertEquals("analise.resultados-classificados", arvore.path("source").path("topic").asText());
        assertEquals(0, arvore.path("source").path("partition").asInt());
        assertEquals(42L, arvore.path("source").path("offset").asLong());

        assertEquals(oc, OcorrenciaJson.ler(json));
    }

    @Test
    @DisplayName("Recuperação após interrupção e reinício: ocorrência pendente acaba publicada e diagnóstico mantém 1 registo por errorId")
    void recuperacaoAposInterrupcaoEReinicioComDiagnosticoIdempotente() throws Exception {
        String msg05Json = Files.readString(Path.of("exemplos/186-16/MSG05.json"));
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria(() -> "ERR-REC-001");
        Clock relogioExpirado = Clock.fixed(Instant.parse("2026-11-25T12:01:02Z"), ZoneOffset.UTC);

        // 1. COMP06 grava expiração + ocorrência pendente na mesma transação
        ProcessadorPersistenciaComp06 comp06 = new ProcessadorPersistenciaComp06(repo, relogioExpirado);
        comp06.processarJson(msg05Json, new OrigemMensagem("analise.resultados-classificados", 0, 42L));

        assertEquals(EstadoAnalise.EXPIRADA, repo.obterAnalise("ANA-001").orElseThrow().estado());
        assertEquals(0, repo.contarResultados("ANA-001"));
        assertEquals(1, repo.listarOcorrenciasPendentes().size());

        // 2. Primeira instância do publicador falha (simula interrupção antes de confirmar publicação)
        AtomicBoolean falhar = new AtomicBoolean(true);
        PublicadorRejeitados publicadorAntesCrash = new PublicadorRejeitados(
                repo,
                (chave, payload) -> {
                    if (falhar.get()) {
                        throw new IllegalStateException("Interrupção simulada antes da publicação em Kafka");
                    }
                },
                relogioExpirado
        );

        assertThrows(IllegalStateException.class, publicadorAntesCrash::publicarPendentes);
        assertEquals(1, repo.listarOcorrenciasPendentes().size(),
                "Ocorrência deve permanecer PENDENTE após falha/interrupção");

        // 3. Reinício: nova instância do publicador sobre o mesmo repositório publica via Camel
        ConsumidorDiagnosticoRejeitados consumidor = new ConsumidorDiagnosticoRejeitados(repo, relogioExpirado);

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaPublicacaoRejeitados("direct:enviar-rejeitado", "mock:rejeitados"));
            context.addRoutes(new RotaDiagnosticoRejeitados("direct:consumir-rejeitado", "mock:diagnostico", consumidor));
            context.start();

            MockEndpoint mockRejeitados = context.getEndpoint("mock:rejeitados", MockEndpoint.class);
            MockEndpoint mockDiagnostico = context.getEndpoint("mock:diagnostico", MockEndpoint.class);
            mockRejeitados.expectedMessageCount(1);
            mockDiagnostico.expectedMessageCount(2);

            try (ProducerTemplate producer = context.createProducerTemplate()) {
                PublicadorRejeitados publicadorAposReinicio = new PublicadorRejeitados(
                        repo,
                        PublicadorRejeitados.enviadorCamel(producer, "direct:enviar-rejeitado"),
                        relogioExpirado
                );

                int publicadas = publicadorAposReinicio.publicarPendentes();
                assertEquals(1, publicadas);
                assertTrue(repo.listarOcorrenciasPendentes().isEmpty(),
                        "Após confirmação, a ocorrência passa a PUBLICADA");

                mockRejeitados.assertIsSatisfied();
                Exchange exPublicado = mockRejeitados.getExchanges().getFirst();
                assertEquals("ANA-001", exPublicado.getMessage().getHeader(KafkaConstants.KEY, String.class));

                String payloadPublicado = exPublicado.getMessage().getBody(String.class);

                // 4. Entregar a mesma ocorrência DUAS vezes ao consumidor de diagnóstico (idempotência por errorId)
                producer.sendBody("direct:consumir-rejeitado", payloadPublicado);
                producer.sendBody("direct:consumir-rejeitado", payloadPublicado);
            }

            mockDiagnostico.assertIsSatisfied();
            assertEquals(Boolean.TRUE, mockDiagnostico.getExchanges().get(0).getMessage().getHeader("diagnosticoNovoRegisto"));
            assertEquals(Boolean.FALSE, mockDiagnostico.getExchanges().get(1).getMessage().getHeader("diagnosticoNovoRegisto"));

            assertEquals(1, repo.contarDiagnosticos("ERR-REC-001"));
            assertEquals(1, repo.listarDiagnosticos().size());
            assertEquals("PRAZO_EXPIRADO", repo.obterDiagnostico("ERR-REC-001").orElseThrow().ocorrencia().code());
        }
    }

    @Test
    @DisplayName("Envelope danificado publica em analise.rejeitados com chave Kafka igual a errorId")
    void envelopeDanificadoPublicaComChaveErrorId() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria(() -> "ERR-BAD-99");
        Clock relogio = Clock.fixed(Instant.parse("2026-11-25T12:00:20Z"), ZoneOffset.UTC);

        repo.registarEnvelopeDanificado(
                "COMP06",
                "JSON truncado",
                new OrigemMensagem("analise.resultados-classificados", 0, 99L),
                relogio.instant()
        );

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaPublicacaoRejeitados("direct:enviar-rejeitado", "mock:rejeitados"));
            context.start();

            MockEndpoint mock = context.getEndpoint("mock:rejeitados", MockEndpoint.class);
            mock.expectedMessageCount(1);

            try (ProducerTemplate producer = context.createProducerTemplate()) {
                PublicadorRejeitados publicador = new PublicadorRejeitados(
                        repo, PublicadorRejeitados.enviadorCamel(producer, "direct:enviar-rejeitado"), relogio
                );
                assertEquals(1, publicador.publicarPendentes());
            }

            mock.assertIsSatisfied();
            assertEquals("ERR-BAD-99", mock.getExchanges().getFirst().getMessage().getHeader(KafkaConstants.KEY, String.class));
        }
    }

    @Test
    @DisplayName("Rota timer: publica automaticamente ocorrências pendentes em runtime (chaves analysisId e errorId)")
    void rotaTimerPublicaPendentesAutomaticamenteEmRuntime() throws Exception {
        AtomicInteger seqErro = new AtomicInteger(1);
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria(() -> "ERR-TMR-" + seqErro.getAndIncrement());
        Clock relogio = Clock.fixed(Instant.parse("2026-11-25T12:01:02Z"), ZoneOffset.UTC);

        // 1. Ocorrência com analysisId legível (chave Kafka = ANA-001)
        String msg05Json = Files.readString(Path.of("exemplos/186-16/MSG05.json"));
        new ProcessadorPersistenciaComp06(repo, relogio)
                .processarJson(msg05Json, new OrigemMensagem("analise.resultados-classificados", 0, 42L));

        // 2. Envelope danificado sem analysisId (chave Kafka = ERR-TMR-2)
        repo.registarEnvelopeDanificado(
                "COMP06",
                "JSON inválido",
                new OrigemMensagem("analise.resultados-classificados", 0, 43L),
                relogio.instant()
        );
        assertEquals(2, repo.listarOcorrenciasPendentes().size());

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new RotaPublicacaoRejeitados(
                    RotaPublicacaoRejeitados.URI_ENVIO_DIRETO,
                    "mock:rejeitados-timer",
                    repo,
                    0L,
                    100L,
                    relogio
            ));
            context.start();

            assertNotNull(context.getRoute(RotaPublicacaoRejeitados.ROUTE_ID));
            assertNotNull(context.getRoute(RotaPublicacaoRejeitados.ROUTE_ID_TIMER));

            MockEndpoint mock = context.getEndpoint("mock:rejeitados-timer", MockEndpoint.class);
            mock.expectedMessageCount(2);
            mock.setResultWaitTime(TimeUnit.SECONDS.toMillis(5));
            mock.assertIsSatisfied();

            // Aguardar o fecho do ciclo do timer que marca as ocorrências como PUBLICADA
            long limite = System.currentTimeMillis() + 3_000;
            while (!repo.listarOcorrenciasPendentes().isEmpty() && System.currentTimeMillis() < limite) {
                Thread.sleep(50);
            }

            assertTrue(repo.listarOcorrenciasPendentes().isEmpty(),
                    "A rota timer deve marcar todas as pendentes como PUBLICADA após envio");

            List<String> chaves = mock.getExchanges().stream()
                    .map(ex -> ex.getMessage().getHeader(KafkaConstants.KEY, String.class))
                    .toList();
            assertEquals(List.of("ANA-001", "ERR-TMR-2"), chaves);
        }
    }

    @Test
    @DisplayName("Rota timer: se o primeiro ciclo falhar, mantém PENDENTE e recupera automaticamente no ciclo seguinte")
    void rotaTimerRecuperaAutomaticamenteAposFalhaTransitoria() throws Exception {
        RepositorioPipelineMemoria repo = new RepositorioPipelineMemoria(() -> "ERR-RETRY-01");
        Clock relogio = Clock.fixed(Instant.parse("2026-11-25T12:01:02Z"), ZoneOffset.UTC);

        repo.registarEnvelopeDanificado(
                "COMP06",
                "Envelope truncado",
                new OrigemMensagem("analise.resultados-classificados", 0, 77L),
                relogio.instant()
        );

        AtomicBoolean falharPrimeiraVez = new AtomicBoolean(true);

        try (CamelContext context = new DefaultCamelContext()) {
            context.addRoutes(new org.apache.camel.builder.RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:destino-instavel")
                            .process(ex -> {
                                if (falharPrimeiraVez.compareAndSet(true, false)) {
                                    throw new IllegalStateException("Falha transitória simulada no broker");
                                }
                            })
                            .to("mock:rejeitados-recuperados");
                }
            });
            context.addRoutes(new RotaPublicacaoRejeitados(
                    RotaPublicacaoRejeitados.URI_ENVIO_DIRETO,
                    "direct:destino-instavel",
                    repo,
                    0L,
                    120L,
                    relogio
            ));
            context.start();

            MockEndpoint mock = context.getEndpoint("mock:rejeitados-recuperados", MockEndpoint.class);
            mock.expectedMessageCount(1);
            mock.setResultWaitTime(TimeUnit.SECONDS.toMillis(5));
            mock.assertIsSatisfied();

            long limite = System.currentTimeMillis() + 3_000;
            while (!repo.listarOcorrenciasPendentes().isEmpty() && System.currentTimeMillis() < limite) {
                Thread.sleep(50);
            }

            assertTrue(repo.listarOcorrenciasPendentes().isEmpty());
            assertEquals("ERR-RETRY-01",
                    mock.getExchanges().getFirst().getMessage().getHeader(KafkaConstants.KEY, String.class));
        }
    }
}
