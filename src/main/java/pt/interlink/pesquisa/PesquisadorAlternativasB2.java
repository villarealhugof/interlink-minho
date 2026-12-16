package pt.interlink.pesquisa;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import pt.interlink.suporte.TempoGtfs;

/**
 * COMP03 / B2 - Pesquisa de alternativas de ligação.
 *
 * Recebe MSG02 (serviços ativos) e produz MSG03
 * (alternativas candidatas).
 *
 * A avaliação e classificação dos transbordos
 * são da responsabilidade de B3 e B4.
 */
public class PesquisadorAlternativasB2 {

    public static final int SEQUENCIA_ENTRADA = 2;
    public static final int SEQUENCIA_SAIDA = 3;

    private final ObjectMapper mapper = new ObjectMapper();
    private final Clock clock;
    private final Map<String, Map<String, Integer>> ligacoes;
    private final Supplier<String> geradorMessageId;

    private static final int LIMITE_CACHE_IDEMPOTENCIA =
            pt.interlink.suporte.ConfiguracaoPipeline.inteiroPositivo("B2_CACHE_ENTRADAS", 512);

    private final Map<String, ObjectNode> processadas =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<>(256, 0.75f, true) {
                        @Override
                        protected boolean removeEldestEntry(Map.Entry<String, ObjectNode> eldest) {
                            return size() > LIMITE_CACHE_IDEMPOTENCIA;
                        }
                    });

    public PesquisadorAlternativasB2() {
        this(Clock.systemUTC(),
                () -> UUID.randomUUID().toString());
    }

    public PesquisadorAlternativasB2(
            Clock clock,
            Supplier<String> geradorMessageId) {

        this(clock, geradorMessageId, null);
    }

    public PesquisadorAlternativasB2(Clock clock, Supplier<String> geradorMessageId,
            pt.interlink.suporte.RepositorioGeografiaPedonal geografia) {
        this.ligacoes = geografia == null ? Map.of() : geografia.ligacoes();
        this.clock = Objects.requireNonNull(clock);
        this.geradorMessageId =
                Objects.requireNonNull(geradorMessageId);
    }

    private record Paragem(
            String stopId,
            int sequencia,
            String horaChegada,
            String horaPartida,
            int chegadaSeg,
            int partidaSeg) {
        Paragem(String stopId, int sequencia, String chegada, String partida) {
            this(stopId, sequencia, chegada, partida, TempoGtfs.paraSegundos(chegada), TempoGtfs.paraSegundos(partida));
        }
    }

    private record Viagem(
            String tripId,
            List<Paragem> paragens) {
    }

    private record Embarque(
            Viagem viagem,
            int indice) {
    }

    private record Segmento(
            String tripId,
            Paragem origem,
            Paragem destino) {
    }

    /**
     * Transforma uma MSG02 em formato JSON numa MSG03.
     */
    public String pesquisarJson(String msg02Json)
            throws JsonProcessingException {

        return mapper.writeValueAsString(
                pesquisarInterno(mapper.readTree(msg02Json)));
    }

    /**
     * Pesquisa idempotente por messageId.
     */
    public ObjectNode pesquisar(JsonNode msg02) {
        return pesquisarInterno(msg02).deepCopy();
    }

    private ObjectNode pesquisarInterno(JsonNode msg02) {

        validarEntrada(msg02);

        String messageId = msg02.get("messageId").asText();

        ObjectNode emCache = processadas.get(messageId);
        if (emCache != null) {
            return emCache;
        }
        ObjectNode resultado = construirMsg03(msg02);
        processadas.put(messageId, resultado);
        return resultado;
    }

    private ObjectNode construirMsg03(JsonNode msg02) {

        JsonNode payloadEntrada = msg02.get("payload");
        JsonNode pedido = payloadEntrada.get("pedido");

        String origem = texto(pedido, "origemId");
        String destino = texto(pedido, "destinoId");

        int inicio = TempoGtfs.paraSegundos(
                texto(pedido, "horaInicio"));

        int fim = TempoGtfs.paraSegundos(
                texto(pedido, "horaFim"));

        int maxTransbordos =
                pedido.get("maxTransbordos").asInt();

        Map<String, List<Embarque>> embarques =
                indexarEmbarques(
                        payloadEntrada.get("servicosAtivos"));

        Set<List<Segmento>> resultados =
                new LinkedHashSet<>();

        procurar(
                origem,
                destino,
                inicio,
                fim,
                maxTransbordos,
                embarques,
                new ArrayList<>(),
                new HashSet<>(),
                resultados
        );

        List<List<Segmento>> alternativas =
                new ArrayList<>(resultados);

        // Apresentar primeiro as alternativas diretas.
        alternativas.sort(
                Comparator.<List<Segmento>>comparingInt(List::size)
                        .thenComparingInt(a ->
                                a.get(0).origem().partidaSeg())
                        .thenComparingInt(a ->
                                a.get(a.size() - 1)
                                        .destino().chegadaSeg())
        );

        ObjectNode payloadSaida = mapper.createObjectNode();

        payloadSaida.set("pedido", pedido.deepCopy());
        payloadSaida.set("alternativas",
                construirAlternativas(alternativas));

        ObjectNode msg03 = mapper.createObjectNode();

        msg03.put("messageId", geradorMessageId.get());
        msg03.put("analysisId", texto(msg02, "analysisId"));

        msg03.put("timestamp",
                Instant.now(clock)
                        .truncatedTo(ChronoUnit.SECONDS)
                        .toString());

        msg03.put("sequenceNumber", SEQUENCIA_SAIDA);

        msg03.put("causationId", texto(msg02, "messageId"));
        msg03.put("deadlineAt", texto(msg02, "deadlineAt"));
        msg03.put("schemaVersion", texto(msg02, "schemaVersion"));
        msg03.put("ofertaVersion", texto(msg02, "ofertaVersion"));
        msg03.put("criteriosVersion",
                texto(msg02, "criteriosVersion"));

        msg03.set("payload", payloadSaida);

        return msg03;
    }

    /**
     * Indexa as possibilidades de embarque por paragem.
     */
    private Map<String, List<Embarque>> indexarEmbarques(
            JsonNode servicos) {

        Map<String, List<Embarque>> indice =
                new LinkedHashMap<>();

        for (JsonNode servico : servicos) {

            String tripId = texto(servico, "tripId");

            JsonNode paragensJson = servico.path("paragens");

            if (!paragensJson.isArray()) {
                throw new IllegalArgumentException(
                        "Paragens inválidas na viagem " + tripId);
            }

            List<Paragem> paragens = new ArrayList<>();

            for (JsonNode p : paragensJson) {

                if (!p.path("sequencia").isIntegralNumber()
                        || !p.path("sequencia").canConvertToInt()) {
                    throw new IllegalArgumentException(
                            "Sequência de paragem inválida.");
                }

                Paragem paragem = new Paragem(
                        texto(p, "stopId"),
                        p.get("sequencia").asInt(),
                        texto(p, "horaChegada"),
                        texto(p, "horaPartida")
                );

                paragens.add(paragem);
            }

            paragens.sort(
                    Comparator.comparingInt(Paragem::sequencia));

            Viagem viagem = new Viagem(
                    tripId, List.copyOf(paragens));

            for (int i = 0; i < paragens.size() - 1; i++) {

                indice.computeIfAbsent(
                        paragens.get(i).stopId(),
                        chave -> new ArrayList<>()
                ).add(new Embarque(viagem, i));
            }
        }

        return indice;
    }

    /**
     * Pesquisa ligações diretas e com transbordos.
     *
     * Considera a mesma paragem e os percursos pedonais dirigidos de COMP08.
     * Só permite embarques posteriores à chegada a pé.
     * Os critérios de viabilidade são avaliados em B3/B4.
     */
    private void procurar(
            String origemAtual,
            String destinoFinal,
            int horaMinima,
            int horaFim,
            int maxTransbordos,
            Map<String, List<Embarque>> embarques,
            List<Segmento> caminho,
            Set<String> viagensUtilizadas,
            Set<List<Segmento>> resultados) {

        for (Embarque embarque :
                embarques.getOrDefault(origemAtual, List.of())) {

            Viagem viagem = embarque.viagem();

            if (viagensUtilizadas.contains(viagem.tripId())) {
                continue;
            }

            Paragem origem =
                    viagem.paragens().get(embarque.indice());

            int partida = origem.partidaSeg();

            if (partida < horaMinima || partida > horaFim) {
                continue;
            }

            viagensUtilizadas.add(viagem.tripId());

            for (int j = embarque.indice() + 1;
                 j < viagem.paragens().size(); j++) {

                Paragem destino = viagem.paragens().get(j);

                int chegada = destino.chegadaSeg();

                if (chegada < partida || chegada > horaFim) {
                    continue;
                }

                Segmento segmento = new Segmento(
                        viagem.tripId(), origem, destino);

                caminho.add(segmento);

                if (destino.stopId().equals(destinoFinal)) {

                    resultados.add(List.copyOf(caminho));

                } else if (caminho.size() <= maxTransbordos) {

                    procurar(
                            destino.stopId(),
                            destinoFinal,
                            chegada,
                            horaFim,
                            maxTransbordos,
                            embarques,
                            caminho,
                            viagensUtilizadas,
                            resultados
                    );
                    for (var percurso : ligacoes.getOrDefault(destino.stopId(), Map.of()).entrySet()) {
                        if (percurso.getValue() <= horaFim - chegada) {
                            procurar(percurso.getKey(), destinoFinal, chegada + percurso.getValue(),
                                    horaFim, maxTransbordos, embarques, caminho, viagensUtilizadas, resultados);
                        }
                    }
                }

                caminho.remove(caminho.size() - 1);
            }

            viagensUtilizadas.remove(viagem.tripId());
        }
    }

    /**
     * Constrói os segmentos e transbordos da MSG03.
     */
    private ArrayNode construirAlternativas(
            List<List<Segmento>> alternativas) {

        ArrayNode resultado = mapper.createArrayNode();

        int numeroAlternativa = 1;
        int numeroTransbordo = 1;

        for (List<Segmento> caminho : alternativas) {

            ObjectNode alternativa = mapper.createObjectNode();

            alternativa.put("alternativaId",
                    String.format(Locale.ROOT,
                            "ALT-%03d", numeroAlternativa++));

            ArrayNode segmentos = mapper.createArrayNode();
            ArrayNode transbordos = mapper.createArrayNode();

            for (int i = 0; i < caminho.size(); i++) {

                Segmento segmento = caminho.get(i);

                ObjectNode s = mapper.createObjectNode();

                s.put("tripId", segmento.tripId());
                s.put("origemId", segmento.origem().stopId());
                s.put("destinoId", segmento.destino().stopId());
                s.put("horaPartida",
                        segmento.origem().horaPartida());
                s.put("horaChegada",
                        segmento.destino().horaChegada());

                segmentos.add(s);

                if (i > 0) {

                    Segmento anterior = caminho.get(i - 1);

                    ObjectNode t = mapper.createObjectNode();

                    t.put("transbordoId",
                            String.format(Locale.ROOT,
                                    "TR-%03d", numeroTransbordo++));

                    t.put("tripChegadaId", anterior.tripId());
                    t.put("tripPartidaId", segmento.tripId());

                    t.put("paragemChegadaId",
                            anterior.destino().stopId());

                    t.put("paragemPartidaId",
                            segmento.origem().stopId());

                    t.put("horaChegada",
                            anterior.destino().horaChegada());

                    t.put("horaPartida",
                            segmento.origem().horaPartida());

                    transbordos.add(t);
                }
            }

            alternativa.set("segmentos", segmentos);
            alternativa.set("transbordos", transbordos);

            resultado.add(alternativa);
        }

        return resultado;
    }

    private void validarEntrada(JsonNode msg02) {

        if (msg02 == null || !msg02.isObject()
                || msg02.path("sequenceNumber").asInt(-1)
                != SEQUENCIA_ENTRADA) {

            throw new IllegalArgumentException(
                    "Esperada uma MSG02 válida.");
        }

        for (String campo : List.of(
                "messageId", "analysisId", "deadlineAt",
                "schemaVersion", "ofertaVersion",
                "criteriosVersion")) {

            texto(msg02, campo);
        }

        JsonNode payload = msg02.path("payload");
        JsonNode pedido = payload.path("pedido");

        if (!pedido.isObject()
                || !payload.path("servicosAtivos").isArray()) {

            throw new IllegalArgumentException(
                    "Payload da MSG02 inválido.");
        }

        texto(pedido, "origemId");
        texto(pedido, "destinoId");
        texto(pedido, "dataAnalise");

        int inicio = TempoGtfs.paraSegundos(
                texto(pedido, "horaInicio"));

        int fim = TempoGtfs.paraSegundos(
                texto(pedido, "horaFim"));

        JsonNode limite = pedido.path("maxTransbordos");

        if (fim < inicio
                || !limite.isIntegralNumber()
                || !limite.canConvertToInt()
                || limite.asInt() < 0) {

            throw new IllegalArgumentException(
                    "Limites de pesquisa inválidos.");
        }
    }

    private static String texto(JsonNode objeto, String campo) {

        JsonNode valor = objeto.path(campo);

        if (!valor.isTextual() || valor.asText().isBlank()) {

            throw new IllegalArgumentException(
                    "Campo obrigatório ausente: " + campo);
        }

        return valor.asText();
    }
}
