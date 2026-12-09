package pt.interlink.persistencia;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

/**
 * Resultado de reavaliação operacional GTFS Realtime (Incremento 2 — RF14 e RF15)
 * persistido por COMP06 para garantir reprodutibilidade integral da comparação entre
 * horários planeados e previstos.
 */
public record ResultadoRealtimePersistido(
        String reavaliacaoId,
        String analysisId,
        String tripChegadaId,
        String tripPartidaId,
        String paragemChegadaId,
        String paragemPartidaId,
        String dataServico,
        String ofertaVersion,
        String criteriosVersion,
        Instant instanteCaptura,
        String origemCaptura,
        String horaChegadaPlaneada,
        String horaPartidaPlaneada,
        String horaChegadaPrevista,
        String horaPartidaPrevista,
        int tempoPlaneadoSeg,
        Integer tempoPrevistoSeg,
        boolean dadosOperacionaisSuficientes,
        List<String> motivosIndisponibilidadeOperacional,
        Integer tempoMinimoSeg,
        Integer tempoPedonalSeg,
        boolean percursoVerificavel,
        List<String> lacunasDados,
        List<String> fontes,
        String classificacaoPlaneada,
        Boolean esperaProlongadaPlaneada,
        String classificacaoPrevista,
        Boolean esperaProlongadaPrevista,
        String justificacaoComparativa,
        JsonNode resultadoCompleto,
        Instant persistidoEm,
        Instant retencaoAte
) {
    public ResultadoRealtimePersistido {
        motivosIndisponibilidadeOperacional = motivosIndisponibilidadeOperacional == null
                ? List.of()
                : List.copyOf(motivosIndisponibilidadeOperacional);
        lacunasDados = lacunasDados == null ? List.of() : List.copyOf(lacunasDados);
        fontes = fontes == null ? List.of() : List.copyOf(fontes);
    }
}
