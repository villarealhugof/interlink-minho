
package pt.interlink.pesquisa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.apache.camel.CamelContext;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import pt.interlink.avaliacao.AvaliadorTransbordosB3;
import pt.interlink.avaliacao.RotaAvaliacaoB3;
import pt.interlink.mensagens.MensagemJson;
import pt.interlink.persistencia.EtapaPipeline;
import pt.interlink.persistencia.RepositorioPipelineMemoria;
import pt.interlink.selecao.RotaSelecaoB1;
import pt.interlink.selecao.SeletorServicosB1;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;
import pt.interlink.suporte.RepositorioOfertaGtfs;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(
        named = "INTERLINK_B2_KAFKA",
        matches = "true"
)
class IntegracaoKafkaB2Test {

    private static final ObjectMapper MAPPER =
            new ObjectMapper();

    private static final String BROKERS =
            pt.interlink.persistencia.ProtecaoBaseDados.brokerTestes();

    @Test
    void deveIntegrarB1B2B3ComKafkaReal() throws Exception {

        var oferta = RepositorioOfertaGtfs.carregarDeAmostra(
                Path.of("dados/amostra.json"));

        var criterios =
                RepositorioCriterios.carregarDeFicheiro(
                        Path.of("dados/criterios.json"));

        var geografia =
                RepositorioGeografiaPedonal.carregarDeFicheiro(
                        Path.of("dados/geografia_pedonal.json"));

        var seletor = new SeletorServicosB1(oferta);
        var pesquisador = new PesquisadorAlternativasB2();

        var avaliador = new AvaliadorTransbordosB3(
                criterios, geografia);

        var repositorio = new RepositorioPipelineMemoria();

        String analysisId = "ANA-KAFKA-" + UUID.randomUUID();
        String messageId = "MSG-KAFKA-" + UUID.randomUUID();

        Instant agora = Instant.now();

        ObjectNode msg01 = (ObjectNode) MAPPER.readTree(
                Path.of("exemplos/186-16/MSG01.json").toFile());

        msg01.put("analysisId", analysisId);
        msg01.put("messageId", messageId);
        msg01.put("timestamp", agora.toString());
        msg01.put("deadlineAt", agora.plusSeconds(180).toString());

        String pedidoJson =
                MAPPER.writeValueAsString(msg01);

        repositorio.registarAnalisePendente(
                MensagemJson.ler(pedidoJson), agora);

        // Simula o registo de conclusao de B1 no contrato comum.
        // A rota atual de B1 ainda nao efetua esta operacao.
        assertTrue(repositorio.registarConclusaoEtapa(
                EtapaPipeline.COMP02_B1,
                analysisId,
                messageId,
                agora));

        Properties configProdutor = new Properties();

        configProdutor.put("bootstrap.servers", BROKERS);
        configProdutor.put(
                "key.serializer",
                StringSerializer.class.getName());
        configProdutor.put(
                "value.serializer",
                StringSerializer.class.getName());
        configProdutor.put("acks", "all");

        Properties configConsumidor = new Properties();

        configConsumidor.put("bootstrap.servers", BROKERS);
        configConsumidor.put("group.id",
                "teste-b2-" + UUID.randomUUID());
        configConsumidor.put("enable.auto.commit", "false");
        configConsumidor.put(
                "key.deserializer",
                StringDeserializer.class.getName());
        configConsumidor.put(
                "value.deserializer",
                StringDeserializer.class.getName());

        try (CamelContext context = new DefaultCamelContext();
             var produtor = new KafkaProducer<String, String>(
                     configProdutor);
             var consumidor = new KafkaConsumer<String, String>(
                     configConsumidor)) {

            var particoes = List.of(
                    "analise.servicos-ativos",
                    "analise.alternativas-candidatas",
                    "analise.transbordos-avaliados"
            ).stream()
                    .flatMap(topico -> {
                        var infos = consumidor.partitionsFor(topico);
                        if (infos == null || infos.isEmpty()) {
                            return java.util.stream.Stream.of(new TopicPartition(topico, 0));
                        }
                        return infos.stream().map(info -> new TopicPartition(topico, info.partition()));
                    })
                    .toList();

            consumidor.assign(particoes);
            consumidor.seekToEnd(particoes);

            for (TopicPartition p : particoes) {
                consumidor.position(p);
            }

            context.addRoutes(
                    RotaSelecaoB1.criarParaKafka(
                            BROKERS, seletor));

            context.addRoutes(
                    RotaPesquisaB2.criarParaKafka(
                            BROKERS, pesquisador, repositorio));

            context.addRoutes(
                    RotaAvaliacaoB3.criarParaKafka(
                            BROKERS, avaliador));

            context.start();

            produtor.send(new ProducerRecord<>(
                    "analise.pedido",
                    analysisId,
                    pedidoJson
            )).get(30, TimeUnit.SECONDS);

            Map<Integer, JsonNode> mensagens =
                    new HashMap<>();

            Instant limite = Instant.now().plusSeconds(60);

            while (Instant.now().isBefore(limite)
                    && mensagens.size() < 3) {

                var registos = consumidor.poll(
                        Duration.ofMillis(500));

                for (var registo : registos) {

                    JsonNode mensagem =
                            MAPPER.readTree(registo.value());

                    if (!analysisId.equals(
                            mensagem.path("analysisId").asText())) {
                        continue;
                    }

                    assertEquals(analysisId, registo.key());

                    int sequencia =
                            mensagem.path("sequenceNumber").asInt();

                    mensagens.put(sequencia, mensagem);

                    System.out.println(
                            "MSG0" + sequencia
                            + " recebida em " + registo.topic()
                            + " | chave: " + registo.key());
                }
            }

            JsonNode msg02 = mensagens.get(2);
            JsonNode msg03 = mensagens.get(3);
            JsonNode msg04 = mensagens.get(4);

            assertNotNull(msg02, "MSG02 nao recebida");
            assertNotNull(msg03, "MSG03 nao recebida");
            assertNotNull(msg04, "MSG04 nao recebida");

            assertEquals(messageId,
                    msg02.path("causationId").asText());

            assertEquals(msg02.path("messageId").asText(),
                    msg03.path("causationId").asText());

            assertEquals(msg03.path("messageId").asText(),
                    msg04.path("causationId").asText());

            boolean encontrouTransbordo = false;

            for (JsonNode alternativa :
                    msg04.at("/payload/alternativas")) {

                for (JsonNode transbordo :
                        alternativa.path("transbordos")) {

                    if ("14_1".equals(transbordo
                            .path("tripChegadaId").asText())
                            && "96_5".equals(transbordo
                            .path("tripPartidaId").asText())
                            && "275".equals(transbordo
                            .path("paragemChegadaId").asText())) {

                        assertEquals(900, transbordo
                                .path("tempoDisponivelSeg").asInt());

                        assertEquals(120, transbordo
                                .path("tempoMinimoSeg").asInt());

                        encontrouTransbordo = true;
                    }
                }
            }

            assertTrue(encontrouTransbordo);

            Instant limiteEstado =
                    Instant.now().plusSeconds(5);

            while (!repositorio.jaConsumiu(
                    "COMP03",
                    msg02.path("messageId").asText())
                    && Instant.now().isBefore(limiteEstado)) {

                Thread.sleep(50);
            }

            assertTrue(repositorio.jaConsumiu(
                    "COMP03",
                    msg02.path("messageId").asText()));

            assertEquals(3, repositorio
                    .obterAnalise(analysisId)
                    .orElseThrow()
                    .ultimaSequencia());

            System.out.println(
                    "INTEGRACAO REAL KAFKA B1 -> B2 -> B3 VALIDADA");

            System.out.println(
                    "Alternativas encontradas: "
                    + msg03.at("/payload/alternativas").size());
        }
    }
}
