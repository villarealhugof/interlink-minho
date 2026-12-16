package pt.interlink.suporte;

import java.net.InetAddress;

/**
 * Leitura centralizada da configuração externalizada da Pipeline B (Secção 6.5 do guião M3),
 * permitindo configurar nomes de tópicos, grupos de consumidores, prazos e limites via
 * variáveis de ambiente sem alterar código nem recompilar os filtros.
 */
public final class ConfiguracaoPipeline {

    private static final String REPLICA_ID = resolverReplica();

    private ConfiguracaoPipeline() {
    }

    public static String topicoEntrada(String padrao) {
        return ambiente("TOPICO_ENTRADA", padrao);
    }

    public static String topicoSaida(String padrao) {
        return ambiente("TOPICO_SAIDA", padrao);
    }

    public static String groupId(String padrao) {
        return ambiente("GROUP_ID", padrao);
    }

    public static long prazoSegundos() {
        return ambienteLong("PRAZO_SEGUNDOS", 60L);
    }

    public static long outboxPeriodoMs() {
        return ambienteLong("OUTBOX_PERIODO_MS", 2_000L);
    }

    public static int kafkaMaxRequestBytes() {
        return inteiroPositivo("KAFKA_MAX_REQUEST_BYTES", 10_485_760);
    }

    /** O JSON da ocorrência pode expandir caracteres de controlo até seis vezes. */
    public static int limiteEventos() {
        return inteiroPositivo("KAFKA_EVENTO_MAX_BYTES", 67_108_864);
    }

    public static int inteiroPositivo(String nome, int padrao) {
        long valor = ambienteLong(nome, padrao);
        return valor <= Integer.MAX_VALUE ? (int) valor : padrao;
    }

    /** Identificador da réplica/contentor atual para correlação de logs (Secção 6.6). */
    public static String identificadorReplica() {
        return REPLICA_ID;
    }

    public static String ambiente(String nome, String padrao) {
        String valor = System.getenv(nome);
        return (valor == null || valor.isBlank()) ? padrao : valor.trim();
    }

    public static long ambienteLong(String nome, long padrao) {
        String valor = System.getenv(nome);
        if (valor == null || valor.isBlank()) {
            return padrao;
        }
        try {
            long parsed = Long.parseLong(valor.trim());
            return parsed > 0 ? parsed : padrao;
        } catch (NumberFormatException e) {
            return padrao;
        }
    }

    private static String resolverReplica() {
        String host = System.getenv("HOSTNAME");
        if (host != null && !host.isBlank()) {
            return host.trim();
        }
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return "local";
        }
    }
}
