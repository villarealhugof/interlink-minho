package pt.interlink.persistencia;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Configuração de ligação JDBC ao serviço PostgreSQL definido em {@code compose.yaml}.
 *
 * <p>Aceita variáveis de ambiente ({@code POSTGRES_URL}, {@code POSTGRES_USER},
 * {@code POSTGRES_PASSWORD}) e utiliza os valores locais de desenvolvimento por omissão.</p>
 */
public record ConfiguracaoPostgres(
        String jdbcUrl,
        String utilizador,
        String palavraPasse
) {

    public static final String URL_PADRAO = "jdbc:postgresql://localhost:5432/interlink";
    public static final String UTILIZADOR_PADRAO = "interlink";
    public static final String PALAVRA_PASSE_PADRAO = "interlink_dev";

    public ConfiguracaoPostgres {
        Objects.requireNonNull(jdbcUrl, "jdbcUrl é obrigatório");
        Objects.requireNonNull(utilizador, "utilizador é obrigatório");
        Objects.requireNonNull(palavraPasse, "palavraPasse é obrigatória");
    }

    /** Carrega a configuração a partir de variáveis de ambiente com fallback para {@code compose.yaml}. */
    public static ConfiguracaoPostgres deAmbiente() {
        String url = valorOuPadrao(System.getenv("POSTGRES_URL"), URL_PADRAO);
        String user = valorOuPadrao(System.getenv("POSTGRES_USER"), UTILIZADOR_PADRAO);
        String pass = valorOuPadrao(System.getenv("POSTGRES_PASSWORD"), PALAVRA_PASSE_PADRAO);
        return new ConfiguracaoPostgres(url, user, pass);
    }

    /** Abre uma nova ligação JDBC ao PostgreSQL. */
    public Connection abrirLigacao() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, utilizador, palavraPasse);
    }

    private static String valorOuPadrao(String valor, String padrao) {
        return (valor == null || valor.isBlank()) ? padrao : valor;
    }
}
