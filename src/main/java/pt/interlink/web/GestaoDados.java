package pt.interlink.web;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import pt.interlink.web.AtualizadorOferta.Oferta;

final class GestaoDados {
    private static final ObjectMapper JSON = new ObjectMapper();

    static synchronized void registar(Path raiz, Instant agora, AtualizadorOferta.Resultado resultado,
                                      String id, CatalogoMap.Recurso recurso, String motivo) {
        registar(raiz, agora, resultado, id, recurso, null, motivo);
    }

    static synchronized void registar(Path raiz, Instant agora, AtualizadorOferta.Resultado resultado,
                                      String id, CatalogoMap.Recurso recurso, String fonte, String motivo) {
        var n = JSON.createObjectNode().put("instante", agora.toString())
                .put("resultado", resultado.name()).put("versao", id);
        if (fonte != null && !fonte.isBlank()) n.put("fonte", fonte);
        if (motivo != null) n.put("motivo", motivo);
        if (recurso != null && resultado != AtualizadorOferta.Resultado.FALHA) {
            n.put("recurso", recurso.nome());
            if (recurso.publicado() != null) n.put("publicacao", recurso.publicado().toString());
        }
        try {
            Files.createDirectories(raiz);
            Files.writeString(raiz.resolve("historico.jsonl"), n + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("Histórico GTFS indisponível: " + e.getClass().getSimpleName());
        }
    }

    static synchronized Map<String, SelecaoOferta.MetadadosProvenienca> proveniencias(Path raiz) {
        Map<String, SelecaoOferta.MetadadosProvenienca> mapa = new HashMap<>();
        Path ficheiro = raiz.resolve("historico.jsonl");
        if (!Files.exists(ficheiro)) return mapa;
        try (var linhas = Files.newBufferedReader(ficheiro)) {
            for (String linha; (linha = linhas.readLine()) != null;) {
                try {
                    var n = JSON.readTree(linha);
                    String res = n.path("resultado").asText("");
                    if ("FALHA".equals(res)) continue;
                    String versao = n.path("versao").asText("");
                    if (versao.isBlank()) continue;
                    String fonte = n.path("fonte").asText("");
                    String recurso = n.hasNonNull("recurso") ? n.get("recurso").asText() : null;
                    Instant pub = n.hasNonNull("publicacao") ? Instant.parse(n.get("publicacao").asText()) : null;
                    if (!fonte.isBlank() || recurso != null) {
                        mapa.put(versao, new SelecaoOferta.MetadadosProvenienca(
                                fonte.isBlank() ? "Fonte externa" : fonte, recurso, pub));
                    }
                } catch (com.fasterxml.jackson.core.JsonProcessingException | java.time.DateTimeException ignored) {
                    // Ignora registos incompletos.
                }
            }
        } catch (IOException ignored) {
            // Sem histórico legível.
        }
        return mapa;
    }

    static synchronized JsonNode ultimoRegistoHistorico(Path raiz) {
        Path ficheiro = raiz.resolve("historico.jsonl");
        if (!Files.exists(ficheiro)) return null;
        String ultima = null;
        try (var linhas = Files.newBufferedReader(ficheiro)) {
            for (String linha; (linha = linhas.readLine()) != null;) {
                if (!linha.isBlank()) ultima = linha;
            }
            return ultima == null ? null : JSON.readTree(ultima);
        } catch (IOException e) {
            return null;
        }
    }

    static Instant ultimaPublicacao(Path raiz) throws IOException {
        Path ficheiro = raiz.resolve("historico.jsonl");
        if (!Files.exists(ficheiro)) return null;
        Instant ultima = null;
        try (var linhas = Files.newBufferedReader(ficheiro)) {
            for (String linha; (linha = linhas.readLine()) != null;) {
                try {
                    var n = JSON.readTree(linha);
                    if (n.hasNonNull("publicacao")) ultima = Instant.parse(n.get("publicacao").asText());
                } catch (com.fasterxml.jackson.core.JsonProcessingException | java.time.DateTimeException ignored) {
                    // Um registo incompleto não invalida publicações já confirmadas.
                }
            }
        }
        return ultima;
    }

    private static synchronized void historico(Path raiz, ObjectNode painel) {
        var historico = painel.putArray("historico");
        Path ficheiro = raiz.resolve("historico.jsonl");
        if (!Files.exists(ficheiro)) return;
        try (var linhas = Files.lines(ficheiro)) {
            var recentes = new ArrayDeque<String>();
            linhas.forEach(l -> {
                if (recentes.size() == 50) recentes.removeFirst();
                recentes.addLast(l);
            });
            while (!recentes.isEmpty()) historico.add(JSON.readTree(recentes.removeLast()));
        } catch (IOException e) {
            painel.put("aviso", "Histórico incompleto");
        }
    }

    private static ObjectNode resumo(Oferta o) {
        var d = o.dados();
        return JSON.createObjectNode().put("versao", o.id()).put("inicio", d.inicio().toString())
                .put("fim", d.fim().toString()).put("paragens", o.catalogo().paragens().size())
                .put("linhas", o.catalogo().linhas().size()).put("viagens", d.viagens().size())
                .put("horarios", d.viagens().stream().mapToLong(v -> d.paragensDaViagem(v.tripId()).size()).sum());
    }

    private static void diferenca(ObjectNode painel, String campo, Set<String> a, Set<String> b) {
        var valores = painel.putArray(campo);
        a.stream().filter(id -> !b.contains(id)).sorted().forEach(valores::add);
    }

    static ObjectNode painel(Path raiz, Oferta atual, Oferta anterior, Set<String> ids) {
        ObjectNode n = JSON.createObjectNode();
        n.set("ativa", resumo(atual));
        n.set("versoes", JSON.valueToTree(ids));
        historico(raiz, n);
        if (anterior != null) {
            n.set("anterior", resumo(anterior));
            var a = atual.catalogo();
            var b = anterior.catalogo();
            diferenca(n, "novasParagens", a.idsParagens(), b.idsParagens());
            diferenca(n, "paragensRemovidas", b.idsParagens(), a.idsParagens());
            diferenca(n, "novasLinhas", a.linhas(), b.linhas());
            diferenca(n, "linhasRemovidas", b.linhas(), a.linhas());
            var alteradas = n.putArray("viagensAlteradas");
            for (var v : atual.dados().viagens()) {
                var antiga = anterior.dados().paragensDaViagem(v.tripId());
                if (!antiga.isEmpty() && !antiga.equals(atual.dados().paragensDaViagem(v.tripId())))
                    alteradas.add(v.tripId());
            }
        }
        return n;
    }
}
