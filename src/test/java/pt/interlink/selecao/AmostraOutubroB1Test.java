package pt.interlink.selecao;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.suporte.RepositorioOfertaGtfs;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tarefa 11: cobertura de calendário para 2026-10-19 com a amostra de teste documentada
 * {@code dados/amostra_2026-10-19.json} (gerada por {@code scripts/preparar_amostra_outubro.py}).
 */
class AmostraOutubroB1Test {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final LocalDate DATA_CAPTURA = LocalDate.parse("2026-10-19");
    private static final String VERSAO_AMOSTRA = "TUB-2026-v1-amostra-20261019";

    /** MSG01 de referência com data 2026-10-19, dia completo e a versão de oferta indicada. */
    private static ObjectNode pedidoOutubro(String ofertaVersion) throws IOException {
        ObjectNode msg01 = (ObjectNode) MAPPER.readTree(Path.of("exemplos/186-16/MSG01.json").toFile());
        msg01.put("ofertaVersion", ofertaVersion);
        ObjectNode payload = (ObjectNode) msg01.path("payload");
        payload.put("dataAnalise", "2026-10-19");
        payload.put("horaInicio", "00:00:00");
        payload.put("horaFim", "23:59:59");
        return msg01;
    }

    @Test
    @DisplayName("Oferta original dados/map/ não cobre 2026-10-19: nenhum serviço ativo")
    void ofertaOriginalNaoCobreOutubro() throws IOException {
        RepositorioOfertaGtfs original = RepositorioOfertaGtfs.carregarDePasta(Path.of("dados/map"), "TUB-2026-v1");

        assertTrue(original.servicosAtivos(DATA_CAPTURA).isEmpty());
    }

    @Test
    @DisplayName("Amostra de outubro: serviços 1 e 9 ativos por exceção e B1 seleciona as 59 viagens compatíveis")
    void amostraCobreOutubro() throws IOException {
        RepositorioOfertaGtfs amostra = RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra_2026-10-19.json"));

        assertEquals(VERSAO_AMOSTRA, amostra.ofertaVersion());
        assertEquals(Set.of("1", "9"), amostra.servicosAtivos(DATA_CAPTURA));

        JsonNode msg02 = new SeletorServicosB1(amostra).selecionar(pedidoOutubro(VERSAO_AMOSTRA));

        assertEquals(VERSAO_AMOSTRA, msg02.path("ofertaVersion").asText());
        assertEquals(59, msg02.path("payload").path("servicosAtivos").size());
    }

    @Test
    @DisplayName("Pedido de outubro com a versão original TUB-2026-v1 é rejeitado pela amostra (versões não se misturam)")
    void versaoOriginalNaoUsaAmostra() throws IOException {
        RepositorioOfertaGtfs amostra = RepositorioOfertaGtfs.carregarDeAmostra(Path.of("dados/amostra_2026-10-19.json"));
        ObjectNode pedido = pedidoOutubro("TUB-2026-v1");

        assertThrows(IllegalArgumentException.class, () -> new SeletorServicosB1(amostra).selecionar(pedido));
    }
}