
package pt.interlink.pesquisa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.junit.jupiter.api.Test;

import pt.interlink.selecao.SeletorServicosB1;
import pt.interlink.suporte.RepositorioOfertaGtfs;
import pt.interlink.realtime.CapturaRealtime;
import pt.interlink.realtime.LeitorGtfsRealtime;
import pt.interlink.realtime.PrevisaoParagem;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

class PesquisaOutubroB2Test {

    private static final ObjectMapper MAPPER =
            new ObjectMapper();

    private static final String VERSAO_OFERTA =
            "TUB-2026-v1-amostra-20261019";

    private static final DateTimeFormatter FORMATO =
            DateTimeFormatter.ofPattern("HH:mm:ss");

    @Test
    void deveEncontrarAlternativaRT01() throws Exception {

        validarCaso(
                "RT01",
                "1423", "1829",
                "19_79", "87_534",
                12, 11,
                "17:27:00", "18:00:00",
                "17:28:00", "17:39:37",
                "17:29:18", "17:37:50",
                "17:30:09", "17:40:13",
                512, 604
        );
    }

    @Test
    void deveEncontrarAlternativaRT03() throws Exception {

        validarCaso(
                "RT03",
                "12", "15",
                "85_27", "90_260",
                19, 22,
                "17:30:00", "18:00:00",
                "17:33:24", "17:41:27",
                "17:35:42", "17:39:09",
                "18:00:26", "17:46:33",
                207, -833
        );
    }

    private void validarCaso(
            String caso,
            String origem,
            String destino,
            String tripChegada,
            String tripPartida,
            int seqChegada,
            int seqPartida,
            String inicio,
            String fim,
            String partidaOrigem,
            String chegadaDestino,
            String chegadaPlaneada,
            String partidaPlaneada,
            String chegadaPrevista,
            String partidaPrevista,
            long intervaloPlaneado,
            long intervaloPrevisto
    ) throws Exception {

        var oferta =
                RepositorioOfertaGtfs.carregarDeAmostra(
                        Path.of("dados/amostra_2026-10-19.json"));

        ObjectNode msg01 = (ObjectNode) MAPPER.readTree(
                Path.of("exemplos/186-16/MSG01.json")
                        .toFile());

        msg01.put("analysisId", "ANA-" + caso);
        msg01.put("messageId", "MSG-001-" + caso);
        msg01.put("ofertaVersion", VERSAO_OFERTA);

        ObjectNode pedido =
                (ObjectNode) msg01.path("payload");

        pedido.put("origemId", origem);
        pedido.put("destinoId", destino);
        pedido.put("dataAnalise", "2026-10-19");
        pedido.put("horaInicio", inicio);
        pedido.put("horaFim", fim);
        pedido.put("maxTransbordos", 1);

        JsonNode msg02 =
                new SeletorServicosB1(oferta)
                        .selecionar(msg01);

        JsonNode msg03 =
                new PesquisadorAlternativasB2()
                        .pesquisar(msg02);

        assertEquals(3,
                msg03.path("sequenceNumber").asInt());

        assertEquals(VERSAO_OFERTA,
                msg03.path("ofertaVersion").asText());

        JsonNode encontrada = null;

        for (JsonNode alternativa :
                msg03.at("/payload/alternativas")) {

            JsonNode segmentos =
                    alternativa.path("segmentos");

            JsonNode transbordos =
                    alternativa.path("transbordos");

            if (segmentos.size() == 2
                    && transbordos.size() == 1
                    && tripChegada.equals(segmentos.get(0)
                            .path("tripId").asText())
                    && tripPartida.equals(segmentos.get(1)
                            .path("tripId").asText())
                    && "275".equals(transbordos.get(0)
                            .path("paragemChegadaId").asText())
                    && "275".equals(transbordos.get(0)
                            .path("paragemPartidaId").asText())) {

                encontrada = alternativa;
                break;
            }
        }

        assertNotNull(encontrada,
                caso + ": alternativa nao encontrada por B2");

        JsonNode primeiro =
                encontrada.at("/segmentos/0");

        JsonNode segundo =
                encontrada.at("/segmentos/1");

        JsonNode transbordo =
                encontrada.at("/transbordos/0");

        assertEquals(origem,
                primeiro.path("origemId").asText());

        assertEquals(destino,
                segundo.path("destinoId").asText());

        assertEquals(partidaOrigem,
                primeiro.path("horaPartida").asText());

        assertEquals(chegadaDestino,
                segundo.path("horaChegada").asText());

        assertEquals(chegadaPlaneada,
                transbordo.path("horaChegada").asText());

        assertEquals(partidaPlaneada,
                transbordo.path("horaPartida").asText());

        assertEquals(intervaloPlaneado,
                Duration.between(
                        LocalTime.parse(chegadaPlaneada),
                        LocalTime.parse(partidaPlaneada))
                        .getSeconds());

        CapturaRealtime captura =
                new LeitorGtfsRealtime().ler(
                        Path.of("dados/realtime/trip_updates (2).pb"),
                        "REPRODUCAO_CAPTURA_REAL_2026-10-19");

        assertEquals(
                Instant.parse("2026-10-19T16:27:08Z"),
                captura.instanteCaptura());

        PrevisaoParagem previsaoChegada =
                obterPrevisao(
                        captura, tripChegada, seqChegada);

        PrevisaoParagem previsaoPartida =
                obterPrevisao(
                        captura, tripPartida, seqPartida);

        assertNotNull(previsaoChegada.chegadaPrevista());
        assertNotNull(previsaoPartida.partidaPrevista());

        assertEquals(chegadaPrevista,
                previsaoChegada.chegadaPrevistaLocal()
                        .format(FORMATO));

        assertEquals(partidaPrevista,
                previsaoPartida.partidaPrevistaLocal()
                        .format(FORMATO));

        assertEquals(intervaloPrevisto,
                Duration.between(
                        previsaoChegada.chegadaPrevista(),
                        previsaoPartida.partidaPrevista())
                        .getSeconds());

        System.out.println("==============================");
        System.out.println(caso + " VALIDADO POR B2");
        System.out.println("Origem: " + origem);
        System.out.println("Destino: " + destino);
        System.out.println("Viagens: " + tripChegada
                + " -> " + tripPartida);
        System.out.println("Transbordo: 275");
        System.out.println("Chegada planeada: "
                + chegadaPlaneada);
        System.out.println("Partida planeada: "
                + partidaPlaneada);
        System.out.println("Chegada prevista: "
                + chegadaPrevista);
        System.out.println("Partida prevista: "
                + partidaPrevista);
        System.out.println("Intervalo planeado: "
                + intervaloPlaneado + " s");
        System.out.println("Intervalo previsto: "
                + intervaloPrevisto + " s");
        System.out.println("==============================");
    }

    private PrevisaoParagem obterPrevisao(
            CapturaRealtime captura,
            String tripId,
            int sequencia
    ) {

        var previsoes = captura
                .atualizacoesPorViagem(tripId)
                .stream()
                .flatMap(v -> v.previsoesPorParagem("275")
                        .stream())
                .filter(p -> Objects.equals(
                        p.stopSequence(), sequencia))
                .toList();

        assertEquals(1, previsoes.size(),
                "Correspondencia GTFS Realtime ambigua: "
                        + tripId);

        return previsoes.get(0);
    }
}
