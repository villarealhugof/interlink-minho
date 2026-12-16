package pt.interlink.persistencia;

import java.net.URI;
import java.util.Locale;

/**
 * Guarda de segurança que impede operações destrutivas (como {@code TRUNCATE})
 * ou escritas de testes automatizados sobre a base de dados principal de demonstração
 * ({@code interlink}), exigindo uma base de dados isolada de testes (ex.: {@code interlink_test}
 * em {@code compose.test.yaml}).
 */
public final class ProtecaoBaseDados {

    public static final String URL_TESTES_PADRAO = "jdbc:postgresql://localhost:5433/interlink_test";
    public static final String UTILIZADOR_TESTES_PADRAO = "interlink_test";
    public static final String PALAVRA_PASSE_TESTES_PADRAO = "interlink_test";
    public static final String BROKER_TESTES_PADRAO = "localhost:9094";

    private ProtecaoBaseDados() {
    }

    /**
     * Valida que o URL JDBC aponta explicitamente para uma base de dados de testes
     * e nunca para a base principal ({@code interlink}). Lança {@link IllegalStateException}
     * em caso de violação antes de qualquer operação SQL ser executada.
     */
    public static void exigirBaseDeTestes(String jdbcUrl) {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            throw new IllegalStateException(
                    "Operação destrutiva bloqueada: URL JDBC vazio.");
        }
        String nomeBase = extrairNomeBase(jdbcUrl);
        String normalizado = nomeBase.toLowerCase(Locale.ROOT);
        if (normalizado.isEmpty()
                || "interlink".equals(normalizado)
                || "postgres".equals(normalizado)
                || (!normalizado.contains("test") && !normalizado.contains("teste"))) {
            throw new IllegalStateException(
                    "Operação destrutiva bloqueada na base de dados principal ('" + nomeBase
                            + "'). Utilize a infraestrutura isolada de testes (compose.test.yaml / base '*test*')."
            );
        }
    }

    /**
     * Lê a configuração PostgreSQL exclusiva de testes ({@code TEST_POSTGRES_URL} ou fallback
     * para {@code compose.test.yaml} em {@code localhost:5433/interlink_test}).
     */
    public static ConfiguracaoPostgres configuracaoTestes() {
        String url = primeiroValor(System.getenv("TEST_POSTGRES_URL"), URL_TESTES_PADRAO);
        String user = primeiroValor(System.getenv("TEST_POSTGRES_USER"), UTILIZADOR_TESTES_PADRAO);
        String pass = primeiroValor(System.getenv("TEST_POSTGRES_PASSWORD"), PALAVRA_PASSE_TESTES_PADRAO);
        return new ConfiguracaoPostgres(url, user, pass);
    }

    /**
     * Lê o endereço do broker Kafka exclusivo de testes ({@code TEST_BROKERS} ou fallback
     * para {@code compose.test.yaml} em {@code localhost:9094}).
     */
    public static String brokerTestes() {
        return primeiroValor(System.getenv("TEST_BROKERS"), BROKER_TESTES_PADRAO);
    }

    static String extrairNomeBase(String jdbcUrl) {
        String semPrefixo = jdbcUrl.startsWith("jdbc:") ? jdbcUrl.substring(5) : jdbcUrl;
        try {
            URI uri = URI.create(semPrefixo);
            String path = uri.getPath();
            if (path == null || path.isBlank()) {
                return "";
            }
            String limpo = path.startsWith("/") ? path.substring(1) : path;
            int barra = limpo.indexOf('/');
            return barra >= 0 ? limpo.substring(0, barra) : limpo;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private static String primeiroValor(String candidato, String padrao) {
        return (candidato == null || candidato.isBlank()) ? padrao : candidato.trim();
    }
}
