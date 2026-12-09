package pt.interlink.rejeitados;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * Serializador e desserializador JSON para ocorrências do tópico {@code analise.rejeitados}.
 */
public final class OcorrenciaJson {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private OcorrenciaJson() {
    }

    public static OcorrenciaRejeicao ler(String json) throws JsonProcessingException {
        return MAPPER.readValue(json, OcorrenciaRejeicao.class);
    }

    public static String escrever(OcorrenciaRejeicao ocorrencia) throws JsonProcessingException {
        return MAPPER.writeValueAsString(ocorrencia);
    }

    public static String escreverFormatado(OcorrenciaRejeicao ocorrencia) throws JsonProcessingException {
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(ocorrencia);
    }
}
