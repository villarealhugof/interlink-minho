package pt.interlink.mensagens;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

public final class MensagemJson {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private MensagemJson() {
    }

    public static EnvelopeMensagem ler(String json)
            throws JsonProcessingException {

        return MAPPER.readValue(json, EnvelopeMensagem.class);
    }

    public static String escrever(EnvelopeMensagem mensagem)
            throws JsonProcessingException {

        return MAPPER.writeValueAsString(mensagem);
    }
}