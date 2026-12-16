package pt.interlink.web;

import com.fasterxml.jackson.databind.*;
import java.io.IOException;
import java.net.URI;
import java.time.*;
import java.util.*;

final class CatalogoMap {
    static final String BRAGA = "map:operador-de-sptp-de-braga";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> DOMINIOS = Set.of("minhoaccesspoint.eu", "map.mobility.ubiwhere.com");
    record Recurso(String url, String nome, Instant publicado) {}

    static Recurso resolver(FonteGtfs cliente, String origem, boolean realtime) throws Exception {
        if (!origem.startsWith("map:")) return new Recurso(origem, "Fonte direta", null);
        if (!BRAGA.equals(origem)) throw new IOException("Identificador MAP inválido");
        String url = "https://map.mobility.ubiwhere.com/api/3/action/package_show?id=" + origem.substring(4);
        var resposta = cliente.transferir(url, null, 2_000_000);
        return escolher(JSON.readTree(resposta.bytes()).path("result").path("resources"), realtime);
    }

    static Recurso escolher(JsonNode recursos, boolean realtime) throws IOException {
        Recurso melhor = null;
        for (var r : recursos) {
            if (!"active".equals(r.path("state").asText("active"))) continue;
            String url = r.path("url").asText();
            String nome = r.path("name").asText();
            String titulo = nome.toLowerCase(Locale.ROOT);
            if (realtime ? !(titulo.replace(" ", "_").contains("trip_updates") && url.endsWith(".pb"))
                    : !(titulo.contains("gtfs") && url.toLowerCase(Locale.ROOT).endsWith(".zip"))) continue;
            var uri = URI.create(url);
            if (!"https".equals(uri.getScheme()) || !DOMINIOS.contains(uri.getHost()) || uri.getUserInfo() != null)
                throw new IOException("Origem MAP inesperada");
            String data = r.path("last_modified").asText("");
            if (data.isBlank()) data = r.path("created").asText();
            Instant quando = data.endsWith("Z") ? Instant.parse(data)
                    : LocalDateTime.parse(data).toInstant(ZoneOffset.UTC);
            if (melhor == null || quando.isAfter(melhor.publicado)) melhor = new Recurso(url, nome, quando);
        }
        if (melhor == null) throw new IOException("Recurso MAP ausente");
        return melhor;
    }
}
