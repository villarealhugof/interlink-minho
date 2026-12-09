package pt.interlink.selecao;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pt.interlink.realtime.AtualizacaoViagem;
import pt.interlink.realtime.CapturaRealtime;
import pt.interlink.realtime.LeitorGtfsRealtime;
import pt.interlink.realtime.PrevisaoParagem;
import pt.interlink.suporte.RepositorioOfertaGtfs;
import pt.interlink.suporte.RepositorioOfertaGtfs.HorarioParagem;
import pt.interlink.suporte.RepositorioOfertaGtfs.Viagem;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tarefa 12: correspondência de {@code trip_id}, {@code stop_id} e {@code stop_sequence} entre a
 * captura GTFS Realtime {@code dados/realtime/trip_updates (2).pb} (2026-10-19T16:27:08Z) e a
 * oferta estática {@code dados/map/} (TUB-2026-v1).
 *
 * <p>Uma viagem é compatível quando o {@code trip_id} existe na oferta e todas as paragens
 * previstas têm o mesmo {@code stop_id} na mesma {@code stop_sequence}. Os resultados coincidem
 * com {@code scripts/correspondencia_realtime.py}
 * (evidência: {@code docs/evidencias/b1/06_correspondencia_realtime.txt}).</p>
 */
class CorrespondenciaRealtimeTest {

    @Test
    @DisplayName("Captura de 2026-10-19: 3 viagens ausentes, 8 com divergência de sequência e 59 compatíveis")
    void correspondenciaEntreCapturaEOfertaEstatica() throws IOException {
        CapturaRealtime captura = new LeitorGtfsRealtime()
                .ler(Path.of("dados/realtime/trip_updates (2).pb"), "REPRODUCAO_CAPTURA_REAL_2026-10-19");
        RepositorioOfertaGtfs oferta = RepositorioOfertaGtfs.carregarDePasta(Path.of("dados/map"), "TUB-2026-v1");

        Set<String> tripIdsEstaticos = oferta.viagens().stream().map(Viagem::tripId).collect(Collectors.toSet());

        Set<String> ausentes = new TreeSet<>();
        Set<String> divergentes = new TreeSet<>();
        Set<String> compativeis = new TreeSet<>();

        for (AtualizacaoViagem atualizacao : captura.atualizacoes()) {
            String tripId = atualizacao.tripId();
            if (!tripIdsEstaticos.contains(tripId)) {
                ausentes.add(tripId);
                continue;
            }

            Map<Integer, String> stopPorSequencia = new HashMap<>();
            for (HorarioParagem h : oferta.paragensDaViagem(tripId)) {
                stopPorSequencia.put(h.sequencia(), h.stopId());
            }

            boolean coincide = true;
            for (PrevisaoParagem previsao : atualizacao.previsoes()) {
                String stopEstatico = previsao.stopSequence() == null
                        ? null
                        : stopPorSequencia.get(previsao.stopSequence());
                if (stopEstatico == null || !stopEstatico.equals(previsao.stopId())) {
                    coincide = false;
                    break;
                }
            }
            (coincide ? compativeis : divergentes).add(tripId);
        }

        assertEquals(70, captura.numeroAtualizacoes());
        assertEquals(Set.of("5_433", "5_465", "5_497"), ausentes,
                "Viagens da captura sem trip_id na oferta estática");
        assertEquals(Set.of("7_245", "7_246", "24_171", "24_172", "41_200", "41_201", "41_202", "74_234"),
                divergentes, "Viagens com stop_id diferente na mesma stop_sequence");
        assertEquals(59, compativeis.size(), "Viagens compatíveis entregues a B2");

        // As viagens dos exemplos da tarefa 17 (B2) estão entre as compatíveis.
        assertTrue(compativeis.containsAll(List.of("85_27", "90_260", "95_32", "40_130", "19_79", "87_534")));
    }
}