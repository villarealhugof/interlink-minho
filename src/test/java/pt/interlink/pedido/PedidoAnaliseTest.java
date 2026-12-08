package pt.interlink.pedido;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.*;

class PedidoAnaliseTest {

    private static final LocalDate DATA =
            LocalDate.of(2026, 6, 15);

    private static final LocalTime INICIO =
            LocalTime.of(8, 0);

    private static final LocalTime FIM =
            LocalTime.of(9, 0);

    @Test
    void deveAceitarPedidoValido() {

        PedidoAnalise pedido = new PedidoAnalise(
                "186", "16", DATA, INICIO, FIM, 1);

        assertEquals("186", pedido.origemId());
        assertEquals("16", pedido.destinoId());
        assertEquals(DATA, pedido.dataAnalise());
        assertEquals(INICIO, pedido.horaInicio());
        assertEquals(FIM, pedido.horaFim());
        assertEquals(1, pedido.maxTransbordos());
    }

    @Test
    void deveAceitarZeroTransbordos() {

        assertDoesNotThrow(() -> new PedidoAnalise(
                "186", "16", DATA, INICIO, FIM, 0));
    }

    @Test
    void deveRejeitarOrigemInvalida() {

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        "", "16", DATA, INICIO, FIM, 1));

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        null, "16", DATA, INICIO, FIM, 1));
    }

    @Test
    void deveRejeitarDestinoInvalido() {

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        "186", "", DATA, INICIO, FIM, 1));

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        "186", null, DATA, INICIO, FIM, 1));
    }

    @Test
    void deveRejeitarOrigemIgualAoDestino() {

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        "186", "186", DATA, INICIO, FIM, 1));
    }

    @Test
    void deveRejeitarDataAusente() {

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        "186", "16", null, INICIO, FIM, 1));
    }

    @Test
    void deveRejeitarHorasAusentes() {

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        "186", "16", DATA, null, FIM, 1));

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        "186", "16", DATA, INICIO, null, 1));
    }

    @Test
    void deveRejeitarHoraFimAnteriorAoInicio() {

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        "186", "16", DATA, FIM, INICIO, 1));
    }

    @Test
    void deveRejeitarHorasIguais() {

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        "186", "16", DATA, INICIO, INICIO, 1));
    }

    @Test
    void deveRejeitarTransbordosNegativos() {

        assertThrows(IllegalArgumentException.class,
                () -> new PedidoAnalise(
                        "186", "16", DATA, INICIO, FIM, -1));
    }
}