package pt.interlink.persistencia;

import java.time.Instant;
import java.util.Objects;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import pt.interlink.rejeitados.OcorrenciaRejeicao;

/** Uma conclusão ou uma rejeição. A ordenação entre etapas nunca é inferida da ordem de chegada. */
public record EventoFiltro(int versao, EtapaPipeline etapa, String analysisId, String messageId,
        Instant instante, OcorrenciaRejeicao erro, boolean terminal) {
    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public EventoFiltro {
        Objects.requireNonNull(instante);
        Objects.requireNonNull(etapa);
        if (versao != 1 || etapa == EtapaPipeline.COMP01 || etapa == EtapaPipeline.COMP06)
            throw new IllegalArgumentException("Etapa ou versão inválida");
        if (erro == null && (terminal || analysisId == null || analysisId.isBlank()
                || messageId == null || messageId.isBlank()))
            throw new IllegalArgumentException("Conclusão sem identificação válida");
        if (erro != null && (!etapa.componentId().equals(erro.componentId())
                || !Objects.equals(analysisId, erro.analysisId()) || !Objects.equals(messageId, erro.messageId())))
            throw new IllegalArgumentException("Identificação inconsistente na rejeição");
    }

    public String chave() { return erro == null ? analysisId : erro.chaveKafka(); }

    public String json() {
        try { return JSON.writeValueAsString(this); }
        catch (JsonProcessingException e) { throw new PersistenciaException("Evento não serializável", e); }
    }

    public static EventoFiltro ler(String json) throws JsonProcessingException {
        return JSON.readValue(json, EventoFiltro.class);
    }
}
