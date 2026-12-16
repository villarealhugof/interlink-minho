package pt.interlink.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static pt.interlink.web.FonteGtfs.FICHEIROS;

/** Perfil dos ficheiros TUB. As chaves são nomes de colunas, nunca números de linha. */
final class ComparacaoGtfs {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, String> CHAVES = Map.of(
            "agency.txt", "agency_id", "calendar.txt", "service_id",
            "calendar_dates.txt", "service_id date", "fare_attributes.txt", "fare_id",
            "fare_rules.txt", "fare_id route_id origin_id destination_id contains_id",
            "routes.txt", "route_id", "shapes.txt", "shape_id shape_pt_sequence",
            "stops.txt", "stop_id", "stop_times.txt", "trip_id stop_sequence", "trips.txt", "trip_id");
    private static final Map<String, String> CAMPOS = Map.of(
            "agency.txt", "agency_name agency_url agency_timezone",
            "calendar.txt", "monday tuesday wednesday thursday friday saturday sunday start_date end_date",
            "calendar_dates.txt", "exception_type",
            "fare_attributes.txt", "price currency_type payment_method transfers",
            "fare_rules.txt", "fare_id", "routes.txt", "agency_id route_type route_short_name route_long_name",
            "shapes.txt", "shape_pt_lat shape_pt_lon", "stops.txt", "stop_name stop_lat stop_lon",
            "stop_times.txt", "stop_id arrival_time departure_time", "trips.txt", "route_id service_id");

    private record Tabela(List<String> colunas, Map<String, List<String>> linhas, String hash) {}

    static String hash(Path p) throws IOException {
        var sha = sha256();
        try (var in = Files.newBufferedReader(p)) {
            for (String linha; (linha = in.readLine()) != null;) {
                sha.update(linha.getBytes(StandardCharsets.UTF_8));
                sha.update((byte) 10);
            }
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static String assinatura(Path pasta) throws IOException {
        var total = sha256();
        for (String nome : FICHEIROS) total.update(HexFormat.of().parseHex(hash(pasta.resolve(nome))));
        return HexFormat.of().formatHex(total.digest());
    }

    private static void tipo(String campo, String valor) {
        switch (campo) {
            case "date", "start_date", "end_date" -> LocalDate.parse(valor, DateTimeFormatter.BASIC_ISO_DATE);
            case "route_type", "shape_pt_sequence", "stop_sequence", "payment_method", "exception_type" -> {
                if (Integer.parseInt(valor) < 0) throw new IllegalArgumentException(campo);
            }
            case "price", "stop_lat", "stop_lon", "shape_pt_lat", "shape_pt_lon" -> {
                double d = Double.parseDouble(valor);
                if (!Double.isFinite(d) || (campo.endsWith("lat") && Math.abs(d) > 90)
                        || (campo.endsWith("lon") && Math.abs(d) > 180) || (campo.equals("price") && d < 0))
                    throw new IllegalArgumentException(campo);
            }
            case "arrival_time", "departure_time" -> pt.interlink.suporte.TempoGtfs.paraSegundos(valor);
            default -> { }
        }
    }

    private static Tabela ler(Path pasta, String nome, boolean validar, Map<String, Set<String>> refs) throws IOException {
        var p = pasta.resolve(nome);
        if (!Files.isRegularFile(p)) return new Tabela(List.of(), Map.of(), "");
        var linhas = new HashMap<String, List<String>>();
        try (var in = Files.newBufferedReader(p)) {
            String primeira = in.readLine();
            if (primeira == null) throw new IllegalArgumentException(nome + " vazio");
            var colunas = CatalogoParagensGtfs.separarLinhaCsv(primeira.replace("\uFEFF", ""))
                    .stream().map(String::trim).toList();
            if (colunas.size() > 128 || colunas.stream().anyMatch(c -> c.length() > 128))
                throw new IllegalArgumentException(nome + " · cabeçalho demasiado grande");
            var chave = List.of(CHAVES.get(nome).split(" "));
            if (colunas.contains("") || new HashSet<>(colunas).size() != colunas.size()
                    || !colunas.containsAll(chave)) throw new IllegalArgumentException(nome + " · chave inválida");
            if (validar && !colunas.containsAll(List.of(CAMPOS.get(nome).split(" "))))
                throw new IllegalArgumentException(nome + " · faltam atributos obrigatórios");
            int[] indices = chave.stream().mapToInt(colunas::indexOf).toArray();
            var vinculos = colunas.stream().map(c -> refs.get(nome + ":" + c)).toList();
            int numero = 1;
            for (String linha; (linha = in.readLine()) != null;) {
                numero++;
                if (linha.isBlank()) continue;
                if (linha.length() > 16384 || numero > 500001)
                    throw new IllegalArgumentException(nome + " · limite de tamanho do piloto excedido");
                var valores = CatalogoParagensGtfs.separarLinhaCsv(linha);
                if (valores.size() != colunas.size() || linha.indexOf('\0') >= 0)
                    throw new IllegalArgumentException(nome + " · registo inválido na linha " + numero);
                var id = new StringJoiner("\0");
                for (int i : indices) id.add(valores.get(i).trim());
                if (valores.get(indices[0]).isBlank() || linhas.put(id.toString(), valores) != null)
                    throw new IllegalArgumentException(nome + " · chave vazia ou repetida na linha " + numero);
                if (validar) {
                    for (int i = 0; i < colunas.size(); i++) {
                        String campo = colunas.get(i);
                        String valor = valores.get(i).trim();
                        try { tipo(campo, valor); }
                        catch (RuntimeException e) {
                            throw new IllegalArgumentException(nome + " · " + campo + " inválido na linha " + numero);
                        }
                        if (!valor.isEmpty() && vinculos.get(i) != null) vinculos.get(i).add(valor);
                    }
                }
            }
            if (validar && linhas.isEmpty() && !nome.equals("calendar_dates.txt"))
                throw new IllegalArgumentException(nome + " sem registos");
            return new Tabela(colunas, linhas, hash(p));
        }
    }

    static ObjectNode comparar(Path antes, Path depois) throws IOException {
        var n = JSON.createObjectNode();
        var ficheiros = n.putArray("ficheiros");
        var erros = n.putArray("erros");
        Map<String, Set<String>> refs = new HashMap<>();
        for (String campo : List.of("agency.txt:agency_id", "routes.txt:agency_id", "routes.txt:route_id",
                "fare_attributes.txt:fare_id", "fare_rules.txt:fare_id", "fare_rules.txt:route_id",
                "shapes.txt:shape_id", "trips.txt:shape_id")) refs.put(campo, new HashSet<>());
        for (String nome : FICHEIROS) {
            var f = ficheiros.addObject().put("nome", nome);
            try {
                var b = ler(depois, nome, true, refs);
                var a = antes.equals(depois) ? b : ler(antes, nome, false, refs);
                f.put("antes", a.linhas.size()).put("depois", b.linhas.size())
                        .put("hashAntes", a.hash).put("hashDepois", b.hash);
                f.put("chave", CHAVES.get(nome).replace(" ", " + "));
                f.set("atributos", JSON.valueToTree(b.colunas));
                f.set("novos", JSON.valueToTree(b.colunas.stream().filter(k -> !a.colunas.contains(k)).toList()));
                f.set("removidos", JSON.valueToTree(a.colunas.stream().filter(k -> !b.colunas.contains(k)).toList()));
                if (b.hash.isEmpty()) {
                    erros.add(nome + " em falta");
                    f.put("estado", "Em falta");
                    continue;
                }
                f.put("dataFicheiro", Files.getLastModifiedTime(depois.resolve(nome)).toInstant().toString());
                if (a.hash.equals(b.hash)) {
                    f.put("estado", "Igual").put("adicionados", 0).put("eliminados", 0).put("alterados", 0);
                    continue;
                }
                int novas = 0, alteradas = 0;
                var campos = f.putObject("campos");
                var exemplos = f.putArray("exemplos");
                int[] comuns = b.colunas.stream().mapToInt(a.colunas::indexOf).toArray();
                for (var item : b.linhas.entrySet()) {
                    var anterior = a.linhas.get(item.getKey());
                    if (anterior == null) { novas++; continue; }
                    boolean mudou = false;
                    for (int i = 0; i < comuns.length; i++) {
                        int k = comuns[i];
                        if (k < 0 || anterior.get(k).equals(item.getValue().get(i))) continue;
                        mudou = true;
                        String campo = b.colunas.get(i);
                        campos.put(campo, campos.path(campo).asInt() + 1);
                        if (exemplos.size() < 3)
                            exemplos.addObject().put("id", item.getKey().replace('\0', '/')).put("campo", campo)
                                    .put("antes", anterior.get(k)).put("depois", item.getValue().get(i));
                    }
                    if (mudou) alteradas++;
                }
                int excluidas = a.linhas.size() + novas - b.linhas.size();
                f.put("adicionados", novas).put("eliminados", excluidas).put("alterados", alteradas);
                f.put("estado", a.hash.isEmpty() ? "Novo"
                        : !f.path("novos").isEmpty() || !f.path("removidos").isEmpty() ? "Estrutura alterada"
                        : novas + excluidas + alteradas == 0 ? "Ordem ou formato" : "Alterado");
            } catch (IllegalArgumentException ex) {
                f.put("estado", "Inválido");
                erros.add(ex.getMessage());
            }
        }
        if (!refs.get("agency.txt:agency_id").equals(Set.of("TUB"))
                || !refs.get("agency.txt:agency_id").containsAll(refs.get("routes.txt:agency_id")))
            erros.add("Operador da rede incompatível com a TUB");
        if (!refs.get("fare_attributes.txt:fare_id").containsAll(refs.get("fare_rules.txt:fare_id"))
                || !refs.get("routes.txt:route_id").containsAll(refs.get("fare_rules.txt:route_id")))
            erros.add("Tarifários com referências desconhecidas");
        if (!refs.get("shapes.txt:shape_id").containsAll(refs.get("trips.txt:shape_id")))
            erros.add("Viagens com geometria desconhecida");
        return n;
    }
}
