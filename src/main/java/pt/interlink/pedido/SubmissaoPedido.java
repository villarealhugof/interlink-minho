package pt.interlink.pedido;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.mensagens.EnvelopeMensagem;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;

public final class SubmissaoPedido {

    private static final long PRAZO_SEGUNDOS = 60;

    private static final DateTimeFormatter FORMATO_HORA =
            DateTimeFormatter.ofPattern("HH:mm:ss");

    private final ObjectMapper mapper = new ObjectMapper();

    private final Clock clock;

    public SubmissaoPedido() {
        this(Clock.systemUTC());
    }

    public SubmissaoPedido(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public EnvelopeMensagem criarMensagem(
            PedidoAnalise pedido,
            String schemaVersion,
            String ofertaVersion,
            String criteriosVersion) {

        Objects.requireNonNull(pedido, "O pedido é obrigatório.");

        validarVersao(schemaVersion, "schemaVersion");
        validarVersao(ofertaVersion, "ofertaVersion");
        validarVersao(criteriosVersion, "criteriosVersion");

        Instant timestamp = clock.instant();

        Instant deadlineAt =
                timestamp.plusSeconds(PRAZO_SEGUNDOS);

        String messageId = UUID.randomUUID().toString();

        String analysisId = UUID.randomUUID().toString();

        ObjectNode payload = mapper.createObjectNode();

        payload.put("origemId", pedido.origemId());
        payload.put("destinoId", pedido.destinoId());

        payload.put("dataAnalise",
                pedido.dataAnalise().toString());

        payload.put("horaInicio",
                pedido.horaInicio().format(FORMATO_HORA));

        payload.put("horaFim",
                pedido.horaFim().format(FORMATO_HORA));

        payload.put("maxTransbordos",
                pedido.maxTransbordos());

        return new EnvelopeMensagem(
                messageId,
                analysisId,
                timestamp,
                1,
                null,
                deadlineAt,
                schemaVersion,
                ofertaVersion,
                criteriosVersion,
                payload
        );
    }

    private static void validarVersao(
            String versao, String campo) {

        if (versao == null || versao.isBlank()) {
            throw new IllegalArgumentException(
                    campo + " é obrigatório.");
        }
    }
}