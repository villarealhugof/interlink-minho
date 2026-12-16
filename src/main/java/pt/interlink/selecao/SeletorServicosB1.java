package pt.interlink.selecao;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.suporte.RepositorioOfertaGtfs;
import pt.interlink.suporte.RepositorioOfertaGtfs.HorarioParagem;
import pt.interlink.suporte.RepositorioOfertaGtfs.Viagem;
import pt.interlink.suporte.TempoGtfs;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import pt.interlink.suporte.ConfiguracaoPipeline;
import java.util.function.Supplier;

/**
 * Implementação da lógica de negócio do filtro B1 — Seleção de serviços ativos
 * (COMP02 / objeto 4SRS: {@code CCalendarioOferta}).
 *
 * <p>Recebe uma mensagem {@code MSG01} (canal {@code analise.pedido}), consulta a oferta GTFS
 * em COMP07 ({@link RepositorioOfertaGtfs}) e produz uma mensagem {@code MSG02}
 * (canal {@code analise.servicos-ativos}).</p>
 *
 * <p>Regra de seleção ("conjunto de viagens que operam no período em análise", documento M3):</p>
 * <ol>
 *   <li>o serviço da viagem está ativo em {@code dataAnalise} (calendário e exceções);</li>
 *   <li>a viagem tem pelo menos uma paragem com hora de chegada ou de partida entre
 *       {@code horaInicio} e {@code horaFim} (inclusive);</li>
 *   <li>a viagem é enviada completa, com todas as paragens ordenadas por {@code sequencia},
 *       para que B2 disponha de toda a informação da viagem.</li>
 * </ol>
 *
 * <p>Idempotência (secção 4.4 do documento M3, "repetição já concluída: confirmar consumo sem
 * repetir efeitos"): é mantido um registo dos {@code messageId} de MSG01 já processados. Uma
 * reentrega da mesma MSG01 devolve exatamente a mesma MSG02, sem nova seleção. Neste protótipo
 * o registo é em memória; o registo persistente em PostgreSQL corresponde à tarefa 26.</p>
 *
 * <p>Está separada da rota Apache Camel para poder ser testada diretamente com
 * {@code exemplos/186-16/MSG01.json} antes de ligar Kafka.</p>
 */
public class SeletorServicosB1 {

    /** Número de sequência esperado na mensagem de entrada (MSG01). */
    public static final int SEQUENCIA_ENTRADA = 1;

    /** Número de sequência atribuído à mensagem de saída (MSG02). */
    public static final int SEQUENCIA_SAIDA = 2;

    /** Oferta GTFS (COMP07 / DOfertaGTFS). */
    private final java.util.function.Function<String, RepositorioOfertaGtfs> resolver;

    /** Serializador/desserializador JSON (Jackson). */
    private final ObjectMapper mapper;

    /** Relógio UTC usado para preencher {@code timestamp}; injetável para testes determinísticos. */
    private final Clock clock;

    /** Gerador de identificadores únicos para {@code messageId}; injetável para testes determinísticos. */
    private final Supplier<String> geradorMessageId;

    /** Registo de idempotência: messageId da MSG01 já processada → MSG02 produzida. */
    private static final int CAPACIDADE = ConfiguracaoPipeline.inteiroPositivo("B1_CACHE_ENTRADAS", 8);
    private final Map<String, ObjectNode> processadas = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ObjectNode> anterior) {
                    return size() > CAPACIDADE;
                }
            });

    /**
     * Construtor de produção: usa o relógio UTC do sistema e UUID aleatório para cada {@code messageId}.
     *
     * @param oferta oferta GTFS carregada (COMP07).
     */
    public SeletorServicosB1(RepositorioOfertaGtfs oferta) {
        this(oferta, Clock.systemUTC(), () -> UUID.randomUUID().toString());
    }

    /**
     * Construtor completo que permite injetar {@link Clock} e gerador de {@code messageId} em testes.
     */
    public SeletorServicosB1(RepositorioOfertaGtfs oferta, Clock clock, Supplier<String> geradorMessageId) {
        this(clock, geradorMessageId, v -> oferta);
        Objects.requireNonNull(oferta, "oferta é obrigatória");
    }

    public SeletorServicosB1(Clock clock, Supplier<String> geradorMessageId,
                             java.util.function.Function<String, RepositorioOfertaGtfs> resolver) {
        this.resolver = Objects.requireNonNull(resolver);
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
        this.geradorMessageId = Objects.requireNonNull(geradorMessageId, "geradorMessageId é obrigatório");
        this.mapper = new ObjectMapper();
    }

    /**
     * Seleciona os serviços ativos a partir de uma MSG01 em JSON e devolve a MSG02 em JSON.
     *
     * <p>A saída é escrita em JSON compacto (sem indentação): para o pedido de referência
     * (2026-06-15, 08:00–09:00) a MSG02 tem cerca de 770 KB, abaixo do limite por omissão
     * do Kafka (1 MB por mensagem).</p>
     *
     * @param msg01Json conteúdo JSON da MSG01.
     * @return conteúdo JSON da MSG02 pronta a publicar em {@code analise.servicos-ativos}.
     * @throws JsonProcessingException se o JSON de entrada for malformado.
     */
    public String selecionarJson(String msg01Json) throws JsonProcessingException {
        JsonNode entrada = mapper.readTree(msg01Json);
        return mapper.writeValueAsString(selecionarInterno(entrada));
    }

    /**
     * Executa a transformação funcional {@code MSG01 -> MSG02}.
     *
     * <p>Regras de envelope:</p>
     * <ul>
     *   <li>{@code analysisId}, {@code deadlineAt}, {@code schemaVersion}, {@code ofertaVersion}
     *       e {@code criteriosVersion} são copiados sem alteração;</li>
     *   <li>{@code messageId} recebe um novo identificador; {@code causationId} é o {@code messageId}
     *       da MSG01; {@code sequenceNumber} passa a {@code 2};</li>
     *   <li>{@code payload.pedido} é uma cópia do payload da MSG01.</li>
     * </ul>
     *
     * @param msg01 árvore JSON da MSG01.
     * @return árvore JSON correspondente à MSG02 (cópia; alterá-la não afeta o registo).
     */
    public ObjectNode selecionar(JsonNode msg01) {
        return selecionarInterno(msg01).deepCopy();
    }

    private ObjectNode selecionarInterno(JsonNode msg01) {
        RepositorioOfertaGtfs oferta = validarEntrada(msg01);

        String msg01Id = msg01.path("messageId").asText();
        ObjectNode msg02 = processadas.computeIfAbsent(msg01Id, id -> construirMsg02(msg01, oferta));
        return msg02;
    }

    /** Constrói a MSG02 (chamado apenas na primeira receção de cada MSG01). */
    private ObjectNode construirMsg02(JsonNode msg01, RepositorioOfertaGtfs oferta) {
        JsonNode pedido = msg01.path("payload");
        LocalDate dataAnalise = LocalDate.parse(pedido.path("dataAnalise").asText());
        int inicioSeg = TempoGtfs.paraSegundos(pedido.path("horaInicio").asText());
        int fimSeg = TempoGtfs.paraSegundos(pedido.path("horaFim").asText());

        // Envelope
        ObjectNode msg02 = mapper.createObjectNode();
        msg02.put("messageId", geradorMessageId.get());
        msg02.put("analysisId", msg01.path("analysisId").asText());
        msg02.put("timestamp", Instant.now(clock).truncatedTo(ChronoUnit.SECONDS).toString());
        msg02.put("sequenceNumber", SEQUENCIA_SAIDA);
        msg02.put("causationId", msg01.path("messageId").asText());
        msg02.put("deadlineAt", msg01.path("deadlineAt").asText());
        msg02.put("schemaVersion", msg01.path("schemaVersion").asText());
        msg02.put("ofertaVersion", msg01.path("ofertaVersion").asText());
        msg02.put("criteriosVersion", msg01.path("criteriosVersion").asText());

        // Payload
        ObjectNode payload = mapper.createObjectNode();
        payload.set("pedido", pedido.deepCopy());

        Set<String> servicosAtivos = oferta.servicosAtivos(dataAnalise);
        ArrayNode viagensSaida = mapper.createArrayNode();

        for (Viagem viagem : oferta.viagens()) {
            if (!servicosAtivos.contains(viagem.serviceId())) {
                continue;
            }
            List<HorarioParagem> paragens = oferta.paragensDaViagem(viagem.tripId());
            if (!temParagemNoPeriodo(paragens, inicioSeg, fimSeg)) {
                continue;
            }

            ObjectNode viagemSaida = mapper.createObjectNode();
            viagemSaida.put("tripId", viagem.tripId());
            viagemSaida.put("routeId", viagem.routeId());
            viagemSaida.put("serviceId", viagem.serviceId());

            ArrayNode paragensSaida = mapper.createArrayNode();
            for (HorarioParagem p : paragens) {
                ObjectNode paragem = mapper.createObjectNode();
                paragem.put("stopId", p.stopId());
                paragem.put("sequencia", p.sequencia());
                paragem.put("horaChegada", p.horaChegada());
                paragem.put("horaPartida", p.horaPartida());
                paragensSaida.add(paragem);
            }
            viagemSaida.set("paragens", paragensSaida);
            viagensSaida.add(viagemSaida);
        }

        payload.set("servicosAtivos", viagensSaida);
        msg02.set("payload", payload);
        return msg02;
    }

    /** Verdadeiro se alguma paragem tiver chegada ou partida dentro de [inicio, fim] (inclusive). */
    private static boolean temParagemNoPeriodo(List<HorarioParagem> paragens, int inicioSeg, int fimSeg) {
        for (HorarioParagem p : paragens) {
            int chegada = TempoGtfs.paraSegundos(p.horaChegada());
            int partida = TempoGtfs.paraSegundos(p.horaPartida());
            if ((chegada >= inicioSeg && chegada <= fimSeg) || (partida >= inicioSeg && partida <= fimSeg)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Valida os pressupostos mínimos do contrato de entrada da MSG01 antes de processar.
     *
     * @throws IllegalArgumentException se faltar um campo obrigatório, a sequência não for 1
     *                                  ou a versão da oferta pedida não for a carregada em COMP07.
     */
    private RepositorioOfertaGtfs validarEntrada(JsonNode msg01) {
        if (msg01 == null || !msg01.isObject()) {
            throw new IllegalArgumentException("MSG01 inválida: o documento raiz tem de ser um objeto JSON.");
        }
        if (msg01.path("sequenceNumber").asInt(-1) != SEQUENCIA_ENTRADA) {
            throw new IllegalArgumentException(
                    "MSG01 inválida: esperado sequenceNumber=" + SEQUENCIA_ENTRADA
                            + ", recebido " + msg01.path("sequenceNumber").asText()
            );
        }
        if (msg01.path("analysisId").asText().isBlank() || msg01.path("messageId").asText().isBlank()) {
            throw new IllegalArgumentException("MSG01 inválida: analysisId e messageId são obrigatórios.");
        }
        JsonNode payload = msg01.path("payload");
        for (String campo : new String[]{"dataAnalise", "horaInicio", "horaFim"}) {
            if (payload.path(campo).asText().isBlank()) {
                throw new IllegalArgumentException("MSG01 inválida: payload." + campo + " é obrigatório.");
            }
        }
        try {
            LocalDate.parse(payload.path("dataAnalise").asText());
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException(
                    "MSG01 inválida: payload.dataAnalise malformada (" + payload.path("dataAnalise").asText() + ").", e
            );
        }
        int inicioSeg = TempoGtfs.paraSegundos(payload.path("horaInicio").asText());
        int fimSeg = TempoGtfs.paraSegundos(payload.path("horaFim").asText());
        if (fimSeg < inicioSeg) {
            throw new IllegalArgumentException(
                    "MSG01 inválida: payload.horaFim (" + payload.path("horaFim").asText()
                            + ") é anterior a payload.horaInicio (" + payload.path("horaInicio").asText() + ")."
            );
        }
        String ofertaPedida = msg01.path("ofertaVersion").asText();
        RepositorioOfertaGtfs oferta = resolver.apply(ofertaPedida);
        if (!ofertaPedida.equals(oferta.ofertaVersion())) {
            throw new IllegalArgumentException("MSG01 pede ofertaVersion=" + ofertaPedida
                    + ", mas COMP07 tem carregada " + oferta.ofertaVersion() + ".");
        }
        return oferta;
    }
}
