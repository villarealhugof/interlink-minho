package pt.interlink.avaliacao;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.suporte.CriterioAvaliacao;
import pt.interlink.suporte.PrevisaoOperacionalTransbordo;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;
import pt.interlink.suporte.ResultadoPedonal;
import pt.interlink.suporte.TempoGtfs;

import java.util.Objects;
import java.util.Optional;

/**
 * Extensão de COMP04 / Filtro B3 para o Incremento 2 — Reavaliação temporal de transbordos
 * com dados operacionais GTFS Realtime (RF14 e RF15).
 *
 * <p>Calcula, para o mesmo par de viagens:</p>
 * <ul>
 *   <li>{@code tempoPlaneadoSeg = horaPartidaPlaneada - horaChegadaPlaneada}</li>
 *   <li>{@code tempoPrevistoSeg = horaPartidaPrevista - horaChegadaPrevista}, conservando
 *       inclusive valores negativos quando a partida prevista antecede a chegada prevista
 *       (o que explica a perda da ligação).</li>
 * </ul>
 *
 * <p>Se faltar qualquer uma das duas previsões ou se a correspondência com a oferta estática
 * for ambígua, {@code tempoPrevistoSeg} fica {@code null} e {@code dadosOperacionaisSuficientes}
 * fica {@code false}. Nunca substitui um horário planeado por uma previsão fictícia.</p>
 */
public class AvaliadorRealtimeB3 {

    /** Motivo registado quando falta a previsão de chegada da 1.ª viagem. */
    public static final String MOTIVO_PREVISAO_CHEGADA_EM_FALTA = "PREVISAO_CHEGADA_EM_FALTA";

    /** Motivo registado quando falta a previsão de partida da 2.ª viagem. */
    public static final String MOTIVO_PREVISAO_PARTIDA_EM_FALTA = "PREVISAO_PARTIDA_EM_FALTA";

    /** Motivo registado quando o cruzamento entre a captura .pb e a oferta estática é ambíguo. */
    public static final String MOTIVO_CORRESPONDENCIA_AMBIGUA = "CORRESPONDENCIA_OFERTA_AMBIGUA";

    /** Fornecedor de critérios versionados (COMP09). */
    private final RepositorioCriterios repositorioCriterios;

    /** Fornecedor de informação geográfica e pedonal (COMP08). */
    private final RepositorioGeografiaPedonal repositorioGeografia;

    /** Serializador JSON (Jackson). */
    private final ObjectMapper mapper;

    /**
     * Construtor principal da extensão Realtime de B3.
     *
     * @param repositorioCriterios fornecedor de critérios versionados (COMP09).
     * @param repositorioGeografia fornecedor de percursos pedonais verificáveis (COMP08).
     */
    public AvaliadorRealtimeB3(
            RepositorioCriterios repositorioCriterios,
            RepositorioGeografiaPedonal repositorioGeografia
    ) {
        this.repositorioCriterios = Objects.requireNonNull(repositorioCriterios, "repositorioCriterios é obrigatório");
        this.repositorioGeografia = Objects.requireNonNull(repositorioGeografia, "repositorioGeografia é obrigatório");
        this.mapper = new ObjectMapper();
    }

    /**
     * Avalia o transbordo comparando o intervalo planeado com o intervalo previsto na captura Realtime.
     *
     * @param entrada dados planeados, previsões operacionais e proveniência da captura.
     * @return objeto JSON com a avaliação temporal pronta para {@code ClassificadorRealtimeB4}.
     */
    public ObjectNode avaliar(PrevisaoOperacionalTransbordo entrada) {
        Objects.requireNonNull(entrada, "entrada Realtime é obrigatória");

        // 1. Intervalo planeado (calculado sempre a partir da oferta estática)
        int tempoPlaneadoSeg = TempoGtfs.diferencaSegundos(
                entrada.horaChegadaPlaneada(),
                entrada.horaPartidaPlaneada()
        );

        // 2. Verificação de suficiência dos dados operacionais (sem mascarar planeado como previsto)
        ArrayNode motivosIndisponibilidade = mapper.createArrayNode();
        if (entrada.correspondenciaAmbigua()) {
            motivosIndisponibilidade.add(MOTIVO_CORRESPONDENCIA_AMBIGUA);
        }
        if (entrada.horaChegadaPrevista() == null || entrada.horaChegadaPrevista().isBlank()) {
            motivosIndisponibilidade.add(MOTIVO_PREVISAO_CHEGADA_EM_FALTA);
        }
        if (entrada.horaPartidaPrevista() == null || entrada.horaPartidaPrevista().isBlank()) {
            motivosIndisponibilidade.add(MOTIVO_PREVISAO_PARTIDA_EM_FALTA);
        }

        boolean dadosOperacionaisSuficientes = motivosIndisponibilidade.isEmpty();

        // 3. Intervalo previsto (só calculado se ambos os horários previstos forem válidos; aceita negativo)
        Integer tempoPrevistoSeg = dadosOperacionaisSuficientes
                ? TempoGtfs.diferencaSegundos(entrada.horaChegadaPrevista(), entrada.horaPartidaPrevista())
                : null;

        // 4. Consulta aos dados de suporte COMP08 (geografia) e COMP09 (critérios)
        Optional<CriterioAvaliacao> criterioOpt = repositorioCriterios.obterPorVersao(entrada.criteriosVersion());
        ResultadoPedonal pedonal = repositorioGeografia.consultarPercurso(
                entrada.paragemChegadaId(),
                entrada.paragemPartidaId()
        );

        ArrayNode lacunasDados = mapper.createArrayNode();
        if (!pedonal.percursoVerificavel() && pedonal.codigoLacuna() != null) {
            lacunasDados.add(pedonal.codigoLacuna());
        }
        if (criterioOpt.isEmpty()) {
            lacunasDados.add(AvaliadorTransbordosB3.LACUNA_CRITERIOS_NAO_ENCONTRADOS);
        }

        // 5. Construção do objeto de avaliação com toda a proveniência necessária à reprodutibilidade
        ObjectNode resultado = mapper.createObjectNode();
        resultado.put("tripChegadaId", entrada.tripChegadaId());
        resultado.put("tripPartidaId", entrada.tripPartidaId());
        resultado.put("paragemChegadaId", entrada.paragemChegadaId());
        resultado.put("paragemPartidaId", entrada.paragemPartidaId());
        resultado.put("dataServico", entrada.dataServico());
        resultado.put("ofertaVersion", entrada.ofertaVersion());
        resultado.put("criteriosVersion", entrada.criteriosVersion());
        resultado.put("instanteCaptura", entrada.instanteCaptura());
        resultado.put("origemCaptura", entrada.origemCaptura());

        // Horários de origem (planeados e previstos — nulos se em falta, nunca substituídos)
        resultado.put("horaChegadaPlaneada", entrada.horaChegadaPlaneada());
        resultado.put("horaPartidaPlaneada", entrada.horaPartidaPlaneada());
        if (entrada.horaChegadaPrevista() != null) {
            resultado.put("horaChegadaPrevista", entrada.horaChegadaPrevista());
        } else {
            resultado.putNull("horaChegadaPrevista");
        }
        if (entrada.horaPartidaPrevista() != null) {
            resultado.put("horaPartidaPrevista", entrada.horaPartidaPrevista());
        } else {
            resultado.putNull("horaPartidaPrevista");
        }

        // Intervalos calculados (tempoPrevistoSeg pode ser negativo ou null)
        resultado.put("tempoPlaneadoSeg", tempoPlaneadoSeg);
        if (tempoPrevistoSeg != null) {
            resultado.put("tempoPrevistoSeg", tempoPrevistoSeg);
        } else {
            resultado.putNull("tempoPrevistoSeg");
        }

        resultado.put("dadosOperacionaisSuficientes", dadosOperacionaisSuficientes);
        resultado.set("motivosIndisponibilidadeOperacional", motivosIndisponibilidade);

        // Critérios e geografia usados em ambos os cálculos
        if (criterioOpt.isPresent()) {
            resultado.put("tempoMinimoSeg", criterioOpt.get().tempoMinimoSeg());
        } else {
            resultado.putNull("tempoMinimoSeg");
        }
        if (pedonal.tempoPedonalSeg() != null) {
            resultado.put("tempoPedonalSeg", pedonal.tempoPedonalSeg());
        } else {
            resultado.putNull("tempoPedonalSeg");
        }
        resultado.put("percursoVerificavel", pedonal.percursoVerificavel());
        resultado.set("lacunasDados", lacunasDados);

        ArrayNode fontes = mapper.createArrayNode();
        if (entrada.ofertaVersion() != null && !entrada.ofertaVersion().isBlank()) {
            fontes.add(entrada.ofertaVersion());
        }
        criterioOpt.ifPresent(c -> fontes.add(c.fonteId()));
        if (entrada.origemCaptura() != null && !entrada.origemCaptura().isBlank()) {
            fontes.add(entrada.origemCaptura());
        }
        resultado.set("fontes", fontes);

        return resultado;
    }
}
