package pt.interlink.suporte;

/**
 * Resultado devolvido por COMP08 (DGeografia) ao consultar o percurso pedonal entre duas paragens.
 *
 * @param tempoPedonalSeg     Tempo estimado de deslocação a pé em segundos. É {@code 0} quando
 *                            as duas paragens são iguais e {@code null} quando não existe
 *                            informação pedonal verificável entre paragens distintas.
 * @param percursoVerificavel {@code true} se o percurso é conhecido e verificável;
 *                            {@code false} quando existe lacuna de dados geográficos/pedonais.
 * @param codigoLacuna        Código da lacuna de dados quando {@code percursoVerificavel == false}
 *                            (ex.: "PERCURSO_PEDONAL_DESCONHECIDO"), ou {@code null} se não houver lacuna.
 */
public record ResultadoPedonal(
        Integer tempoPedonalSeg,
        boolean percursoVerificavel,
        String codigoLacuna
) {
}
