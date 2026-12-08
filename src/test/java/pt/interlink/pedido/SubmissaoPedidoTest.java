package pt.interlink.pedido;

import org.junit.jupiter.api.Test;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.mensagens.MensagemJson;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SubmissaoPedidoTest {

    private static final Instant INSTANTE =
            Instant.parse("2026-12-08T12:00:00Z");

    private final SubmissaoPedido submissao =
            new SubmissaoPedido(
                    Clock.fixed(INSTANTE, ZoneOffset.UTC));

    private final PedidoAnalise pedido =
            new PedidoAnalise(
                    "186",
                    "16",
                    LocalDate.of(2026, 6, 15),
                    LocalTime.of(8, 0),
                    LocalTime.of(9, 0),
                    1
            );

    private EnvelopeMensagem criarMensagem() {

        return submissao.criarMensagem(
                pedido,
                "1.0",
                "TUB-2026-v1",
                "1.0"
        );
    }

    @Test
    void deveGerarIdentificadoresValidos() {

        EnvelopeMensagem mensagem = criarMensagem();

        assertDoesNotThrow(() ->
                UUID.fromString(mensagem.messageId()));

        assertDoesNotThrow(() ->
                UUID.fromString(mensagem.analysisId()));

        assertNotEquals(
                mensagem.messageId(),
                mensagem.analysisId());
    }

    @Test
    void deveGerarIdentificadoresUnicosPorSubmissao() {

        EnvelopeMensagem primeira = criarMensagem();
        EnvelopeMensagem segunda = criarMensagem();

        assertNotEquals(
                primeira.messageId(),
                segunda.messageId());

        assertNotEquals(
                primeira.analysisId(),
                segunda.analysisId());
    }

    @Test
    void deveDefinirTimestampCorreto() {

        EnvelopeMensagem mensagem = criarMensagem();

        assertEquals(INSTANTE, mensagem.timestamp());
    }

    @Test
    void deveDefinirPrazoDe60Segundos() {

        EnvelopeMensagem mensagem = criarMensagem();

        assertEquals(
                INSTANTE.plusSeconds(60),
                mensagem.deadlineAt());

        assertEquals(
                Duration.ofSeconds(60),
                Duration.between(
                        mensagem.timestamp(),
                        mensagem.deadlineAt()));
    }

    @Test
    void deveDefinirSequenciaInicial() {

        EnvelopeMensagem mensagem = criarMensagem();

        assertEquals(1, mensagem.sequenceNumber());
        assertNull(mensagem.causationId());
    }

    @Test
    void devePreservarVersoes() {

        EnvelopeMensagem mensagem = criarMensagem();

        assertEquals("1.0", mensagem.schemaVersion());
        assertEquals("TUB-2026-v1", mensagem.ofertaVersion());
        assertEquals("1.0", mensagem.criteriosVersion());
    }

    @Test
    void devePreservarParametrosDoPedido() {

        EnvelopeMensagem mensagem = criarMensagem();

        assertEquals("186",
                mensagem.payload().get("origemId").asText());

        assertEquals("16",
                mensagem.payload().get("destinoId").asText());

        assertEquals("2026-06-15",
                mensagem.payload().get("dataAnalise").asText());

        assertEquals("08:00:00",
                mensagem.payload().get("horaInicio").asText());

        assertEquals("09:00:00",
                mensagem.payload().get("horaFim").asText());

        assertEquals(1,
                mensagem.payload().get("maxTransbordos").asInt());
    }

    @Test
    void deveRejeitarVersoesInvalidas() {

        assertThrows(IllegalArgumentException.class,
                () -> submissao.criarMensagem(
                        pedido, "", "TUB-2026-v1", "1.0"));

        assertThrows(IllegalArgumentException.class,
                () -> submissao.criarMensagem(
                        pedido, "1.0", null, "1.0"));

        assertThrows(IllegalArgumentException.class,
                () -> submissao.criarMensagem(
                        pedido, "1.0", "TUB-2026-v1", ""));
    }

    @Test
    void deveRejeitarPedidoNulo() {

        assertThrows(NullPointerException.class,
                () -> submissao.criarMensagem(
                        null, "1.0", "TUB-2026-v1", "1.0"));
    }

    @Test
    void devePermitirSerializacaoEDesserializacao()
            throws Exception {

        EnvelopeMensagem original = criarMensagem();

        String json = MensagemJson.escrever(original);

        EnvelopeMensagem reconstruida =
                MensagemJson.ler(json);

        assertEquals(original, reconstruida);
    }
}
