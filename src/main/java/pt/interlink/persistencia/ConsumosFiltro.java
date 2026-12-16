package pt.interlink.persistencia;

import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

/** Uma tabela privada por filtro, partilhada apenas pelas réplicas do próprio filtro. */
public interface ConsumosFiltro {
    record Registo(String analise, String mensagem, Instant instante, boolean sucesso) {}
    Optional<Registo> pesquisar(String analise, String mensagem);
    void guardar(Registo registo);

    default boolean existe(String analise, String mensagem) {
        return pesquisar(analise, mensagem).isPresent();
    }

    static ConsumosFiltro postgres(ConfiguracaoPostgres cfg, EtapaPipeline etapa) {
        String tabela = switch (etapa) {
            case COMP02_B1 -> "consumos_b1";
            case COMP03_B2 -> "consumos_b2";
            case COMP04_B3 -> "consumos_b3";
            case COMP05_B4 -> "consumos_b4";
            default -> throw new IllegalArgumentException("Esperado um filtro");
        };
        return new ConsumosFiltro() {
            public Optional<Registo> pesquisar(String analise, String mensagem) {
                try (var c = cfg.abrirLigacao();
                     var ps = c.prepareStatement("SELECT analysis_id, message_id, consumido_em, sucesso FROM "
                             + tabela + " WHERE analysis_id=? OR message_id=? ORDER BY analysis_id LIMIT 1")) {
                    ps.setString(1, analise);
                    ps.setString(2, mensagem);
                    try (var rs = ps.executeQuery()) {
                        if (!rs.next()) return Optional.empty();
                        return Optional.of(new Registo(rs.getString(1), rs.getString(2),
                                rs.getTimestamp(3).toInstant(), rs.getBoolean(4)));
                    }
                } catch (SQLException e) { throw new PersistenciaException("Consulta de " + tabela, e); }
            }

            public void guardar(Registo registo) {
                try (var c = cfg.abrirLigacao();
                     var ps = c.prepareStatement("INSERT INTO " + tabela
                             + " (analysis_id,message_id,consumido_em,sucesso) VALUES (?,?,?,?) ON CONFLICT DO NOTHING")) {
                    ps.setString(1, registo.analise());
                    ps.setString(2, registo.mensagem());
                    ps.setObject(3, registo.instante().atOffset(ZoneOffset.UTC));
                    ps.setBoolean(4, registo.sucesso());
                    ps.executeUpdate();
                } catch (SQLException e) { throw new PersistenciaException("Registo de " + tabela, e); }
            }
        };
    }
}
