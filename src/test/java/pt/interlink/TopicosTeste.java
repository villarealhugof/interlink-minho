package pt.interlink;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import pt.interlink.persistencia.ProtecaoBaseDados;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

/** Isola cada ensaio de outras rotas, mensagens retidas e grupos de consumidores. */
public final class TopicosTeste implements AutoCloseable {
    private final String broker = ProtecaoBaseDados.brokerTestes();
    private final String prefixo = "teste." + UUID.randomUUID() + ".msg";
    private final List<String> nomes;

    public TopicosTeste(int primeiro, int ultimo) throws Exception {
        nomes = IntStream.rangeClosed(primeiro, ultimo).mapToObj(this::nome).toList();
        try (var admin = cliente()) {
            admin.createTopics(nomes.stream().map(n -> new NewTopic(n, 3, (short) 1)
                    .configs(Map.of("max.message.bytes", "10485760", "retention.ms", "3600000")))
                    .toList()).all().get(30, TimeUnit.SECONDS);
        }
    }

    private Admin cliente() {
        return Admin.create(Map.of("bootstrap.servers", broker,
                "default.api.timeout.ms", (int) Duration.ofSeconds(30).toMillis()));
    }

    public String nome(int numero) { return prefixo + numero; }

    public String saida(int numero) {
        return "kafka:" + nome(numero) + "?brokers=" + broker + "&synchronous=true&maxRequestSize=10485760";
    }

    public String entrada(int numero) {
        return "kafka:" + nome(numero) + "?brokers=" + broker + "&groupId=" + nome(numero)
                + "&autoOffsetReset=earliest&maxPartitionFetchBytes=10485760";
    }

    public String entradaManual(int numero) {
        return entrada(numero) + "&autoCommitEnable=false&allowManualCommit=true&breakOnFirstError=true";
    }

    @Override public void close() throws Exception {
        // Apenas os tópicos privados criados por esta instância.
        try (var admin = cliente()) {
            admin.deleteTopics(nomes).all().get(30, TimeUnit.SECONDS);
        }
    }
}
