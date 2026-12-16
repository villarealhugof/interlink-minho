package pt.interlink.web;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import java.util.zip.*;

final class FonteGtfs {
    static final List<String> FICHEIROS = List.of("calendar.txt", "calendar_dates.txt",
            "routes.txt", "stops.txt", "trips.txt", "stop_times.txt",
            "agency.txt", "fare_attributes.txt", "fare_rules.txt", "shapes.txt");

    record Validadores(String url, String etag, String modificado) {}

    private final HttpClient cliente = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10)).build();

    // Devolve null apenas quando a fonte confirma que a entrega válida não mudou.
    Validadores obter(String url, Path pasta, Validadores anterior) throws IOException, InterruptedException {
        var resposta = transferir(url, anterior, 32 * 1024 * 1024);
        if (resposta == null) return null;
        extrair(resposta.bytes(), pasta);
        return resposta.validadores();
    }

    record Transferencia(byte[] bytes, Validadores validadores) {}

    Transferencia transferir(String url, Validadores anterior, int limite) throws IOException, InterruptedException {
        var pedido = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20));
        boolean condicional = anterior != null && anterior.url.equals(url)
                && (anterior.etag != null || anterior.modificado != null);
        if (condicional) {
            if (anterior.etag != null) pedido.header("If-None-Match", anterior.etag);
            if (anterior.modificado != null) pedido.header("If-Modified-Since", anterior.modificado);
        }
        var resposta = cliente.send(pedido.build(), HttpResponse.BodyHandlers.ofInputStream());
        byte[] pacote;
        try (InputStream in = resposta.body()) {
            if (condicional && resposta.statusCode() == 304) return null;
            if (resposta.statusCode() != 200) throw new IOException("HTTP " + resposta.statusCode());
            // O timeout do pedido com ofInputStream só cobre a receção dos cabeçalhos.
            try (var timer = Executors.newSingleThreadScheduledExecutor()) {
                var fim = timer.schedule(() -> {
                    try { in.close(); } catch (IOException ignored) { }
                }, 30, TimeUnit.SECONDS);
                try {
                    pacote = in.readNBytes(limite + 1);
                    if (fim.isDone()) throw new IOException("Tempo de transferência excedido");
                } finally {
                    fim.cancel(false);
                }
            }
        }
        if (pacote.length > limite) throw new IOException("ZIP demasiado grande");
        return new Transferencia(pacote, new Validadores(url, resposta.headers().firstValue("ETag").orElse(null),
                resposta.headers().firstValue("Last-Modified").orElse(null)));
    }

    static void extrair(byte[] pacote, Path pasta) throws IOException {
        if (pacote.length > 32 * 1024 * 1024) throw new IOException("ZIP demasiado grande");
        try (var zip = new ZipInputStream(new ByteArrayInputStream(pacote))) {
            int restante = 128 * 1024 * 1024;
            int entradas = 0;
            String prefixo = null;
            byte[] bloco = new byte[16384];
            for (ZipEntry z; (z = zip.getNextEntry()) != null;) {
                if (++entradas > 100) throw new IOException("Demasiadas entradas");
                String caminho = z.getName();
                int sep = caminho.lastIndexOf('/');
                String nome = caminho.substring(sep + 1);
                boolean usar = FICHEIROS.contains(nome);
                if (usar) {
                    String pai = caminho.substring(0, sep + 1);
                    if ((!pai.isEmpty() && (!pai.matches("[^/\\\\:]+/") || pai.equals("../") || pai.equals("./")))
                            || (prefixo != null && !prefixo.equals(pai)))
                        throw new IOException("Estrutura de pastas ambígua");
                    prefixo = pai;
                }
                // O caminho de saída só pode ser um dos dez nomes conhecidos.
                try (var out = usar ? Files.newOutputStream(pasta.resolve(nome), StandardOpenOption.CREATE_NEW)
                        : OutputStream.nullOutputStream()) {
                    for (int n; (n = zip.read(bloco)) != -1;) {
                        if ((restante -= n) < 0) throw new IOException("Limite de extração excedido");
                        out.write(bloco, 0, n);
                    }
                }
                if (usar && z.getLastModifiedTime() != null)
                    Files.setLastModifiedTime(pasta.resolve(nome), z.getLastModifiedTime());
            }
        }
    }
}
