package pt.interlink.suporte;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;

/**
 * Implementação em ficheiro JSON do componente de suporte COMP09 (DCriteriosVersionados).
 *
 * <p>Lê o ficheiro {@code dados/criterios.json} e disponibiliza os parâmetros de avaliação
 * e classificação indexados por {@code criteriosVersion}, evitando que os valores fiquem
 * fixos no código de B3 e B4.</p>
 */
public class RepositorioCriterios {

    /** Mapa imutável na prática: chave = criteriosVersion (ex.: "1.0"), valor = parâmetros dessa versão. */
    private final Map<String, CriterioAvaliacao> criteriosPorVersao;

    /**
     * Construtor interno que recebe os critérios já carregados em memória.
     * Útil também para testes unitários sem dependência de ficheiros no disco.
     *
     * @param criteriosPorVersao mapa de versões para os respetivos critérios.
     */
    public RepositorioCriterios(Map<String, CriterioAvaliacao> criteriosPorVersao) {
        this.criteriosPorVersao = Map.copyOf(criteriosPorVersao);
    }

    /**
     * Carrega todas as versões de critérios a partir de um ficheiro JSON (ex.: {@code dados/criterios.json}).
     *
     * @param caminhoFicheiro caminho para o ficheiro JSON de critérios.
     * @return instância pronta a ser consultada por B3 e B4.
     * @throws IOException se o ficheiro não existir ou tiver JSON inválido.
     */
    public static RepositorioCriterios carregarDeFicheiro(Path caminhoFicheiro) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        JsonNode raiz = mapper.readTree(caminhoFicheiro.toFile());
        JsonNode blocoVersoes = raiz.path("versoes");

        Map<String, CriterioAvaliacao> mapa = new HashMap<>();
        Iterator<Map.Entry<String, JsonNode>> campos = blocoVersoes.fields();
        while (campos.hasNext()) {
            Map.Entry<String, JsonNode> entrada = campos.next();
            JsonNode no = entrada.getValue();

            String versao = no.path("criteriosVersion").asText(entrada.getKey());
            String fonteId = no.path("fonteId").asText("CRITERIOS-" + versao);
            int tempoMinimoSeg = no.path("tempoMinimoSeg").asInt();
            int limiarEsperaProlongadaSeg = no.path("limiarEsperaProlongadaSeg").asInt();
            double velocidadePedonalMps = no.path("velocidadePedonalMps").asDouble(1.2);

            mapa.put(versao, new CriterioAvaliacao(
                    versao, fonteId, tempoMinimoSeg, limiarEsperaProlongadaSeg, velocidadePedonalMps
            ));
        }
        return new RepositorioCriterios(mapa);
    }

    /**
     * Obtém os critérios correspondentes à versão indicada no envelope da mensagem.
     *
     * @param criteriosVersion identificador da versão (ex.: "1.0").
     * @return {@link Optional} com os critérios encontrados, ou vazio se a versão não existir.
     */
    public Optional<CriterioAvaliacao> obterPorVersao(String criteriosVersion) {
        if (criteriosVersion == null || criteriosVersion.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(criteriosPorVersao.get(criteriosVersion));
    }
}
