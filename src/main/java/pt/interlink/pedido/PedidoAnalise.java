package pt.interlink.pedido;

import java.time.LocalDate;
import java.time.LocalTime;

public record PedidoAnalise(
        String origemId,
        String destinoId,
        LocalDate dataAnalise,
        LocalTime horaInicio,
        LocalTime horaFim,
        int maxTransbordos
) {

    public PedidoAnalise {

        if (origemId == null || origemId.isBlank()) {
            throw new IllegalArgumentException(
                    "A origem é obrigatória.");
        }

        if (destinoId == null || destinoId.isBlank()) {
            throw new IllegalArgumentException(
                    "O destino é obrigatório.");
        }

        if (origemId.equals(destinoId)) {
            throw new IllegalArgumentException(
                    "A origem e o destino devem ser diferentes.");
        }

        if (dataAnalise == null) {
            throw new IllegalArgumentException(
                    "A data da análise é obrigatória.");
        }

        if (horaInicio == null || horaFim == null) {
            throw new IllegalArgumentException(
                    "As horas de início e fim são obrigatórias.");
        }

        if (!horaFim.isAfter(horaInicio)) {
            throw new IllegalArgumentException(
                    "A hora de fim deve ser posterior à hora de início.");
        }

        if (maxTransbordos < 0) {
            throw new IllegalArgumentException(
                    "O número máximo de transbordos não pode ser negativo.");
        }
    }
}