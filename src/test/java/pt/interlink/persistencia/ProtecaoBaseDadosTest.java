package pt.interlink.persistencia;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ProtecaoBaseDadosTest {

    @Test
    @DisplayName("Bloqueia operações destrutivas sobre a base principal de demonstração")
    void bloqueiaBasePrincipal() {
        assertThrows(IllegalStateException.class,
                () -> ProtecaoBaseDados.exigirBaseDeTestes("jdbc:postgresql://localhost:5432/interlink"));
        assertThrows(IllegalStateException.class,
                () -> ProtecaoBaseDados.exigirBaseDeTestes("jdbc:postgresql://postgres:5432/interlink?sslmode=disable"));
        assertThrows(IllegalStateException.class,
                () -> ProtecaoBaseDados.exigirBaseDeTestes("jdbc:postgresql://localhost:5432/postgres"));
        assertThrows(IllegalStateException.class,
                () -> ProtecaoBaseDados.exigirBaseDeTestes("jdbc:postgresql://localhost:5432/producao"));
    }

    @Test
    @DisplayName("RepositorioPipelinePostgres.limparTabelas recusa limpar a base principal antes de abrir ligação")
    void repositorioRecusaLimparBasePrincipal() {
        RepositorioPipelinePostgres repoPrincipal = new RepositorioPipelinePostgres(
                new ConfiguracaoPostgres("jdbc:postgresql://localhost:5432/interlink", "interlink", "interlink_dev")
        );
        IllegalStateException ex = assertThrows(IllegalStateException.class, repoPrincipal::limparTabelas);
        assertTrue(ex.getMessage().contains("interlink"));
    }

    @Test
    @DisplayName("Autoriza explicitamente bases isoladas de teste (compose.test.yaml)")
    void autorizaBasesDeTeste() {
        assertDoesNotThrow(() -> ProtecaoBaseDados.exigirBaseDeTestes("jdbc:postgresql://localhost:5433/interlink_test"));
        assertDoesNotThrow(() -> ProtecaoBaseDados.exigirBaseDeTestes("jdbc:postgresql://postgres-test:5432/interlink_test"));
        assertDoesNotThrow(() -> ProtecaoBaseDados.exigirBaseDeTestes("jdbc:postgresql://localhost:5433/interlink_teste?ssl=false"));
    }
}
