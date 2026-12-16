package pt.interlink.web;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Fontes distintas da mesma rede TUB. A primeira candidata válida é publicada. */
final class FontesHorarios {
    record Candidata(String origem, CatalogoMap.Recurso recurso,
                     FonteGtfs.Transferencia descarga, boolean direta) {}

    private final List<Candidata> candidatas = new ArrayList<>();
    private final Map<String, String> estados = new LinkedHashMap<>();
    private final List<String> falhas = new ArrayList<>();

    void consultar(String url, String nome, FonteGtfs cliente, CatalogoMap.Recurso ativa,
                   Map<String, FonteGtfs.Validadores> validadoresPorUrl) throws InterruptedException {
        if (url == null || url.isBlank()) return;
        try {
            if (url.startsWith("map:")) {
                var r = CatalogoMap.resolver(cliente, url, false);
                candidatas.add(new Candidata(nome, r, null, false));
                estados.put(nome, "Catálogo consultado");
                return;
            }
            // Não usar a data da consulta como se fosse a data de publicação.
            boolean mesma = ativa != null && url.equals(ativa.url()) && nome.equals(ativa.nome());
            var valUrl = mesma && validadoresPorUrl != null ? validadoresPorUrl.get(url) : null;
            var pacote = cliente.transferir(url, valUrl, 32 * 1024 * 1024);
            var recurso = pacote == null ? ativa :
                    new CatalogoMap.Recurso(url, nome, dataHttp(pacote.validadores().modificado()));
            candidatas.add(new Candidata(nome, recurso, pacote, true));
            estados.put(nome, pacote == null ? "Sem alterações" : "ZIP recebido");
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            falhou(nome, erro(e));
        }
    }

    private static Instant dataHttp(String valor) {
        if (valor == null) return null;
        try { return ZonedDateTime.parse(valor, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant(); }
        catch (DateTimeParseException ex) { return null; }
    }

    List<Candidata> porData() {
        // Ordenação estável. Em empate, a fonte do operador é consultada primeiro.
        candidatas.sort(Comparator.comparing(c -> c.recurso().publicado(),
                Comparator.nullsLast(Comparator.reverseOrder())));
        return candidatas;
    }

    static String erro(Exception ex) {
        String m = ex.getMessage();
        if (m != null && (m.matches("HTTP [0-9]+") || m.equals("Calendário anterior ao ativo")
                || m.equals("Publicação anterior à já aceite") || m.equals("Data de publicação por confirmar"))) return m;
        if (ex instanceof IllegalArgumentException) return "Conteúdo GTFS inválido";
        if (ex instanceof java.nio.file.NoSuchFileException) return "Ficheiro obrigatório em falta";
        return ex.getClass().getSimpleName();
    }

    void falhou(String origem, String motivo) {
        estados.put(origem, motivo);
        falhas.add(origem + " · " + motivo);
    }

    String aviso() { return falhas.isEmpty() ? null : String.join(" / ", falhas); }

    Map<String, String> resumo(Candidata escolhida) {
        if (escolhida != null) estados.put(escolhida.origem(), "Fonte selecionada");
        for (var c : candidatas) {
            if (c.recurso().publicado() != null)
                estados.computeIfPresent(c.origem(), (k, v) -> v + " · " +
                        c.recurso().publicado().atZone(ZoneId.of("Europe/Lisbon"))
                                .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")));
        }
        return Map.copyOf(estados);
    }
}
