package pt.interlink.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Catálogo leve em memória de paragens ({@code stops.txt}) e linhas ({@code routes.txt} /
 * {@code trips.txt}) da oferta GTFS da TUB, usado exclusivamente pela interface web para
 * apresentar nomes legíveis sem exigir leitura manual de códigos GTFS (requisito RNF05).
 */
public final class CatalogoParagensGtfs {

    public record ParagemGtfs(String stopId, String nome, Double lat, Double lon) {
    }

    public record LinhaGtfs(String routeId, String nomeCurto, String nomeLongo) {
    }

    private final List<ParagemGtfs> paragensOrdenadas;
    private final Map<String, ParagemGtfs> paragensPorId;
    private final Map<String, LinhaGtfs> linhasPorRouteId;
    private final Map<String, String> routePorTripId;
    private final Map<String, String> shapePorTripId;

    private CatalogoParagensGtfs(
            List<ParagemGtfs> paragensOrdenadas,
            Map<String, ParagemGtfs> paragensPorId,
            Map<String, LinhaGtfs> linhasPorRouteId,
            Map<String, String> routePorTripId,
            Map<String, String> shapePorTripId
    ) {
        this.paragensOrdenadas = List.copyOf(paragensOrdenadas);
        this.paragensPorId = Map.copyOf(paragensPorId);
        this.linhasPorRouteId = Map.copyOf(linhasPorRouteId);
        this.routePorTripId = Map.copyOf(routePorTripId);
        this.shapePorTripId = Map.copyOf(shapePorTripId);
    }

    public static CatalogoParagensGtfs carregarDePastaGtfs(Path pastaMap) throws IOException {
        Map<String, ParagemGtfs> paragensMap = new HashMap<>();
        Path stopsPath = pastaMap.resolve("stops.txt");
        if (Files.exists(stopsPath)) {
            for (Map<String, String> linha : lerCsvComAspas(stopsPath)) {
                String id = linha.getOrDefault("stop_id", "").trim();
                String nome = linha.getOrDefault("stop_name", "").trim();
                if (id.isEmpty()) {
                    continue;
                }
                Double lat = parseDoubleOpcional(linha.get("stop_lat"));
                Double lon = parseDoubleOpcional(linha.get("stop_lon"));
                paragensMap.put(id, new ParagemGtfs(id, nome.isEmpty() ? id : nome, lat, lon));
            }
        }

        List<ParagemGtfs> ordenadas = new ArrayList<>(paragensMap.values());
        ordenadas.sort(Comparator.comparingInt((ParagemGtfs p) -> parseIntSeguro(p.stopId()))
                .thenComparing(ParagemGtfs::stopId));

        Map<String, LinhaGtfs> linhasMap = new HashMap<>();
        Path routesPath = pastaMap.resolve("routes.txt");
        if (Files.exists(routesPath)) {
            for (Map<String, String> linha : lerCsvComAspas(routesPath)) {
                String routeId = linha.getOrDefault("route_id", "").trim();
                if (routeId.isEmpty()) {
                    continue;
                }
                String curto = linha.getOrDefault("route_short_name", routeId).trim();
                String longo = linha.getOrDefault("route_long_name", "").trim();
                linhasMap.put(routeId, new LinhaGtfs(routeId, curto.isEmpty() ? routeId : curto, longo));
            }
        }

        Map<String, String> tripRouteMap = new HashMap<>();
        Map<String, String> tripShapeMap = new HashMap<>();
        Path tripsPath = pastaMap.resolve("trips.txt");
        if (Files.exists(tripsPath)) {
            for (Map<String, String> linha : lerCsvComAspas(tripsPath)) {
                String tripId = linha.getOrDefault("trip_id", "").trim();
                String routeId = linha.getOrDefault("route_id", "").trim();
                String shapeId = linha.getOrDefault("shape_id", "").trim();
                if (!tripId.isEmpty() && !routeId.isEmpty()) {
                    tripRouteMap.put(tripId, routeId);
                }
                if (!tripId.isEmpty() && !shapeId.isEmpty()) {
                    tripShapeMap.put(tripId, shapeId);
                }
            }
        }

        return new CatalogoParagensGtfs(ordenadas, paragensMap, linhasMap, tripRouteMap, tripShapeMap);
    }

    java.util.Set<String> linhas() { return linhasPorRouteId.keySet(); }
    java.util.Set<String> idsParagens() { return paragensPorId.keySet(); }

    static CatalogoParagensGtfs vazio() {
        return new CatalogoParagensGtfs(List.of(), Map.of(), Map.of(), Map.of(), Map.of());
    }

    void validar(pt.interlink.suporte.RepositorioOfertaGtfs oferta) {
        oferta.validar(paragensPorId.keySet(), linhasPorRouteId.keySet());
    }

    public List<ParagemGtfs> paragens() {
        return paragensOrdenadas;
    }

    public List<ParagemGtfs> pesquisarParagens(String termo, int limite) {
        if (termo == null || termo.isBlank()) {
            return paragensOrdenadas.stream().limit(limite).toList();
        }
        String q = termo.trim().toLowerCase(Locale.ROOT);
        return paragensOrdenadas.stream()
                .filter(p -> p.stopId().toLowerCase(Locale.ROOT).contains(q)
                        || p.nome().toLowerCase(Locale.ROOT).contains(q))
                .limit(limite)
                .toList();
    }

    public ParagemGtfs paragem(String stopId) {
        return stopId == null ? null : paragensPorId.get(stopId);
    }

    public String shapeIdDaViagem(String tripId) {
        return tripId == null ? null : shapePorTripId.get(tripId);
    }

    public String nomeParagem(String stopId) {
        if (stopId == null) {
            return null;
        }
        ParagemGtfs p = paragensPorId.get(stopId);
        return p != null ? p.nome() : null;
    }

    public LinhaGtfs linhaDaViagem(String tripId) {
        if (tripId == null || tripId.isBlank()) {
            return null;
        }
        String routeId = routePorTripId.get(tripId);
        if (!linhasPorRouteId.isEmpty() && routeId == null && tripId.contains("_")) {
            routeId = tripId.substring(0, tripId.indexOf('_'));
        }
        if (routeId == null) {
            return null;
        }
        return linhasPorRouteId.getOrDefault(routeId, new LinhaGtfs(routeId, routeId, ""));
    }

    private static int parseIntSeguro(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }

    private static Double parseDoubleOpcional(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Parser CSV RFC-4180 com suporte a campos entre aspas e BOM UTF-8. */
    static List<Map<String, String>> lerCsvComAspas(Path ficheiro) throws IOException {
        List<String> linhas = Files.readAllLines(ficheiro, StandardCharsets.UTF_8);
        List<Map<String, String>> registos = new ArrayList<>();
        if (linhas.isEmpty()) {
            return registos;
        }

        String cabecalhoBruto = linhas.get(0).replace("\uFEFF", "");
        List<String> colunas = separarLinhaCsv(cabecalhoBruto);

        for (int i = 1; i < linhas.size(); i++) {
            String linha = linhas.get(i);
            if (linha.isBlank()) {
                continue;
            }
            List<String> valores = separarLinhaCsv(linha);
            Map<String, String> mapa = new HashMap<>();
            for (int c = 0; c < colunas.size() && c < valores.size(); c++) {
                mapa.put(colunas.get(c).trim(), valores.get(c).trim());
            }
            registos.add(mapa);
        }
        return registos;
    }

    static List<String> separarLinhaCsv(String linha) {
        List<String> campos = new ArrayList<>();
        StringBuilder atual = new StringBuilder();
        boolean entreAspas = false;

        for (int i = 0; i < linha.length(); i++) {
            char ch = linha.charAt(i);
            if (ch == '"') {
                if (entreAspas && i + 1 < linha.length() && linha.charAt(i + 1) == '"') {
                    atual.append('"');
                    i++;
                } else {
                    entreAspas = !entreAspas;
                }
            } else if (ch == ',' && !entreAspas) {
                campos.add(atual.toString());
                atual.setLength(0);
            } else {
                atual.append(ch);
            }
        }
        if (entreAspas) throw new IllegalArgumentException("Campo CSV com aspas por fechar");
        campos.add(atual.toString());
        return campos;
    }
}
