package pt.interlink.classificacao;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.suporte.CriterioAvaliacao;
import pt.interlink.suporte.RepositorioCriterios;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Implementação da lógica de negócio do filtro B4 — Classificação e explicação
 * (COMP05 / objeto 4SRS: {@code CPesquisaLigacoes}).
 *
 * <p>Recebe uma mensagem {@code MSG04} (canal {@code analise.transbordos-avaliados}),
 * classifica cada transbordo em {@code VIAVEL}, {@code INVIAVEL} ou {@code NAO_AVALIAVEL},
 * sinaliza {@code esperaProlongada} segundo a regra RB04 e produz uma justificação legível
 * em português de Portugal na mensagem {@code MSG05} (canal {@code analise.resultados-classificados}).</p>
 *
 * <p>Tal como B3, é uma etapa independente da rota Camel para permitir testes isolados
 * diretamente a partir de {@code exemplos/186-16/MSG04.json}.</p>
 */
public class ClassificadorTransbordosB4 {

    /** Número de sequência esperado na mensagem de entrada (MSG04). */
    public static final int SEQUENCIA_ENTRADA = 4;

    /** Número de sequência atribuído à mensagem de saída (MSG05). */
    public static final int SEQUENCIA_SAIDA = 5;

    /** Classificação atribuída quando há tempo suficiente e percurso verificável. */
    public static final String CLASSIFICACAO_VIAVEL = "VIAVEL";

    /** Classificação atribuída quando o percurso é verificável mas o tempo disponível é insuficiente. */
    public static final String CLASSIFICACAO_INVIAVEL = "INVIAVEL";

    /** Classificação atribuída quando existem lacunas de dados impeditivas (ex.: percurso pedonal desconhecido). */
    public static final String CLASSIFICACAO_NAO_AVALIAVEL = "NAO_AVALIAVEL";

    /** Regra de negócio RB04: distingue viabilidade de espera prolongada. */
    private static final String REGRA_RB04 = "RB04";

    /** Regra de negócio RB05: exige indicação explícita de lacunas de dados. */
    private static final String REGRA_RB05 = "RB05";

    /** Fornecedor de critérios versionados (COMP09), usado para consultar {@code limiarEsperaProlongadaSeg}. */
    private final RepositorioCriterios repositorioCriterios;

    /** Serializador/desserializador JSON (Jackson). */
    private final ObjectMapper mapper;

    /** Relógio UTC usado para preencher {@code timestamp}. */
    private final Clock clock;

    /** Gerador de identificadores únicos para {@code messageId}. */
    private final Supplier<String> geradorMessageId;

    /**
     * Construtor de produção: usa relógio UTC do sistema e UUID aleatório.
     *
     * @param repositorioCriterios fornecedor de critérios versionados (COMP09).
     */
    public ClassificadorTransbordosB4(RepositorioCriterios repositorioCriterios) {
        this(repositorioCriterios, Clock.systemUTC(), () -> UUID.randomUUID().toString());
    }

    /**
     * Construtor completo com injeção de relógio e gerador de IDs para testes determinísticos.
     *
     * @param repositorioCriterios fornecedor de critérios versionados (COMP09).
     * @param clock                relógio UTC para o {@code timestamp}.
     * @param geradorMessageId     função que gera o {@code messageId} da MSG05.
     */
    public ClassificadorTransbordosB4(
            RepositorioCriterios repositorioCriterios,
            Clock clock,
            Supplier<String> geradorMessageId
    ) {
        this.repositorioCriterios = Objects.requireNonNull(repositorioCriterios, "repositorioCriterios é obrigatório");
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
        this.geradorMessageId = Objects.requireNonNull(geradorMessageId, "geradorMessageId é obrigatório");
        this.mapper = new ObjectMapper();
    }

    /**
     * Classifica uma mensagem {@code MSG04} em JSON textual e devolve a {@code MSG05} em JSON compacto.
     *
     * @param msg04Json conteúdo JSON da MSG04.
     * @return conteúdo JSON compacto da MSG05 pronta a publicar em {@code analise.resultados-classificados}.
     * @throws JsonProcessingException se o JSON de entrada for malformado.
     */
    public String classificarJson(String msg04Json) throws JsonProcessingException {
        JsonNode entrada = mapper.readTree(msg04Json);
        ObjectNode saida = classificar(entrada);
        return mapper.writeValueAsString(saida);
    }

    /**
     * Executa a transformação funcional {@code MSG04 -> MSG05}.
     *
     * <p>Conserva todos os metadados do envelope, gera novo {@code messageId}, liga
     * {@code causationId} ao {@code messageId} da MSG04 e atualiza {@code sequenceNumber} para {@code 5}.</p>
     *
     * @param msg04 árvore JSON da MSG04.
     * @return árvore JSON correspondente à MSG05.
     */
    public ObjectNode classificar(JsonNode msg04) {
        validarEntrada(msg04);

        String msg04Id = msg04.path("messageId").asText();
        String analysisId = msg04.path("analysisId").asText();
        String deadlineAt = msg04.path("deadlineAt").asText();
        String schemaVersion = msg04.path("schemaVersion").asText();
        String ofertaVersion = msg04.path("ofertaVersion").asText();
        String criteriosVersion = msg04.path("criteriosVersion").asText();

        // Consulta COMP09 para obter o limiar de espera prolongada desta criteriosVersion
        Optional<CriterioAvaliacao> criterioOpt = repositorioCriterios.obterPorVersao(criteriosVersion);

        ObjectNode msg05 = mapper.createObjectNode();
        msg05.put("messageId", geradorMessageId.get());
        msg05.put("analysisId", analysisId);
        msg05.put("timestamp", Instant.now(clock).truncatedTo(ChronoUnit.SECONDS).toString());
        msg05.put("sequenceNumber", SEQUENCIA_SAIDA);
        msg05.put("causationId", msg04Id);
        msg05.put("deadlineAt", deadlineAt);
        msg05.put("schemaVersion", schemaVersion);
        msg05.put("ofertaVersion", ofertaVersion);
        msg05.put("criteriosVersion", criteriosVersion);

        JsonNode payloadEntrada = msg04.path("payload");
        ObjectNode payloadSaida = mapper.createObjectNode();
        payloadSaida.set("pedido", payloadEntrada.path("pedido").deepCopy());

        ArrayNode alternativasSaida = mapper.createArrayNode();
        for (JsonNode alternativaEntrada : payloadEntrada.path("alternativas")) {
            ObjectNode alternativaSaida = alternativaEntrada.deepCopy();
            ArrayNode transbordosSaida = mapper.createArrayNode();

            for (JsonNode transbordoEntrada : alternativaEntrada.path("transbordos")) {
                ObjectNode transbordoClassificado = classificarTransbordo(transbordoEntrada, criterioOpt);
                transbordosSaida.add(transbordoClassificado);
            }

            alternativaSaida.set("transbordos", transbordosSaida);
            alternativasSaida.add(alternativaSaida);
        }

        payloadSaida.set("alternativas", alternativasSaida);
        msg05.set("payload", payloadSaida);
        return msg05;
    }

    /**
     * Classifica e justifica um único transbordo avaliado em B3, acrescentando os três campos
     * obrigatórios da MSG05: {@code classificacao}, {@code esperaProlongada} e {@code justificacao}.
     *
     * @param transbordoEntrada nó JSON do transbordo vindo da MSG04.
     * @param criterioOpt       critérios da versão em causa (para {@code limiarEsperaProlongadaSeg}).
     * @return novo {@link ObjectNode} com os dados da MSG04 + classificação e explicação de B4.
     */
    private ObjectNode classificarTransbordo(JsonNode transbordoEntrada, Optional<CriterioAvaliacao> criterioOpt) {
        ObjectNode classificado = transbordoEntrada.deepCopy();

        JsonNode tempoDisponivelNo = transbordoEntrada.path("tempoDisponivelSeg");
        if (!tempoDisponivelNo.isNumber()) {
            throw new IllegalArgumentException(
                    "Campo obrigatório 'tempoDisponivelSeg' ausente ou não numérico na MSG04.");
        }
        int tempoDisponivelSeg = tempoDisponivelNo.asInt();
        boolean percursoVerificavel = transbordoEntrada.path("percursoVerificavel").asBoolean(false);
        JsonNode tempoMinimoNo = transbordoEntrada.path("tempoMinimoSeg");
        JsonNode tempoPedonalNo = transbordoEntrada.path("tempoPedonalSeg");
        JsonNode lacunasNo = transbordoEntrada.path("lacunasDados");

        List<String> lacunas = extrairTextos(lacunasNo);

        // Garante que existe um array mutável de regras aplicadas
        ArrayNode regrasAplicadas = classificado.has("regrasAplicadas") && classificado.get("regrasAplicadas").isArray()
                ? (ArrayNode) classificado.get("regrasAplicadas")
                : mapper.createArrayNode();

        // Caso 1: Existe lacuna de dados impeditiva (percurso não verificável, tempos nulos ou critérios ausentes)
        boolean dadosInsuficientes = !percursoVerificavel
                || !lacunas.isEmpty()
                || tempoMinimoNo.isNull() || tempoMinimoNo.isMissingNode()
                || tempoPedonalNo.isNull() || tempoPedonalNo.isMissingNode()
                || criterioOpt.isEmpty();

        if (dadosInsuficientes) {
            adicionarRegraSeAusente(regrasAplicadas, REGRA_RB05);
            classificado.set("regrasAplicadas", regrasAplicadas);
            classificado.put("classificacao", CLASSIFICACAO_NAO_AVALIAVEL);
            // Campo continua obrigatório mesmo quando nulo (secção 3.3 do documento M3)
            classificado.putNull("esperaProlongada");
            classificado.put("justificacao", construirJustificacaoNaoAvaliavel(tempoDisponivelSeg, lacunas));
            return classificado;
        }

        // Caso 2: Todos os dados estão presentes e verificáveis -> aplica RB02, RB03 e RB04
        int tempoMinimoSeg = tempoMinimoNo.asInt();
        int tempoPedonalSeg = tempoPedonalNo.asInt();
        int limiarEsperaSeg = criterioOpt.get().limiarEsperaProlongadaSeg();

        // Tempo total necessário = margem mínima de transbordo + tempo a pé entre paragens distintas (sem dupla contagem)
        int tempoNecessarioSeg = tempoMinimoSeg + tempoPedonalSeg;

        adicionarRegraSeAusente(regrasAplicadas, REGRA_RB04);
        classificado.set("regrasAplicadas", regrasAplicadas);

        if (tempoDisponivelSeg >= tempoNecessarioSeg) {
            // Transbordo viável; RB04 sinaliza espera prolongada se ultrapassar o limiar configurado
            boolean esperaProlongada = tempoDisponivelSeg > limiarEsperaSeg;
            classificado.put("classificacao", CLASSIFICACAO_VIAVEL);
            classificado.put("esperaProlongada", esperaProlongada);
            classificado.put(
                    "justificacao",
                    construirJustificacaoViavel(tempoDisponivelSeg, tempoMinimoSeg, tempoPedonalSeg, limiarEsperaSeg)
            );
        } else {
            // Tempo disponível inferior ao mínimo necessário (inclui eventuais intervalos negativos)
            classificado.put("classificacao", CLASSIFICACAO_INVIAVEL);
            classificado.put("esperaProlongada", false);
            classificado.put(
                    "justificacao",
                    construirJustificacaoInviavel(tempoDisponivelSeg, tempoMinimoSeg, tempoPedonalSeg)
            );
        }

        return classificado;
    }

    /**
     * Gera a justificação para um transbordo viável.
     *
     * <p>Quando o transbordo ocorre na mesma paragem ({@code tempoPedonalSeg == 0}), segue exatamente
     * o formato do exemplo oficial {@code exemplos/186-16/MSG05.json}.</p>
     */
    private String construirJustificacaoViavel(
            int tempoDisponivelSeg,
            int tempoMinimoSeg,
            int tempoPedonalSeg,
            int limiarEsperaSeg
    ) {
        if (tempoPedonalSeg == 0) {
            return String.format(
                    "%d segundos disponíveis; mínimo de %d segundos e limiar de espera de %d segundos.",
                    tempoDisponivelSeg, tempoMinimoSeg, limiarEsperaSeg
            );
        }
        return String.format(
                "%d segundos disponíveis; mínimo de %d segundos acrescido de %d segundos de percurso pedonal e limiar de espera de %d segundos.",
                tempoDisponivelSeg, tempoMinimoSeg, tempoPedonalSeg, limiarEsperaSeg
        );
    }

    /** Gera a justificação para um transbordo inviável por tempo insuficiente. */
    private String construirJustificacaoInviavel(int tempoDisponivelSeg, int tempoMinimoSeg, int tempoPedonalSeg) {
        if (tempoPedonalSeg == 0) {
            return String.format(
                    "Transbordo inviável: %d segundos disponíveis, inferior ao mínimo exigido de %d segundos.",
                    tempoDisponivelSeg, tempoMinimoSeg
            );
        }
        int totalNecessario = tempoMinimoSeg + tempoPedonalSeg;
        return String.format(
                "Transbordo inviável: %d segundos disponíveis, inferior aos %d segundos necessários (%d segundos de mínimo e %d segundos pedonais).",
                tempoDisponivelSeg, totalNecessario, tempoMinimoSeg, tempoPedonalSeg
        );
    }

    /** Gera a justificação explícita quando faltam dados verificáveis (RB05). */
    private String construirJustificacaoNaoAvaliavel(int tempoDisponivelSeg, List<String> lacunas) {
        String detalheLacunas = lacunas.isEmpty() ? "DADOS_INSUFICIENTES" : String.join(", ", lacunas);
        return String.format(
                "Transbordo não avaliável (%d segundos disponíveis): dados insuficientes (%s).",
                tempoDisponivelSeg, detalheLacunas
        );
    }

    /** Adiciona um código de regra ao array apenas se ainda não estiver presente. */
    private void adicionarRegraSeAusente(ArrayNode regras, String codigoRegra) {
        for (JsonNode item : regras) {
            if (codigoRegra.equals(item.asText())) {
                return;
            }
        }
        regras.add(codigoRegra);
    }

    /** Converte um array JSON de strings numa lista Java. */
    private List<String> extrairTextos(JsonNode arrayNode) {
        List<String> lista = new ArrayList<>();
        if (arrayNode != null && arrayNode.isArray()) {
            for (JsonNode item : arrayNode) {
                lista.add(item.asText());
            }
        }
        return lista;
    }

    /** Valida a estrutura mínima da mensagem MSG04 antes da classificação. */
    private void validarEntrada(JsonNode msg04) {
        if (msg04 == null || !msg04.isObject()) {
            throw new IllegalArgumentException("MSG04 inválida: o documento raiz tem de ser um objeto JSON.");
        }
        if (msg04.path("sequenceNumber").asInt(-1) != SEQUENCIA_ENTRADA) {
            throw new IllegalArgumentException(
                    "MSG04 inválida: esperado sequenceNumber=" + SEQUENCIA_ENTRADA
                            + ", recebido " + msg04.path("sequenceNumber").asText()
            );
        }
        if (msg04.path("analysisId").asText().isBlank() || msg04.path("messageId").asText().isBlank()) {
            throw new IllegalArgumentException("MSG04 inválida: analysisId e messageId são obrigatórios.");
        }
        if (!msg04.path("payload").path("alternativas").isArray()) {
            throw new IllegalArgumentException("MSG04 inválida: payload.alternativas tem de ser um array.");
        }
    }
}
