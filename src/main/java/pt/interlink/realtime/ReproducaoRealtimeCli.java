
package pt.interlink.realtime;

import java.nio.file.Path;
import java.time.Instant;

/**
 * Comando local de reprodução offline
 * da captura GTFS Realtime de 19 de outubro de 2026.
 */
public final class ReproducaoRealtimeCli {

    private static final Path FICHEIRO = Path.of(
            "dados/realtime/trip_updates (2).pb"
    );

    private static final String ORIGEM =
            "REPRODUCAO_CAPTURA_REAL_2026-10-19";

    private static final Instant INSTANTE_ESPERADO =
            Instant.parse("2026-10-19T16:27:08Z");

    private ReproducaoRealtimeCli() {
    }

    public static void main(String[] args) {

        try {

            String tripId = null;
            String stopId = null;

            // Interpretar os argumentos do comando.
            for (int i = 0; i < args.length; i++) {

                switch (args[i]) {

                    case "--trip" -> {

                        if (tripId != null
                                || i + 1 >= args.length
                                || args[i + 1].startsWith("--")
                                || args[i + 1].isBlank()) {

                            throw new IllegalArgumentException(
                                    "Indique um tripId valido."
                            );
                        }

                        tripId = args[++i];
                    }

                    case "--stop" -> {

                        if (stopId != null
                                || i + 1 >= args.length
                                || args[i + 1].startsWith("--")
                                || args[i + 1].isBlank()) {

                            throw new IllegalArgumentException(
                                    "Indique um stopId valido."
                            );
                        }

                        stopId = args[++i];
                    }

                    default -> throw new IllegalArgumentException(
                            "Argumento desconhecido: " + args[i]
                    );
                }
            }

            // Ler a captura local.
            LeitorGtfsRealtime leitor =
                    new LeitorGtfsRealtime();

            CapturaRealtime captura =
                    leitor.ler(FICHEIRO, ORIGEM);

            // Confirmar a identidade temporal da captura.
            if (!INSTANTE_ESPERADO.equals(
                    captura.instanteCaptura())) {

                throw new IllegalStateException(
                        "O ficheiro nao corresponde ao "
                                + "instante esperado da captura."
                );
            }

            apresentarResumo(captura);

            // Apresentar previsões quando existem filtros.
            if (tripId != null || stopId != null) {
                apresentarPrevisoes(captura, tripId, stopId);
            }

        } catch (Exception e) {

            System.err.println(
                    "Erro na reproducao da captura: "
                            + e.getMessage()
            );

            System.exit(1);
        }
    }

    private static void apresentarResumo(
            CapturaRealtime captura
    ) {

        System.out.println(
                "=== REPRODUCAO OFFLINE DE CAPTURA REAL ==="
        );

        System.out.println(
                "Origem: " + captura.origemCaptura()
        );

        System.out.println(
                "Ficheiro: " + FICHEIRO
        );

        System.out.println(
                "Versao GTFS Realtime: "
                        + captura.versaoGtfsRealtime()
        );

        System.out.println(
                "Instante UTC: "
                        + captura.instanteCaptura()
        );

        System.out.println(
                "Instante local: "
                        + captura.instanteCapturaLocal()
        );

        System.out.println(
                "Atualizacoes de viagem: "
                        + captura.numeroAtualizacoes()
        );
    }

    private static void apresentarPrevisoes(
            CapturaRealtime captura,
            String tripId,
            String stopId
    ) {

        System.out.println();
        System.out.println("=== CONSULTA OPERACIONAL ===");

        System.out.println(
                "Filtro tripId: "
                        + (tripId == null ? "TODOS" : tripId)
        );

        System.out.println(
                "Filtro stopId: "
                        + (stopId == null ? "TODOS" : stopId)
        );

        int totalViagens = 0;
        int totalPrevisoes = 0;

        for (AtualizacaoViagem viagem
                : captura.atualizacoes()) {

            if (tripId != null
                    && !tripId.equals(viagem.tripId())) {
                continue;
            }

            var previsoes = stopId == null
                    ? viagem.previsoes()
                    : viagem.previsoesPorParagem(stopId);

            if (stopId != null && previsoes.isEmpty()) {
                continue;
            }

            totalViagens++;

            System.out.println();
            System.out.println(
                    "Viagem: " + apresentarValor(viagem.tripId())
            );

            System.out.println(
                    "Data de servico: "
                            + apresentarValor(viagem.dataServico())
            );

            System.out.println(
                    "Estado da viagem: "
                            + viagem.scheduleRelationship()
            );

            for (PrevisaoParagem previsao : previsoes) {

                totalPrevisoes++;

                System.out.println(
                        "  Paragem: "
                                + apresentarValor(previsao.stopId())
                );

                System.out.println(
                        "  Sequencia: "
                                + apresentarValor(
                                        previsao.stopSequence()
                                )
                );

                System.out.println(
                        "  Estado da paragem: "
                                + previsao.scheduleRelationship()
                );

                System.out.println(
                        "  Chegada prevista: "
                                + apresentarValor(
                                        previsao.chegadaPrevistaLocal()
                                )
                );

                System.out.println(
                        "  Partida prevista: "
                                + apresentarValor(
                                        previsao.partidaPrevistaLocal()
                                )
                );

                System.out.println(
                        "  Atraso chegada (s): "
                                + apresentarValor(
                                        previsao.atrasoChegadaSeg()
                                )
                );

                System.out.println(
                        "  Atraso partida (s): "
                                + apresentarValor(
                                        previsao.atrasoPartidaSeg()
                                )
                );

                System.out.println("  --------------------");
            }
        }

        System.out.println();
        System.out.println(
                "Atualizacoes de viagem encontradas: "
                        + totalViagens
        );

        System.out.println(
                "Atualizacoes de paragem encontradas: "
                        + totalPrevisoes
        );

        if (totalViagens == 0) {
            System.out.println(
                    "Nenhum resultado para os filtros indicados."
            );
        }
    }

    private static String apresentarValor(Object valor) {

        return valor == null
                ? "SEM_DADOS"
                : valor.toString();
    }
}
