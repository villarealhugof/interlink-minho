package pt.interlink.suporte;

/**
 * Representa uma versão concreta dos critérios de avaliação e classificação de transbordos
 * fornecidos pelo componente de suporte COMP09 (objeto 4SRS: DCriteriosVersionados).
 *
 * <p>Todos os valores são imutáveis para garantir que uma análise usa sempre os mesmos
 * parâmetros ao longo de toda a pipeline (rastreabilidade RNF04 / RB07) e cobre os três
 * parâmetros definidos no requisito RF08 do M1 (tempo mínimo, limiar de espera e velocidade pedonal).</p>
 *
 * @param criteriosVersion          Identificador da versão dos critérios (ex.: "1.0"),
 *                                  recebido no envelope da mensagem.
 * @param fonteId                   Etiqueta de proveniência registada no campo "fontes"
 *                                  de MSG04/MSG05 (ex.: "CRITERIOS-1.0").
 * @param tempoMinimoSeg            Margem mínima de segurança (em segundos) exigida para
 *                                  concluir um transbordo, sem contar a deslocação a pé
 *                                  entre paragens distintas (ex.: 120 s = 2 minutos).
 * @param limiarEsperaProlongadaSeg Limite (em segundos) acima do qual um transbordo viável
 *                                  é assinalado com esperaProlongada=true (RB04; ex.: 1200 s = 20 minutos).
 * @param velocidadePedonalMps      Velocidade média pedonal de referência em metros/segundo
 *                                  (RF08; ex.: 1.2 m/s ≈ 4,3 km/h) usada no pré-cálculo de percursos a pé.
 */
public record CriterioAvaliacao(
        String criteriosVersion,
        String fonteId,
        int tempoMinimoSeg,
        int limiarEsperaProlongadaSeg,
        double velocidadePedonalMps
) {
}
