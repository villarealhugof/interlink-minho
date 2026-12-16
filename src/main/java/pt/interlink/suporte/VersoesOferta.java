package pt.interlink.suporte;

import java.io.*;
import java.nio.file.Path;

/** B1 só abre diretórios imutáveis identificados na MSG01. */
public final class VersoesOferta {
    private final RepositorioOfertaGtfs base;
    private final Path raiz;
    private RepositorioOfertaGtfs recente;

    public static Path raiz(Path dados) {
        return Path.of(System.getenv().getOrDefault("GTFS_DIR", dados.resolve("versoes").toString()));
    }

    public VersoesOferta(RepositorioOfertaGtfs base, Path raiz) {
        this.base = base;
        this.raiz = raiz;
    }

    public static Path pasta(Path raiz, String versao) {
        if (!versao.matches("gtfs-[0-9a-f]{64}")) throw new IllegalArgumentException("Versão GTFS desconhecida");
        return raiz.resolve(versao);
    }

    public synchronized RepositorioOfertaGtfs obter(String versao) {
        if (base.ofertaVersion().equals(versao)) return base;
        if (recente == null || !recente.ofertaVersion().equals(versao)) {
            try {
                recente = RepositorioOfertaGtfs.carregarDePasta(pasta(raiz, versao), versao);
            } catch (IOException e) {
                throw new UncheckedIOException("Versão GTFS inacessível", e);
            }
        }
        return recente;
    }
}
