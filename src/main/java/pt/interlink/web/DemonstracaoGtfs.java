package pt.interlink.web;

import com.sun.net.httpserver.HttpServer;
import pt.interlink.persistencia.RepositorioPipelineMemoria;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.*;

/** Entradas exclusivas de compose.demo.yaml. A fonte e a aplicação são processos distintos. */
public final class DemonstracaoGtfs {
    private enum Cenario { V1, V2, INVALIDO, OFFLINE }

    public static void main(String[] args) throws Exception {
        if ("health".equals(args[0])) {
            var c = (HttpURLConnection) URI.create("http://127.0.0.1:8090/health").toURL().openConnection();
            c.setConnectTimeout(1500);
            c.setReadTimeout(1500);
            try {
                if (c.getResponseCode() != 204) throw new IOException("Fonte ainda indisponível");
            } finally {
                c.disconnect();
            }
            return;
        }
        var endereco = new InetSocketAddress(System.getenv().getOrDefault("DEMO_BIND", "127.0.0.1"), 8090);
        if ("fonte".equals(args[0])) {
            fonte(endereco).start();
        } else {
            if (!Boolean.parseBoolean(System.getenv("GTFS_SIMULACAO")) || System.getenv("GTFS_DIR") == null)
                throw new IllegalStateException("Usar o ambiente isolado de demonstração");
            var repo = new RepositorioPipelineMemoria();
            var dados = Path.of("dados");
            Clock clock = Clock.systemUTC();
            var servico = new ServicoDemonstracaoWeb(repo,
                    ServicoDemonstracaoWeb.criarEnviadorPipelineLocal(repo, dados, clock),
                    "local", dados, Path.of("exemplos"), clock);
            servico.iniciarAtualizacao();
            new ServidorWebInterlink(new InetSocketAddress(endereco.getAddress(), 8081),
                    servico, Path.of("assets")).iniciar();
        }
    }

    static HttpServer fonte(InetSocketAddress endereco) throws IOException {
        var servidor = HttpServer.create(endereco, 0);
        var atual = new AtomicReference<>(Cenario.V1);
        // O cenário OFFLINE simula falha do ZIP sem desligar o servidor de demonstração.
        servidor.createContext("/health", ex -> {
            try (ex) {
                ex.sendResponseHeaders(204, -1);
            }
        });
        servidor.createContext("/oferta.zip", ex -> {
            try (ex) {
                var c = atual.get();
                if (c == Cenario.OFFLINE) {
                    ex.sendResponseHeaders(503, -1);
                    return;
                }
                String tag = "W/\"simulacao-" + c + "\"";
                ex.getResponseHeaders().set("ETag", tag);
                if (tag.equals(ex.getRequestHeaders().getFirst("If-None-Match"))) {
                    ex.sendResponseHeaders(304, -1);
                    return;
                }
                ex.getResponseHeaders().set("Content-Type", "application/zip");
                ex.sendResponseHeaders(200, 0);
                try (var zip = new ZipOutputStream(ex.getResponseBody())) {
                    for (String nome : FonteGtfs.FICHEIROS) {
                        Path ficheiro = Path.of("dados/map", nome);
                        zip.putNextEntry(new ZipEntry("tub_2026/" + nome));
                        if (nome.equals("calendar.txt") && c != Cenario.V1) {
                            String fim = c == Cenario.V2 ? "20261031" : "20260101";
                            zip.write(Files.readString(ficheiro).replace("20261012", fim)
                                    .getBytes(StandardCharsets.UTF_8));
                        } else Files.copy(ficheiro, zip);
                        zip.closeEntry();
                    }
                }
            }
        });
        servidor.createContext("/", ex -> {
            try (ex) {
                if ("POST".equals(ex.getRequestMethod())) {
                    try {
                        atual.set(Cenario.valueOf(ex.getRequestURI().getPath().substring(1)));
                    } catch (IllegalArgumentException e) {
                        ex.sendResponseHeaders(400, -1);
                        return;
                    }
                    ex.getResponseHeaders().set("Location", "/");
                    ex.sendResponseHeaders(303, -1);
                    return;
                }
                String html = """
                    <!doctype html><html lang="pt"><meta charset="utf-8"><title>Simulação GTFS</title>
                    <style>body{font:18px system-ui;max-width:680px;margin:10vh auto;padding:24px;color:#004457}
                    button{background:#006c88;color:white;padding:12px;border:0;border-radius:6px;cursor:pointer}</style>
                    <h1>Simulação da fonte TUB</h1><p>Cenário ativo <strong>%s</strong></p>
                    <form method="post"><button formaction="/V1">V1 · Original</button>
                    <button formaction="/V2">V2 · Até 31/10/2026</button>
                    <button formaction="/INVALIDO">Inválido</button>
                    <button formaction="/OFFLINE">Offline</button></form>
                    <p>Escolhe o cenário e clica em «Verificar agora» na aplicação.
                    A extensão do calendário é fictícia.</p></html>
                    """.formatted(atual.get());
                byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                ex.getResponseHeaders().set("Cache-Control", "no-store");
                ex.sendResponseHeaders(200, bytes.length);
                ex.getResponseBody().write(bytes);
            }
        });
        return servidor;
    }
}
