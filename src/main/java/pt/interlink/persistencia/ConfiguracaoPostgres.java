package pt.interlink.persistencia;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Configuração de ligação JDBC com pool {@link HikariDataSource} ao serviço PostgreSQL
 * definido em {@code compose.yaml}.
 *
 * <p>Aceita variáveis de ambiente ({@code POSTGRES_URL}, {@code POSTGRES_USER},
 * {@code POSTGRES_PASSWORD}, {@code POSTGRES_POOL_MAX}) e reutiliza ligações físicas
 * para suportar carga concorrente e múltiplas réplicas sem esgotar {@code max_connections}.</p>
 */
public record ConfiguracaoPostgres(
        String jdbcUrl,
        String utilizador,
        String palavraPasse
) {

    public static final String URL_PADRAO = "jdbc:postgresql://localhost:5432/interlink";
    public static final String UTILIZADOR_PADRAO = "interlink";
    public static final String PALAVRA_PASSE_PADRAO = "interlink_dev";

    private static final Map<ConfiguracaoPostgres, HikariDataSource> POOLS = new ConcurrentHashMap<>();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (HikariDataSource ds : POOLS.values()) {
                try {
                    ds.close();
                } catch (Exception ignored) {
                    // Encerramento gracioso
                }
            }
            POOLS.clear();
        }, "hikari-shutdown"));
    }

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

    /** Obtém uma ligação JDBC do pool {@link HikariDataSource} associado a esta configuração. */
    public Connection abrirLigacao() throws SQLException {
        return obterPool().getConnection();
    }

    private HikariDataSource obterPool() {
        return POOLS.computeIfAbsent(this, cfg -> {
            HikariConfig hc = new HikariConfig();
            hc.setJdbcUrl(cfg.jdbcUrl());
            hc.setUsername(cfg.utilizador());
            hc.setPassword(cfg.palavraPasse());
            hc.setMaximumPoolSize(lerIntAmbiente("POSTGRES_POOL_MAX", 10));
            hc.setMinimumIdle(0);
            hc.setConnectionTimeout(lerIntAmbiente("POSTGRES_CONN_TIMEOUT_MS", 5_000));
            hc.setIdleTimeout(60_000L);
            hc.setInitializationFailTimeout(-1L);
            hc.setPoolName("interlink-pg-pool");
            return new HikariDataSource(hc);
        });
    }

    private static int lerIntAmbiente(String nome, int padrao) {
        String v = System.getenv(nome);
        if (v == null || v.isBlank()) {
            return padrao;
        }
        try {
            int parsed = Integer.parseInt(v.trim());
            return parsed > 0 ? parsed : padrao;
        } catch (NumberFormatException e) {
            return padrao;
        }
    }

    private static String valorOuPadrao(String valor, String padrao) {
        return (valor == null || valor.isBlank()) ? padrao : valor;
    }
}
