package pt.interlink.suporte;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Implementação em ficheiro JSON do componente de suporte COMP08 (DGeografia).
 *
 * <p>Fornece o tempo pedonal e a verificabilidade do percurso entre a paragem de chegada
 * e a paragem de partida de um transbordo. Cumpre o princípio arquitetural do M2/M3:
 * dados insuficientes sobre o percurso pedonal não devem ser inventados, mas sim
 * sinalizados como lacuna para que B4 classifique o transbordo como {@code NAO_AVALIAVEL}.</p>
 */
public class RepositorioGeografiaPedonal {

    /** Código de lacuna devolvido quando faltam dados pedonais entre duas paragens diferentes. */
    public static final String LACUNA_PERCURSO_DESCONHECIDO = "PERCURSO_PEDONAL_DESCONHECIDO";

    /** Tempo pedonal aplicado quando a chegada e a partida ocorrem na mesma paragem (por omissão: 0 s). */
    private final int mesmaParagemTempoPedonalSeg;

    /**
     * Mapa de percursos pedonais verificáveis entre paragens distintas.
     * Chave no formato {@code "origemId->destinoId"}, valor = tempo pedonal em segundos.
     */
    private final Map<String, Integer> percursosVerificaveis;

    /**
     * Construtor principal em memória (também prático para testes unitários).
     *
     * @param mesmaParagemTempoPedonalSeg tempo pedonal na mesma paragem (normalmente 0 s).
     * @param percursosVerificaveis       mapa de pares {@code "origemId->destinoId"} para segundos a pé.
     */
    public RepositorioGeografiaPedonal(int mesmaParagemTempoPedonalSeg, Map<String, Integer> percursosVerificaveis) {
        this.mesmaParagemTempoPedonalSeg = mesmaParagemTempoPedonalSeg;
        this.percursosVerificaveis = Map.copyOf(percursosVerificaveis);
    }

    /**
     * Carrega a informação geográfica e os percursos pedonais a partir de um ficheiro JSON
     * (ex.: {@code dados/geografia_pedonal.json}).
     *
     * @param caminhoFicheiro caminho do ficheiro JSON de geografia pedonal.
     * @return instância configurada de {@link RepositorioGeografiaPedonal}.
     * @throws IOException se o ficheiro não puder ser lido ou analisado.
     */
    public static RepositorioGeografiaPedonal carregarDeFicheiro(Path caminhoFicheiro) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode raiz = mapper.readTree(caminhoFicheiro.toFile());

        int tempoMesmaParagem = raiz.path("mesmaParagemTempoPedonalSeg").asInt(0);
        Map<String, Integer> mapa = new HashMap<>();

        JsonNode listaPercursos = raiz.path("percursos");
        if (listaPercursos.isArray()) {
            for (JsonNode p : listaPercursos) {
                // Apenas entram percursos explicitamente marcados como verificáveis (por omissão true)
                if (p.path("verificavel").asBoolean(true)) {
                    String origem = p.path("paragemOrigemId").asText();
                    String destino = p.path("paragemDestinoId").asText();
                    int tempoSeg = p.path("tempoPedonalSeg").asInt();
                    mapa.put(chave(origem, destino), tempoSeg);
                }
            }
        }
        return new RepositorioGeografiaPedonal(tempoMesmaParagem, mapa);
    }

    /**
     * Consulta o tempo pedonal e a verificabilidade entre duas paragens.
     *
     * @param paragemChegadaId identificador da paragem onde termina a primeira viagem.
     * @param paragemPartidaId identificador da paragem onde inicia a segunda viagem.
     * @return {@link ResultadoPedonal} indicando o tempo pedonal, se o percurso é verificável
     *         e eventual código de lacuna.
     */
    public ResultadoPedonal consultarPercurso(String paragemChegadaId, String paragemPartidaId) {
        if (paragemChegadaId == null || paragemPartidaId == null
                || paragemChegadaId.isBlank() || paragemPartidaId.isBlank()) {
            return new ResultadoPedonal(null, false, LACUNA_PERCURSO_DESCONHECIDO);
        }

        // Mesma paragem: não há deslocação entre paragens distintas (0 s, verificável)
        if (paragemChegadaId.equals(paragemPartidaId)) {
            return new ResultadoPedonal(mesmaParagemTempoPedonalSeg, true, null);
        }

        // Paragens distintas: só é verificável se existir registo explícito em COMP08
        Integer tempoSeg = percursosVerificaveis.get(chave(paragemChegadaId, paragemPartidaId));
        if (tempoSeg != null) {
            return new ResultadoPedonal(tempoSeg, true, null);
        }

        // Ausência de dados pedonais: devolve lacuna explícita sem inventar tempo
        return new ResultadoPedonal(null, false, LACUNA_PERCURSO_DESCONHECIDO);
    }

    /** Constrói a chave canónica para indexar um par ordenado de paragens. */
    public static String chave(String origemId, String destinoId) {
        return origemId + "->" + destinoId;
    }
}
