package pt.interlink.avaliacao;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.suporte.CriterioAvaliacao;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;
import pt.interlink.suporte.ResultadoPedonal;
import pt.interlink.suporte.TempoGtfs;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Implementação da lógica de negócio do filtro B3 — Avaliação de transbordos
 * (COMP04 / objeto 4SRS: {@code CAvaliacaoTransbordo}).
 *
 * <p>Recebe uma mensagem {@code MSG03} (canal {@code analise.alternativas-candidatas}),
 * enriquece cada transbordo com as métricas temporais e geográficas consultadas em
 * COMP08 ({@link RepositorioGeografiaPedonal}) e COMP09 ({@link RepositorioCriterios}),
 * e produz uma mensagem {@code MSG04} (canal {@code analise.transbordos-avaliados}).</p>
 *
 * <p>Está intencionalmente separada da rota Apache Camel para poder ser testada diretamente
 * com ficheiros JSON locais (ex.: {@code exemplos/186-16/MSG03.json}) antes de ligar Kafka.</p>
 */
public class AvaliadorTransbordosB3 {

    /** Número de sequência esperado na mensagem de entrada (MSG03). */
    public static final int SEQUENCIA_ENTRADA = 3;

    /** Número de sequência atribuído à mensagem de saída (MSG04). */
    public static final int SEQUENCIA_SAIDA = 4;

    /** Código de lacuna usado quando a versão dos critérios pedida não existe em COMP09. */
    public static final String LACUNA_CRITERIOS_NAO_ENCONTRADOS = "CRITERIOS_NAO_ENCONTRADOS";

    /** Referência à regra de negócio RB02 (avaliação temporal e margem de transbordo). */
    private static final String REGRA_RB02 = "RB02";

    /** Referência à regra de negócio RB03 (evitar dupla contabilização da deslocação pedonal). */
    private static final String REGRA_RB03 = "RB03";

    /** Fornecedor de critérios versionados (COMP09 / DCriteriosVersionados). */
    private final RepositorioCriterios repositorioCriterios;

    /** Fornecedor de informação geográfica e pedonal (COMP08 / DGeografia). */
    private final RepositorioGeografiaPedonal repositorioGeografia;

    /** Serializador/desserializador JSON (Jackson). */
    private final ObjectMapper mapper;

    /** Relógio UTC usado para preencher {@code timestamp}; injetável para testes determinísticos. */
    private final Clock clock;

    /** Gerador de identificadores únicos para {@code messageId}; injetável para testes determinísticos. */
    private final Supplier<String> geradorMessageId;

    /**
     * Construtor de produção: usa o relógio UTC do sistema e UUID aleatório para cada {@code messageId}.
     *
     * @param repositorioCriterios fornecedor de critérios versionados (COMP09).
     * @param repositorioGeografia fornecedor de percursos pedonais verificáveis (COMP08).
     */
    public AvaliadorTransbordosB3(
            RepositorioCriterios repositorioCriterios,
            RepositorioGeografiaPedonal repositorioGeografia
    ) {
        this(repositorioCriterios, repositorioGeografia, Clock.systemUTC(), () -> UUID.randomUUID().toString());
    }

    /**
     * Construtor completo que permite injetar {@link Clock} e gerador de {@code messageId} em testes.
     *
     * @param repositorioCriterios fornecedor de critérios versionados (COMP09).
     * @param repositorioGeografia fornecedor de percursos pedonais verificáveis (COMP08).
     * @param clock                relógio UTC para geração do {@code timestamp}.
     * @param geradorMessageId     função que gera o {@code messageId} único da MSG04.
     */
    public AvaliadorTransbordosB3(
            RepositorioCriterios repositorioCriterios,
            RepositorioGeografiaPedonal repositorioGeografia,
            Clock clock,
            Supplier<String> geradorMessageId
    ) {
        this.repositorioCriterios = Objects.requireNonNull(repositorioCriterios, "repositorioCriterios é obrigatório");
        this.repositorioGeografia = Objects.requireNonNull(repositorioGeografia, "repositorioGeografia é obrigatório");
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
        this.geradorMessageId = Objects.requireNonNull(geradorMessageId, "geradorMessageId é obrigatório");
        this.mapper = new ObjectMapper();
    }

    /**
     * Avalia uma mensagem {@code MSG03} em formato JSON textual e devolve a {@code MSG04} em JSON formatado.
     *
     * @param msg03Json conteúdo JSON da MSG03.
     * @return conteúdo JSON da MSG04 pronta a publicar em {@code analise.transbordos-avaliados}.
     * @throws JsonProcessingException se o JSON de entrada for malformado.
     */
    public String avaliarJson(String msg03Json) throws JsonProcessingException {
        JsonNode entrada = mapper.readTree(msg03Json);
        ObjectNode saida = avaliar(entrada);
        return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(saida);
    }

    /**
     * Executa a transformação funcional {@code MSG03 -> MSG04}.
     *
     * <p>Regras de envelope garantidas (Desafio 3 e 4 do M3):</p>
     * <ul>
     *   <li>{@code analysisId}, {@code deadlineAt}, {@code schemaVersion}, {@code ofertaVersion}
     *       e {@code criteriosVersion} são copiados sem alteração.</li>
     *   <li>{@code messageId} recebe um novo identificador único; {@code causationId} referencia o
     *       {@code messageId} da MSG03; {@code sequenceNumber} passa a {@code 4}.</li>
     *   <li>Ligações diretas ({@code transbordos: []}) são preservadas intactas.</li>
     * </ul>
     *
     * @param msg03 árvore JSON da MSG03.
     * @return árvore JSON correspondente à MSG04.
     */
    public ObjectNode avaliar(JsonNode msg03) {
        validarEntrada(msg03);

        // Metadados do envelope conservados ao longo da pipeline
        String msg03Id = msg03.path("messageId").asText();
        String analysisId = msg03.path("analysisId").asText();
        String deadlineAt = msg03.path("deadlineAt").asText();
        String schemaVersion = msg03.path("schemaVersion").asText();
        String ofertaVersion = msg03.path("ofertaVersion").asText();
        String criteriosVersion = msg03.path("criteriosVersion").asText();

        // Consulta COMP09 para obter os parâmetros correspondentes à criteriosVersion do pedido
        Optional<CriterioAvaliacao> criterioOpt = repositorioCriterios.obterPorVersao(criteriosVersion);

        // Constrói o novo envelope da MSG04
        ObjectNode msg04 = mapper.createObjectNode();
        msg04.put("messageId", geradorMessageId.get());
        msg04.put("analysisId", analysisId);
        msg04.put("timestamp", Instant.now(clock).truncatedTo(ChronoUnit.SECONDS).toString());
        msg04.put("sequenceNumber", SEQUENCIA_SAIDA);
        msg04.put("causationId", msg03Id);
        msg04.put("deadlineAt", deadlineAt);
        msg04.put("schemaVersion", schemaVersion);
        msg04.put("ofertaVersion", ofertaVersion);
        msg04.put("criteriosVersion", criteriosVersion);

        // Constrói o payload conservando 'pedido' e avaliando os transbordos de cada alternativa
        JsonNode payloadEntrada = msg03.path("payload");
        ObjectNode payloadSaida = mapper.createObjectNode();
        payloadSaida.set("pedido", payloadEntrada.path("pedido").deepCopy());

        ArrayNode alternativasSaida = mapper.createArrayNode();
        for (JsonNode alternativaEntrada : payloadEntrada.path("alternativas")) {
            ObjectNode alternativaSaida = alternativaEntrada.deepCopy();
            ArrayNode transbordosSaida = mapper.createArrayNode();

            for (JsonNode transbordoEntrada : alternativaEntrada.path("transbordos")) {
                ObjectNode transbordoAvaliado = avaliarTransbordo(transbordoEntrada, ofertaVersion, criterioOpt);
                transbordosSaida.add(transbordoAvaliado);
            }

            alternativaSaida.set("transbordos", transbordosSaida);
            alternativasSaida.add(alternativaSaida);
        }

        payloadSaida.set("alternativas", alternativasSaida);
        msg04.set("payload", payloadSaida);
        return msg04;
    }

    /**
     * Avalia um único transbordo, adicionando os sete campos obrigatórios da MSG04:
     * {@code tempoDisponivelSeg}, {@code tempoMinimoSeg}, {@code tempoPedonalSeg},
     * {@code percursoVerificavel}, {@code lacunasDados}, {@code regrasAplicadas} e {@code fontes}.
     *
     * @param transbordoEntrada nó JSON do transbordo vindo da MSG03.
     * @param ofertaVersion     versão da oferta GTFS (para rastreabilidade em {@code fontes}).
     * @param criterioOpt       critérios carregados de COMP09 (ou vazio se a versão não existir).
     * @return novo {@link ObjectNode} com os dados originais + avaliação de B3.
     */
    private ObjectNode avaliarTransbordo(
            JsonNode transbordoEntrada,
            String ofertaVersion,
            Optional<CriterioAvaliacao> criterioOpt
    ) {
        ObjectNode avaliado = transbordoEntrada.deepCopy();

        // 1. Cálculo temporal: diferença entre partida da 2.ª viagem e chegada da 1.ª (suporta horas >= 24)
        String horaChegada = transbordoEntrada.path("horaChegada").asText();
        String horaPartida = transbordoEntrada.path("horaPartida").asText();
        int tempoDisponivelSeg = TempoGtfs.diferencaSegundos(horaChegada, horaPartida);

        // 2. Consulta geográfica/pedonal em COMP08
        String paragemChegadaId = transbordoEntrada.path("paragemChegadaId").asText();
        String paragemPartidaId = transbordoEntrada.path("paragemPartidaId").asText();
        ResultadoPedonal pedonal = repositorioGeografia.consultarPercurso(paragemChegadaId, paragemPartidaId);

        // 3. Registo explícito de lacunas de dados (sem inventar valores em falta)
        ArrayNode lacunasDados = mapper.createArrayNode();
        if (!pedonal.percursoVerificavel() && pedonal.codigoLacuna() != null) {
            lacunasDados.add(pedonal.codigoLacuna());
        }

        // 4. Preenchimento de tempoDisponivelSeg, tempoMinimoSeg (nullable) e tempoPedonalSeg (nullable)
        avaliado.put("tempoDisponivelSeg", tempoDisponivelSeg);

        if (criterioOpt.isPresent()) {
            avaliado.put("tempoMinimoSeg", criterioOpt.get().tempoMinimoSeg());
        } else {
            // Campo continua obrigatório mesmo quando nulo (secção 3.3 do documento M3)
            avaliado.putNull("tempoMinimoSeg");
            lacunasDados.add(LACUNA_CRITERIOS_NAO_ENCONTRADOS);
        }

        if (pedonal.tempoPedonalSeg() != null) {
            avaliado.put("tempoPedonalSeg", pedonal.tempoPedonalSeg());
        } else {
            avaliado.putNull("tempoPedonalSeg");
        }

        avaliado.put("percursoVerificavel", pedonal.percursoVerificavel());
        avaliado.set("lacunasDados", lacunasDados);

        // 5. Regras de negócio aplicadas em B3 (RB02: margem temporal; RB03: sem dupla contabilização pedonal)
        ArrayNode regrasAplicadas = mapper.createArrayNode();
        regrasAplicadas.add(REGRA_RB02);
        regrasAplicadas.add(REGRA_RB03);
        avaliado.set("regrasAplicadas", regrasAplicadas);

        // 6. Fontes utilizadas na avaliação (RB07 / RNF04)
        ArrayNode fontes = mapper.createArrayNode();
        if (!ofertaVersion.isBlank()) {
            fontes.add(ofertaVersion);
        }
        criterioOpt.ifPresent(c -> fontes.add(c.fonteId()));
        if (pedonal.fonteGeografica() != null && !pedonal.fonteGeografica().isBlank()) {
            fontes.add(pedonal.fonteGeografica());
        }
        avaliado.set("fontes", fontes);

        return avaliado;
    }

    /**
     * Valida os pressupostos mínimos do contrato de entrada da MSG03 antes de processar.
     *
     * @param msg03 árvore JSON a validar.
     * @throws IllegalArgumentException se faltar um campo estrutural obrigatório ou a sequência não for 3.
     */
    private void validarEntrada(JsonNode msg03) {
        if (msg03 == null || !msg03.isObject()) {
            throw new IllegalArgumentException("MSG03 inválida: o documento raiz tem de ser um objeto JSON.");
        }
        if (msg03.path("sequenceNumber").asInt(-1) != SEQUENCIA_ENTRADA) {
            throw new IllegalArgumentException(
                    "MSG03 inválida: esperado sequenceNumber=" + SEQUENCIA_ENTRADA
                            + ", recebido " + msg03.path("sequenceNumber").asText()
            );
        }
        if (msg03.path("analysisId").asText().isBlank() || msg03.path("messageId").asText().isBlank()) {
            throw new IllegalArgumentException("MSG03 inválida: analysisId e messageId são obrigatórios.");
        }
        if (!msg03.path("payload").path("alternativas").isArray()) {
            throw new IllegalArgumentException("MSG03 inválida: payload.alternativas tem de ser um array.");
        }
    }
}
