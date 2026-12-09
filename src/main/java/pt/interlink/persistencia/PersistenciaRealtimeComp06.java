package pt.interlink.persistencia;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Extensão de COMP06 ({@code DResultadosAnalise}) para o Incremento 2 — Persistência e
 * reprodutibilidade integral das reavaliações com GTFS Realtime (RF14 e RF15).
 *
 * <p>Persiste diretamente os resultados produzidos por {@code ClassificadorRealtimeB4},
 * conservando horários planeados e previstos (incluindo nulos), ambos os intervalos
 * (incluindo negativos), ambas as classificações sob a mesma {@code criteriosVersion},
 * o instante da captura ({@code header.timestamp}) e o estado de suficiência operacional.</p>
 */
public class PersistenciaRealtimeComp06 {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ContratoEstadoPipeline repositorio;
    private final Clock clock;
    private final Supplier<String> geradorReavaliacaoId;

    public PersistenciaRealtimeComp06(ContratoEstadoPipeline repositorio) {
        this(repositorio, Clock.systemUTC(), () -> "RT-" + UUID.randomUUID());
    }

    public PersistenciaRealtimeComp06(
            ContratoEstadoPipeline repositorio,
            Clock clock,
            Supplier<String> geradorReavaliacaoId
    ) {
        this.repositorio = Objects.requireNonNull(repositorio, "repositorio é obrigatório");
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
        this.geradorReavaliacaoId = Objects.requireNonNull(geradorReavaliacaoId, "geradorReavaliacaoId é obrigatório");
    }

    /** Persiste uma reavaliação Realtime gerando automaticamente um {@code reavaliacaoId} único. */
    public ResultadoRealtimePersistido persistir(String analysisId, JsonNode resultadoClassificadoB4) {
        return persistir(geradorReavaliacaoId.get(), analysisId, resultadoClassificadoB4);
    }

    /** Persiste uma reavaliação Realtime com identificador explícito (idempotente por {@code reavaliacaoId}). */
    public ResultadoRealtimePersistido persistir(
            String reavaliacaoId,
            String analysisId,
            JsonNode resultadoClassificadoB4
    ) {
        return repositorio.persistirResultadoRealtime(
                reavaliacaoId,
                analysisId,
                resultadoClassificadoB4,
                clock.instant()
        );
    }

    /** Persiste uma reavaliação Realtime a partir do seu JSON textual. */
    public ResultadoRealtimePersistido persistirJson(
            String reavaliacaoId,
            String analysisId,
            String resultadoJson
    ) throws JsonProcessingException {
        JsonNode arvore = MAPPER.readTree(resultadoJson);
        return persistir(reavaliacaoId, analysisId, arvore);
    }

    /** Consulta um resultado Realtime persistido pelo seu identificador. */
    public Optional<ResultadoRealtimePersistido> obter(String reavaliacaoId) {
        return repositorio.obterResultadoRealtime(reavaliacaoId);
    }

    /** Lista todas as reavaliações Realtime associadas a uma análise. */
    public List<ResultadoRealtimePersistido> listarPorAnalise(String analysisId) {
        return repositorio.listarResultadosRealtimePorAnalise(analysisId);
    }

    /**
     * Reconstrói integralmente o documento JSON da reavaliação a partir dos campos estruturados
     * persistidos em PostgreSQL, comprovando que nenhuma informação necessária à reprodutibilidade
     * foi perdida ou mascarada (ex.: horários nulos ou intervalos negativos).
     */
    public Optional<ObjectNode> reproduzirDocumentoEstruturado(String reavaliacaoId) {
        return obter(reavaliacaoId).map(PersistenciaRealtimeComp06::construirDocumentoReproduzido);
    }

    private static ObjectNode construirDocumentoReproduzido(ResultadoRealtimePersistido r) {
        ObjectNode no = MAPPER.createObjectNode();
        no.put("tripChegadaId", r.tripChegadaId());
        no.put("tripPartidaId", r.tripPartidaId());
        no.put("paragemChegadaId", r.paragemChegadaId());
        no.put("paragemPartidaId", r.paragemPartidaId());
        no.put("dataServico", r.dataServico());
        no.put("ofertaVersion", r.ofertaVersion());
        no.put("criteriosVersion", r.criteriosVersion());
        no.put("instanteCaptura", r.instanteCaptura().toString());
        no.put("origemCaptura", r.origemCaptura());

        no.put("horaChegadaPlaneada", r.horaChegadaPlaneada());
        no.put("horaPartidaPlaneada", r.horaPartidaPlaneada());
        colocarTextoOuNulo(no, "horaChegadaPrevista", r.horaChegadaPrevista());
        colocarTextoOuNulo(no, "horaPartidaPrevista", r.horaPartidaPrevista());

        no.put("tempoPlaneadoSeg", r.tempoPlaneadoSeg());
        colocarInteiroOuNulo(no, "tempoPrevistoSeg", r.tempoPrevistoSeg());

        no.put("dadosOperacionaisSuficientes", r.dadosOperacionaisSuficientes());
        no.set("motivosIndisponibilidadeOperacional", paraArray(r.motivosIndisponibilidadeOperacional()));

        colocarInteiroOuNulo(no, "tempoMinimoSeg", r.tempoMinimoSeg());
        colocarInteiroOuNulo(no, "tempoPedonalSeg", r.tempoPedonalSeg());
        no.put("percursoVerificavel", r.percursoVerificavel());
        no.set("lacunasDados", paraArray(r.lacunasDados()));
        no.set("fontes", paraArray(r.fontes()));

        no.put("classificacaoPlaneada", r.classificacaoPlaneada());
        colocarBooleanoOuNulo(no, "esperaProlongadaPlaneada", r.esperaProlongadaPlaneada());
        colocarTextoOuNulo(no, "classificacaoPrevista", r.classificacaoPrevista());
        colocarBooleanoOuNulo(no, "esperaProlongadaPrevista", r.esperaProlongadaPrevista());
        no.put("justificacaoComparativa", r.justificacaoComparativa());

        return no;
    }

    private static void colocarTextoOuNulo(ObjectNode no, String campo, String valor) {
        if (valor == null) {
            no.putNull(campo);
        } else {
            no.put(campo, valor);
        }
    }

    private static void colocarInteiroOuNulo(ObjectNode no, String campo, Integer valor) {
        if (valor == null) {
            no.putNull(campo);
        } else {
            no.put(campo, valor);
        }
    }

    private static void colocarBooleanoOuNulo(ObjectNode no, String campo, Boolean valor) {
        if (valor == null) {
            no.putNull(campo);
        } else {
            no.put(campo, valor);
        }
    }

    private static ArrayNode paraArray(List<String> itens) {
        ArrayNode array = MAPPER.createArrayNode();
        for (String item : itens) {
            array.add(item);
        }
        return array;
    }
}
