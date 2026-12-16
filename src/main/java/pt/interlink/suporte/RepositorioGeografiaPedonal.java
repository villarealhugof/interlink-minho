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
 * <p>Fornece o tempo pedonal, a verificabilidade e a fonte geográfica do percurso entre
 * a paragem de chegada e a paragem de partida de um transbordo. Cumpre o princípio do M2/M3:
 * dados insuficientes sobre o percurso pedonal não devem ser inventados, mas sim sinalizados
 * como lacuna para que B4 classifique o transbordo como {@code NAO_AVALIAVEL}.</p>
 */
public class RepositorioGeografiaPedonal {

    /** Código de lacuna devolvido quando faltam dados pedonais entre duas paragens diferentes. */
    public static final String LACUNA_PERCURSO_DESCONHECIDO = "PERCURSO_PEDONAL_DESCONHECIDO";

    /** Fonte por omissão quando um percurso é carregado em memória sem fonte explícita. */
    public static final String FONTE_PADRAO = "GEOGRAFIA-1.0";

    /** Registo interno de um percurso pedonal verificável entre duas paragens distintas. */
    private record PercursoVerificavel(int tempoPedonalSeg, String fonte) {
    }

    /** Tempo pedonal aplicado quando a chegada e a partida ocorrem na mesma paragem (por omissão: 0 s). */
    private final int mesmaParagemTempoPedonalSeg;

    /**
     * Mapa de percursos pedonais verificáveis entre paragens distintas.
     * Chave no formato {@code "origemId->destinoId"}.
     */
    private final Map<String, PercursoVerificavel> percursosVerificaveis;

    /**
     * Construtor simplificado em memória (prático para testes unitários).
     *
     * @param mesmaParagemTempoPedonalSeg tempo pedonal na mesma paragem (normalmente 0 s).
     * @param percursosVerificaveis       mapa de pares {@code "origemId->destinoId"} para segundos a pé.
     */
    public RepositorioGeografiaPedonal(int mesmaParagemTempoPedonalSeg, Map<String, Integer> percursosVerificaveis) {
        this.mesmaParagemTempoPedonalSeg = mesmaParagemTempoPedonalSeg;
        Map<String, PercursoVerificavel> convertidos = new HashMap<>();
        percursosVerificaveis.forEach((k, v) -> convertidos.put(k, new PercursoVerificavel(v, FONTE_PADRAO)));
        this.percursosVerificaveis = Map.copyOf(convertidos);
    }

    private RepositorioGeografiaPedonal(
            int mesmaParagemTempoPedonalSeg,
            Map<String, PercursoVerificavel> percursosVerificaveis,
            boolean interno
    ) {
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
        String fonteGlobal = raiz.path("fonteId").asText(FONTE_PADRAO);
        Map<String, PercursoVerificavel> mapa = new HashMap<>();

        JsonNode listaPercursos = raiz.path("percursos");
        if (listaPercursos.isArray()) {
            for (JsonNode p : listaPercursos) {
                // Apenas entram percursos explicitamente marcados como verificáveis (por omissão true)
                if (p.path("verificavel").asBoolean(true)) {
                    String origem = p.path("paragemOrigemId").asText();
                    String destino = p.path("paragemDestinoId").asText();
                    int tempoSeg = p.path("tempoPedonalSeg").asInt();
                    String fonte = p.path("fonte").asText(fonteGlobal);
                    mapa.put(chave(origem, destino), new PercursoVerificavel(tempoSeg, fonte));
                }
            }
        }
        return new RepositorioGeografiaPedonal(tempoMesmaParagem, mapa, true);
    }

    /**
     * Consulta o tempo pedonal, a verificabilidade e a fonte geográfica entre duas paragens.
     *
     * @param paragemChegadaId identificador da paragem onde termina a primeira viagem.
     * @param paragemPartidaId identificador da paragem onde inicia a segunda viagem.
     * @return {@link ResultadoPedonal} com os dados obtidos de COMP08.
     */
    public ResultadoPedonal consultarPercurso(String paragemChegadaId, String paragemPartidaId) {
        if (paragemChegadaId == null || paragemPartidaId == null
                || paragemChegadaId.isBlank() || paragemPartidaId.isBlank()) {
            return new ResultadoPedonal(null, false, LACUNA_PERCURSO_DESCONHECIDO, null);
        }

        // Mesma paragem: 0 s de deslocação pedonal, sem necessidade de fonte geográfica externa
        if (paragemChegadaId.equals(paragemPartidaId)) {
            return new ResultadoPedonal(mesmaParagemTempoPedonalSeg, true, null, null);
        }

        // Paragens distintas: só é verificável se existir registo explícito em COMP08
        PercursoVerificavel percurso = percursosVerificaveis.get(chave(paragemChegadaId, paragemPartidaId));
        if (percurso != null) {
            return new ResultadoPedonal(percurso.tempoPedonalSeg(), true, null, percurso.fonte());
        }

        // Ausência de dados pedonais: devolve lacuna explícita sem inventar tempo
        return new ResultadoPedonal(null, false, LACUNA_PERCURSO_DESCONHECIDO, null);
    }

    /** Constrói a chave canónica para indexar um par ordenado de paragens. */
    public Map<String, Map<String, Integer>> ligacoes() {
        Map<String, Map<String, Integer>> rede = new java.util.HashMap<>();
        percursosVerificaveis.forEach((par, percurso) -> {
            String[] ids = par.split("->", 2);
            if (ids.length == 2 && !ids[0].equals(ids[1]) && percurso.tempoPedonalSeg() >= 0)
                rede.computeIfAbsent(ids[0], k -> new java.util.TreeMap<>()).put(ids[1], percurso.tempoPedonalSeg());
        });
        return rede;
    }

    public static String chave(String origemId, String destinoId) {
        return origemId + "->" + destinoId;
    }
}
