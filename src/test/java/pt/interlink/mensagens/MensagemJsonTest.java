package pt.interlink.mensagens;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MensagemJsonTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Path DIRETORIO =
            Path.of("exemplos", "186-16");

    @ParameterizedTest
    @ValueSource(strings = {
            "MSG01.json",
            "MSG02.json",
            "MSG03.json",
            "MSG04.json",
            "MSG05.json"
    })
    void deveLerEEscreverMensagemSemPerderInformacao(
            String nomeFicheiro) throws Exception {

        // 1. Ler o ficheiro JSON original
        String jsonOriginal = Files.readString(
                DIRETORIO.resolve(nomeFicheiro));

        JsonNode original = MAPPER.readTree(jsonOriginal);

        // 2. Converter JSON para objeto Java
        EnvelopeMensagem mensagem = MensagemJson.ler(jsonOriginal);

        assertNotNull(mensagem);
        assertNotNull(mensagem.messageId());
        assertNotNull(mensagem.analysisId());
        assertNotNull(mensagem.timestamp());
        assertTrue(mensagem.sequenceNumber() > 0);
        assertNotNull(mensagem.deadlineAt());
        assertNotNull(mensagem.schemaVersion());
        assertNotNull(mensagem.ofertaVersion());
        assertNotNull(mensagem.criteriosVersion());
        assertNotNull(mensagem.payload());

        // 3. Converter objeto Java novamente para JSON
        String jsonResultante = MensagemJson.escrever(mensagem);

        JsonNode resultado = MAPPER.readTree(jsonResultante);

        // 4. Comparar o JSON original com o resultado
        assertEquals(original, resultado,
                "A mensagem perdeu ou alterou informação: "
                        + nomeFicheiro);

        // 5. Confirmar que o resultado pode ser lido novamente
        EnvelopeMensagem mensagemReconstruida =
                MensagemJson.ler(jsonResultante);

        assertEquals(mensagem, mensagemReconstruida);
    }
}