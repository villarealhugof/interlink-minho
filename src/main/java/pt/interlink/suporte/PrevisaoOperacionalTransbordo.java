package pt.interlink.suporte;

/**
 * Dados de entrada para a reavaliação operacional de um transbordo no Incremento 2
 * (GTFS Realtime — requisitos RF14 e RF15).
 *
 * <p>Reúne os horários planeados (GTFS Schedule) e os horários previstos extraídos de
 * uma captura {@code TripUpdates} (em hora local do operador, {@code Europe/Lisbon}),
 * juntamente com a proveniência da captura para garantir reprodutibilidade.</p>
 *
 * @param paragemChegadaId      Identificador da paragem de chegada da 1.ª viagem (ex.: "275").
 * @param paragemPartidaId      Identificador da paragem de partida da 2.ª viagem (ex.: "275").
 * @param tripChegadaId         Identificador da 1.ª viagem (ex.: "85_27").
 * @param tripPartidaId         Identificador da 2.ª viagem (ex.: "90_260").
 * @param dataServico           Data de serviço da análise (ex.: "2026-10-19").
 * @param horaChegadaPlaneada   Hora de chegada planeada da 1.ª viagem ({@code HH:MM:SS}).
 * @param horaPartidaPlaneada   Hora de partida planeada da 2.ª viagem ({@code HH:MM:SS}).
 * @param horaChegadaPrevista   Hora de chegada prevista da 1.ª viagem ({@code HH:MM:SS}),
 *                              ou {@code null} se faltar previsão na captura.
 * @param horaPartidaPrevista   Hora de partida prevista da 2.ª viagem ({@code HH:MM:SS}),
 *                              ou {@code null} se faltar previsão na captura.
 * @param correspondenciaAmbigua {@code true} quando o cruzamento entre a captura Realtime
 *                              e a oferta estática não é inequívoco (ex.: divergência de
 *                              {@code stop_sequence} ou {@code trip_id} ausente).
 * @param ofertaVersion         Versão da oferta GTFS Schedule utilizada.
 * @param criteriosVersion      Versão dos critérios utilizada na comparação (ex.: "1.0").
 * @param instanteCaptura       Instante UTC ({@code header.timestamp}) da captura Realtime
 *                              (ex.: "2026-10-19T16:27:08Z").
 * @param origemCaptura         Identificação da origem da captura (ex.:
 *                              "REPRODUCAO_CAPTURA_REAL_2026-10-19" ou "CENARIO_SINTETICO").
 */
public record PrevisaoOperacionalTransbordo(
        String paragemChegadaId,
        String paragemPartidaId,
        String tripChegadaId,
        String tripPartidaId,
        String dataServico,
        String horaChegadaPlaneada,
        String horaPartidaPlaneada,
        String horaChegadaPrevista,
        String horaPartidaPrevista,
        boolean correspondenciaAmbigua,
        String ofertaVersion,
        String criteriosVersion,
        String instanteCaptura,
        String origemCaptura
) {
}
