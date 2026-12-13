package pt.interlink.avaliacao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.realtime.AtualizacaoViagem;
import pt.interlink.realtime.CapturaRealtime;
import pt.interlink.realtime.PrevisaoParagem;
import pt.interlink.suporte.CriterioAvaliacao;
import pt.interlink.suporte.PrevisaoOperacionalTransbordo;
import pt.interlink.suporte.RepositorioCriterios;
import pt.interlink.suporte.RepositorioGeografiaPedonal;
import pt.interlink.suporte.RepositorioOfertaGtfs;
import pt.interlink.suporte.RepositorioOfertaGtfs.HorarioParagem;
import pt.interlink.suporte.ResultadoPedonal;
import pt.interlink.suporte.TempoGtfs;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
 * fica {@code false}. Nunca substitui um horário planeado por uma previsão fictícia (RB09).</p>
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
     * Extrai os dados planeados e previstos de um transbordo específico ({@code tripChegadaId -> tripPartidaId}
     * na mesma {@code paragemTransbordoId}) presente numa {@code MSG03} produzida por B2, cruzando-o com a
     * oferta estática ({@code COMP07}) e com a captura local GTFS Realtime ({@link CapturaRealtime}).
     */
    public PrevisaoOperacionalTransbordo extrairPrevisaoDeMsg03(
            JsonNode msg03,
            String tripChegadaId,
            String tripPartidaId,
            String paragemTransbordoId,
            RepositorioOfertaGtfs ofertaEstatica,
            CapturaRealtime captura
    ) {
        return extrairPrevisaoDeMsg03(
                msg03, tripChegadaId, tripPartidaId, paragemTransbordoId, paragemTransbordoId, ofertaEstatica, captura
        );
    }

    /**
     * Extrai os dados planeados e previstos de um transbordo específico ({@code tripChegadaId -> tripPartidaId}
     * entre {@code paragemChegadaId} e {@code paragemPartidaId}) presente numa {@code MSG03} produzida por B2.
     */
    public PrevisaoOperacionalTransbordo extrairPrevisaoDeMsg03(
            JsonNode msg03,
            String tripChegadaId,
            String tripPartidaId,
            String paragemChegadaId,
            String paragemPartidaId,
            RepositorioOfertaGtfs ofertaEstatica,
            CapturaRealtime captura
    ) {
        Objects.requireNonNull(msg03, "msg03 é obrigatória");
        Objects.requireNonNull(tripChegadaId, "tripChegadaId é obrigatório");
        Objects.requireNonNull(tripPartidaId, "tripPartidaId é obrigatório");
        Objects.requireNonNull(paragemChegadaId, "paragemChegadaId é obrigatório");
        Objects.requireNonNull(paragemPartidaId, "paragemPartidaId é obrigatório");
        Objects.requireNonNull(ofertaEstatica, "ofertaEstatica é obrigatória");
        Objects.requireNonNull(captura, "captura é obrigatória");

        String ofertaVersion = msg03.path("ofertaVersion").asText();
        String criteriosVersion = msg03.path("criteriosVersion").asText();
        String dataServico = msg03.path("payload").path("pedido").path("dataAnalise").asText();

        for (JsonNode alternativa : msg03.path("payload").path("alternativas")) {
            for (JsonNode transbordo : alternativa.path("transbordos")) {
                if (tripChegadaId.equals(transbordo.path("tripChegadaId").asText())
                        && tripPartidaId.equals(transbordo.path("tripPartidaId").asText())
                        && paragemChegadaId.equals(transbordo.path("paragemChegadaId").asText())
                        && paragemPartidaId.equals(transbordo.path("paragemPartidaId").asText())) {
                    return extrairPrevisaoTransbordo(
                            transbordo, dataServico, ofertaVersion, criteriosVersion, ofertaEstatica, captura
                    );
                }
            }
        }

        throw new IllegalArgumentException(
                "Transbordo " + tripChegadaId + " -> " + tripPartidaId
                        + " (" + paragemChegadaId + " -> " + paragemPartidaId + ") não encontrado na MSG03."
        );
    }

    /**
     * Avalia diretamente um transbordo ({@code tripChegadaId -> tripPartidaId} na mesma {@code paragemTransbordoId})
     * produzido por B2 numa {@code MSG03} contra a oferta estática e a captura GTFS Realtime.
     */
    public ObjectNode avaliarTransbordoDeMsg03(
            JsonNode msg03,
            String tripChegadaId,
            String tripPartidaId,
            String paragemTransbordoId,
            RepositorioOfertaGtfs ofertaEstatica,
            CapturaRealtime captura
    ) {
        return avaliar(extrairPrevisaoDeMsg03(
                msg03, tripChegadaId, tripPartidaId, paragemTransbordoId, ofertaEstatica, captura
        ));
    }

    /**
     * Constrói {@link PrevisaoOperacionalTransbordo} a partir de um nó {@code transbordo} de {@code MSG03},
     * validando a correspondência inequívoca de {@code trip_id}, {@code stop_id} e {@code stop_sequence}
     * entre a oferta estática e a captura Realtime.
     */
    public PrevisaoOperacionalTransbordo extrairPrevisaoTransbordo(
            JsonNode transbordoMsg03,
            String dataServico,
            String ofertaVersion,
            String criteriosVersion,
            RepositorioOfertaGtfs ofertaEstatica,
            CapturaRealtime captura
    ) {
        Objects.requireNonNull(transbordoMsg03, "transbordoMsg03 é obrigatório");
        Objects.requireNonNull(ofertaEstatica, "ofertaEstatica é obrigatória");
        Objects.requireNonNull(captura, "captura é obrigatória");

        String tripChegadaId = transbordoMsg03.path("tripChegadaId").asText();
        String tripPartidaId = transbordoMsg03.path("tripPartidaId").asText();
        String paragemChegadaId = transbordoMsg03.path("paragemChegadaId").asText();
        String paragemPartidaId = transbordoMsg03.path("paragemPartidaId").asText();
        String horaChegadaPlaneada = transbordoMsg03.path("horaChegada").asText();
        String horaPartidaPlaneada = transbordoMsg03.path("horaPartida").asText();

        ExtracaoParagem chegada = resolverHorarioPrevisto(
                tripChegadaId, paragemChegadaId, horaChegadaPlaneada, true, dataServico, ofertaEstatica, captura
        );
        ExtracaoParagem partida = resolverHorarioPrevisto(
                tripPartidaId, paragemPartidaId, horaPartidaPlaneada, false, dataServico, ofertaEstatica, captura
        );

        boolean ambigua = chegada.ambigua() || partida.ambigua();
        String instanteCaptura = captura.instanteCaptura() != null ? captura.instanteCaptura().toString() : "";

        return new PrevisaoOperacionalTransbordo(
                paragemChegadaId,
                paragemPartidaId,
                tripChegadaId,
                tripPartidaId,
                dataServico,
                horaChegadaPlaneada,
                horaPartidaPlaneada,
                chegada.horaPrevista(),
                partida.horaPrevista(),
                ambigua,
                ofertaVersion,
                criteriosVersion,
                instanteCaptura,
                captura.origemCaptura()
        );
    }

    private record ExtracaoParagem(String horaPrevista, boolean ambigua) {
    }

    private static ExtracaoParagem resolverHorarioPrevisto(
            String tripId,
            String stopId,
            String horaPlaneada,
            boolean chegada,
            String dataServico,
            RepositorioOfertaGtfs ofertaEstatica,
            CapturaRealtime captura
    ) {
        boolean viagemExisteNaOferta = ofertaEstatica.viagens().stream()
                .anyMatch(v -> tripId.equals(v.tripId()));
        if (!viagemExisteNaOferta) {
            return new ExtracaoParagem(null, true);
        }

        List<HorarioParagem> paragensViagem = ofertaEstatica.paragensDaViagem(tripId);
        List<HorarioParagem> candidatasEstaticas = paragensViagem.stream()
                .filter(h -> stopId.equals(h.stopId())
                        && horaPlaneada.equals(chegada ? h.horaChegada() : h.horaPartida()))
                .toList();
        if (candidatasEstaticas.size() != 1) {
            return new ExtracaoParagem(null, true);
        }

        int sequenciaEsperada = candidatasEstaticas.get(0).sequencia();
        Map<Integer, String> stopPorSequencia = new HashMap<>();
        for (HorarioParagem h : paragensViagem) {
            stopPorSequencia.put(h.sequencia(), h.stopId());
        }

        List<AtualizacaoViagem> atualizacoes = captura.atualizacoesPorViagem(tripId);
        if (atualizacoes.isEmpty()) {
            return new ExtracaoParagem(null, false);
        }
        if (atualizacoes.size() > 1) {
            return new ExtracaoParagem(null, true);
        }

        AtualizacaoViagem atualizacao = atualizacoes.get(0);
        if ("CANCELED".equals(atualizacao.scheduleRelationship())) {
            return new ExtracaoParagem(null, false);
        }

        // Critério da tarefa 12: todas as paragens previstas na viagem devem coincidir em stop_sequence -> stop_id
        for (PrevisaoParagem p : atualizacao.previsoes()) {
            if (p.stopSequence() == null
                    || !Objects.equals(stopPorSequencia.get(p.stopSequence()), p.stopId())) {
                return new ExtracaoParagem(null, true);
            }
        }

        List<PrevisaoParagem> correspondencias = atualizacao.previsoes().stream()
                .filter(p -> Objects.equals(p.stopSequence(), sequenciaEsperada) && stopId.equals(p.stopId()))
                .toList();
        if (correspondencias.isEmpty()) {
            return new ExtracaoParagem(null, false);
        }
        if (correspondencias.size() > 1) {
            return new ExtracaoParagem(null, true);
        }

        PrevisaoParagem previsao = correspondencias.get(0);
        if ("SKIPPED".equals(previsao.scheduleRelationship())) {
            return new ExtracaoParagem(null, false);
        }

        ZonedDateTime instanteLocal = chegada
                ? previsao.chegadaPrevistaLocal()
                : previsao.partidaPrevistaLocal();
        if (instanteLocal == null) {
            return new ExtracaoParagem(null, false);
        }

        return new ExtracaoParagem(formatarHoraGtfsLocal(instanteLocal, dataServico), false);
    }

    private static String formatarHoraGtfsLocal(ZonedDateTime instanteLocal, String dataServico) {
        long diasExtras = 0;
        if (dataServico != null && !dataServico.isBlank()) {
            LocalDate base = LocalDate.parse(dataServico);
            diasExtras = Math.max(0, ChronoUnit.DAYS.between(base, instanteLocal.toLocalDate()));
        }
        long horas = instanteLocal.getHour() + diasExtras * 24;
        return String.format(
                Locale.ROOT,
                "%02d:%02d:%02d",
                horas,
                instanteLocal.getMinute(),
                instanteLocal.getSecond()
        );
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
        if (pedonal.fonteGeografica() != null && !pedonal.fonteGeografica().isBlank()) {
            fontes.add(pedonal.fonteGeografica());
        }
        if (entrada.origemCaptura() != null && !entrada.origemCaptura().isBlank()) {
            fontes.add(entrada.origemCaptura());
        }
        resultado.set("fontes", fontes);

        return resultado;
    }
}
