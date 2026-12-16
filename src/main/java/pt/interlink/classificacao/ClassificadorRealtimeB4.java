package pt.interlink.classificacao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.suporte.CriterioAvaliacao;
import pt.interlink.suporte.RepositorioCriterios;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Extensão de COMP05 / Filtro B4 para o Incremento 2 — Classificação e explicação
 * comparativa (planeado vs. previsto em GTFS Realtime, requisitos RF14 e RF15).
 *
 * <p>Aplica exatamente a mesma {@code criteriosVersion} aos dois intervalos produzidos por
 * {@link pt.interlink.avaliacao.AvaliadorRealtimeB3}, preservando sempre a classificação
 * planeada. Quando os dados operacionais são insuficientes ou ambíguos, mantém a análise
 * planeada intacta, deixa {@code classificacaoPrevista} a {@code null} e explica
 * explicitamente que não há dados operacionais suficientes para a reavaliação.</p>
 */
public class ClassificadorRealtimeB4 {

    /** Fornecedor de critérios versionados (COMP09). */
    private final RepositorioCriterios repositorioCriterios;

    /** Serializador JSON (Jackson). */
    private final ObjectMapper mapper;

    /**
     * Construtor principal da extensão Realtime de B4.
     *
     * @param repositorioCriterios fornecedor de critérios versionados (COMP09).
     */
    public ClassificadorRealtimeB4(RepositorioCriterios repositorioCriterios) {
        this.repositorioCriterios = Objects.requireNonNull(repositorioCriterios, "repositorioCriterios é obrigatório");
        this.mapper = new ObjectMapper();
    }

    /**
     * Classifica o intervalo planeado e (quando disponível) o intervalo previsto,
     * devolvendo um documento JSON completo pronto para persistência em COMP06.
     *
     * @param avaliacaoRealtime nó JSON produzido por {@code AvaliadorRealtimeB3}.
     * @return novo {@link ObjectNode} com as duas classificações e a explicação comparativa.
     */
    public ObjectNode classificar(JsonNode avaliacaoRealtime) {
        Objects.requireNonNull(avaliacaoRealtime, "avaliacaoRealtime é obrigatória");

        ObjectNode saida = avaliacaoRealtime.deepCopy();

        String criteriosVersion = avaliacaoRealtime.path("criteriosVersion").asText();
        Optional<CriterioAvaliacao> criterioOpt = repositorioCriterios.obterPorVersao(criteriosVersion);

        boolean percursoVerificavel = avaliacaoRealtime.path("percursoVerificavel").asBoolean(false);
        JsonNode tempoMinimoNo = avaliacaoRealtime.path("tempoMinimoSeg");
        JsonNode tempoPedonalNo = avaliacaoRealtime.path("tempoPedonalSeg");
        boolean lacunasBase = !percursoVerificavel
                || tempoMinimoNo.isNull() || tempoMinimoNo.isMissingNode()
                || tempoPedonalNo.isNull() || tempoPedonalNo.isMissingNode()
                || criterioOpt.isEmpty()
                || (avaliacaoRealtime.path("lacunasDados").isArray() && !avaliacaoRealtime.path("lacunasDados").isEmpty());

        JsonNode tempoPlaneadoNo = avaliacaoRealtime.path("tempoPlaneadoSeg");
        if (!tempoPlaneadoNo.isNumber()) {
            throw new IllegalArgumentException(
                    "Campo obrigatório 'tempoPlaneadoSeg' ausente ou não numérico na avaliação Realtime.");
        }
        int tempoPlaneadoSeg = tempoPlaneadoNo.asInt();
        boolean dadosOperacionaisSuficientes = avaliacaoRealtime.path("dadosOperacionaisSuficientes").asBoolean(false);
        String instanteCaptura = avaliacaoRealtime.path("instanteCaptura").asText();

        // 1. Classificação do cenário planeado (sempre calculada e preservada)
        ResultadoSimples planeado = classificarIntervalo(
                tempoPlaneadoSeg, lacunasBase, tempoMinimoNo, tempoPedonalNo, criterioOpt
        );
        saida.put("classificacaoPlaneada", planeado.classificacao());
        if (planeado.esperaProlongada() != null) {
            saida.put("esperaProlongadaPlaneada", planeado.esperaProlongada());
        } else {
            saida.putNull("esperaProlongadaPlaneada");
        }

        // 2. Classificação do cenário previsto (apenas quando os dados operacionais são suficientes)
        if (!dadosOperacionaisSuficientes || avaliacaoRealtime.path("tempoPrevistoSeg").isNull()) {
            saida.putNull("classificacaoPrevista");
            saida.putNull("esperaProlongadaPrevista");
            saida.put("justificacaoComparativa", construirJustificacaoSemDadosOperacionais(
                    planeado.classificacao(),
                    tempoPlaneadoSeg,
                    extrairTextos(avaliacaoRealtime.path("motivosIndisponibilidadeOperacional")),
                    instanteCaptura
            ));
            return saida;
        }

        JsonNode tempoPrevistoNo = avaliacaoRealtime.path("tempoPrevistoSeg");
        if (!tempoPrevistoNo.isNumber()) {
            throw new IllegalArgumentException(
                    "Campo 'tempoPrevistoSeg' deve ser numérico quando dadosOperacionaisSuficientes é true.");
        }
        int tempoPrevistoSeg = tempoPrevistoNo.asInt();
        ResultadoSimples previsto = classificarIntervalo(
                tempoPrevistoSeg, lacunasBase, tempoMinimoNo, tempoPedonalNo, criterioOpt
        );

        saida.put("classificacaoPrevista", previsto.classificacao());
        if (previsto.esperaProlongada() != null) {
            saida.put("esperaProlongadaPrevista", previsto.esperaProlongada());
        } else {
            saida.putNull("esperaProlongadaPrevista");
        }

        if (lacunasBase) {
            List<String> lacunas = extrairTextos(avaliacaoRealtime.path("lacunasDados"));
            String detalheLacunas = lacunas.isEmpty() ? "DADOS_BASE_INCOMPLETOS" : String.join(", ", lacunas);
            saida.put("justificacaoComparativa", String.format(
                    "Planeado: %d s (%s). Previsto na captura %s: %d s (%s — avaliação impossível devido a lacunas nos dados base: %s).",
                    tempoPlaneadoSeg, planeado.classificacao(), instanteCaptura, tempoPrevistoSeg,
                    previsto.classificacao(), detalheLacunas
            ));
            return saida;
        }

        int tempoMinimoSeg = tempoMinimoNo.isNumber() ? tempoMinimoNo.asInt() : 0;
        int tempoPedonalSeg = tempoPedonalNo.isNumber() ? tempoPedonalNo.asInt() : 0;
        int tempoNecessarioSeg = tempoMinimoSeg + tempoPedonalSeg;

        saida.put("justificacaoComparativa", construirJustificacaoComparativa(
                tempoPlaneadoSeg,
                planeado.classificacao(),
                tempoPrevistoSeg,
                previsto.classificacao(),
                tempoNecessarioSeg,
                criterioOpt.map(CriterioAvaliacao::limiarEsperaProlongadaSeg).orElse(0),
                instanteCaptura
        ));

        return saida;
    }

    /** Record auxiliar interno para agrupar classificação e sinalização de espera prolongada. */
    private record ResultadoSimples(String classificacao, Boolean esperaProlongada) {
    }

    /** Aplica os critérios da mesma versão a um intervalo (planeado ou previsto). */
    private ResultadoSimples classificarIntervalo(
            int intervaloSeg,
            boolean lacunasBase,
            JsonNode tempoMinimoNo,
            JsonNode tempoPedonalNo,
            Optional<CriterioAvaliacao> criterioOpt
    ) {
        if (lacunasBase) {
            return new ResultadoSimples(ClassificadorTransbordosB4.CLASSIFICACAO_NAO_AVALIAVEL, null);
        }
        int tempoNecessarioSeg = tempoMinimoNo.asInt() + tempoPedonalNo.asInt();
        int limiarEsperaSeg = criterioOpt.get().limiarEsperaProlongadaSeg();

        if (intervaloSeg >= tempoNecessarioSeg) {
            return new ResultadoSimples(
                    ClassificadorTransbordosB4.CLASSIFICACAO_VIAVEL,
                    intervaloSeg > limiarEsperaSeg
            );
        }
        return new ResultadoSimples(ClassificadorTransbordosB4.CLASSIFICACAO_INVIAVEL, false);
    }

    /** Constrói a explicação quando faltam previsões ou existe ambiguidade com a oferta estática. */
    private String construirJustificacaoSemDadosOperacionais(
            String classificacaoPlaneada,
            int tempoPlaneadoSeg,
            List<String> motivos,
            String instanteCaptura
    ) {
        String detalhe = motivos.isEmpty() ? "DADOS_OPERACIONAIS_INSUFICIENTES" : String.join(", ", motivos);
        return String.format(
                "Análise planeada preservada (%s, %d s disponíveis). Sem dados operacionais suficientes na captura %s para reavaliação (%s); nenhum horário planeado foi tratado como previsão.",
                classificacaoPlaneada, tempoPlaneadoSeg, instanteCaptura, detalhe
        );
    }

    /** Constrói a explicação comparativa entre planeado e previsto, destacando perda de ligação se negativo. */
    private String construirJustificacaoComparativa(
            int tempoPlaneadoSeg,
            String classPlaneada,
            int tempoPrevistoSeg,
            String classPrevista,
            int tempoNecessarioSeg,
            int limiarEsperaSeg,
            String instanteCaptura
    ) {
        if (tempoPrevistoSeg < 0 && ClassificadorTransbordosB4.CLASSIFICACAO_INVIAVEL.equals(classPrevista)) {
            return String.format(
                    "Planeado: %d s (%s). Previsto na captura %s: %d s (%s — ligação perdida: a partida prevista antecede a chegada prevista em %d s; mínimo exigido de %d s).",
                    tempoPlaneadoSeg, classPlaneada, instanteCaptura, tempoPrevistoSeg, classPrevista,
                    Math.abs(tempoPrevistoSeg), tempoNecessarioSeg
            );
        }
        return String.format(
                "Planeado: %d s (%s). Previsto na captura %s: %d s (%s; mínimo exigido de %d s e limiar de espera de %d s).",
                tempoPlaneadoSeg, classPlaneada, instanteCaptura, tempoPrevistoSeg, classPrevista,
                tempoNecessarioSeg, limiarEsperaSeg
        );
    }

    /** Converte um array JSON de strings em lista Java. */
    private List<String> extrairTextos(JsonNode arrayNode) {
        List<String> lista = new ArrayList<>();
        if (arrayNode != null && arrayNode.isArray()) {
            for (JsonNode item : arrayNode) {
                lista.add(item.asText());
            }
        }
        return lista;
    }
}
