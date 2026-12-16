package pt.interlink.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.persistencia.ResultadoAnalisePersistido;
import pt.interlink.suporte.RepositorioGeografiaPedonal;
import pt.interlink.suporte.RepositorioOfertaGtfs.HorarioParagem;
import pt.interlink.web.AtualizadorOferta.Oferta;
import pt.interlink.web.CatalogoParagensGtfs.LinhaGtfs;
import pt.interlink.web.CatalogoParagensGtfs.ParagemGtfs;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Construtor de geometria cartográfica para o mapa interativo (Leaflet/OpenStreetMap),
 * combinando traçados reais de {@code shapes.txt}, paragens intermédias de {@code stop_times.txt}
 * / {@code stops.txt}, pontos de transbordo (incluindo ligações inviáveis) e ligações pedonais
 * de {@code COMP08} (assinalando explicitamente quando o percurso pedonal é aproximado).
 */
final class GeometriaPercursoGtfs {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final double COS_LAT_BRAGA = Math.cos(Math.toRadians(41.55));

    private record PontoShape(int seq, double lat, double lon) {}

    private static final Map<Path, Map<String, List<double[]>>> CACHE_SHAPES =
            new LinkedHashMap<>(4, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Path, Map<String, List<double[]>>> eldest) {
                    return size() > 2;
                }
            };

    static ObjectNode construir(
            ResultadoAnalisePersistido resultado,
            String alternativaId,
            Oferta oferta,
            Path pastaOferta,
            RepositorioGeografiaPedonal geografia
    ) {
        JsonNode alternativas = resultado.alternativas();
        if (alternativas == null || !alternativas.isArray() || alternativas.isEmpty()) {
            throw new IllegalArgumentException("A análise não contém alternativas para representar no mapa.");
        }

        JsonNode escolhida = null;
        if (alternativaId == null || alternativaId.isBlank()) {
            escolhida = alternativas.get(0);
        } else {
            for (JsonNode alt : alternativas) {
                if (alternativaId.equals(alt.path("alternativaId").asText())) {
                    escolhida = alt;
                    break;
                }
            }
            if (escolhida == null) {
                throw new IllegalArgumentException("Alternativa não encontrada: " + alternativaId);
            }
        }

        CatalogoParagensGtfs catalogo = oferta != null ? oferta.catalogo() : CatalogoParagensGtfs.vazio();
        Map<String, List<double[]>> shapes = carregarShapes(pastaOferta);

        ObjectNode raiz = JSON.createObjectNode();
        raiz.put("analysisId", resultado.analysisId());
        raiz.put("alternativaId", escolhida.path("alternativaId").asText());
        raiz.put("ofertaVersion", resultado.ofertaVersion());

        double minLat = Double.POSITIVE_INFINITY, maxLat = Double.NEGATIVE_INFINITY;
        double minLon = Double.POSITIVE_INFINITY, maxLon = Double.NEGATIVE_INFINITY;
        boolean temShapes = false;
        boolean temPercursoPedonal = false;
        boolean temPercursoPedonalAproximado = false;
        int totalInviaveis = 0;
        int totalIntermedias = 0;

        ArrayNode segsOut = raiz.putArray("segmentos");
        JsonNode segsIn = escolhida.path("segmentos");
        int totalSegs = segsIn.size();

        for (int idx = 0; idx < totalSegs; idx++) {
            JsonNode seg = segsIn.get(idx);
            String tripId = seg.path("tripId").asText("");
            String origemId = seg.path("origemId").asText("");
            String destinoId = seg.path("destinoId").asText("");
            String horaPartida = seg.path("horaPartida").asText("");
            String horaChegada = seg.path("horaChegada").asText("");

            ObjectNode sOut = segsOut.addObject();
            sOut.put("indice", idx);
            sOut.put("tripId", tripId);
            sOut.put("origemId", origemId);
            sOut.put("destinoId", destinoId);
            sOut.put("horaPartida", horaPartida);
            sOut.put("horaChegada", horaChegada);

            LinhaGtfs linha = catalogo.linhaDaViagem(tripId);
            if (linha != null) {
                sOut.put("routeId", linha.routeId());
                sOut.put("linhaNomeCurto", linha.nomeCurto());
                sOut.put("linhaNomeLongo", linha.nomeLongo());
            }

            List<HorarioParagem> paragensViagem = oferta != null
                    ? extrairSubpercurso(oferta.dados().paragensDaViagem(tripId), origemId, destinoId, horaPartida, horaChegada)
                    : List.of();

            ArrayNode paragensOut = sOut.putArray("paragens");
            List<double[]> coordsParagens = new ArrayList<>();

            if (!paragensViagem.isEmpty()) {
                for (int pIdx = 0; pIdx < paragensViagem.size(); pIdx++) {
                    HorarioParagem hp = paragensViagem.get(pIdx);
                    ParagemGtfs pInfo = catalogo.paragem(hp.stopId());
                    String papel;
                    if (idx == 0 && pIdx == 0) papel = "ORIGEM";
                    else if (idx == totalSegs - 1 && pIdx == paragensViagem.size() - 1) papel = "DESTINO";
                    else if (pIdx == 0 || pIdx == paragensViagem.size() - 1) papel = "TRANSBORDO";
                    else {
                        papel = "INTERMEDIA";
                        totalIntermedias++;
                    }
                    ObjectNode pNode = paragensOut.addObject();
                    pNode.put("stopId", hp.stopId());
                    pNode.put("nome", pInfo != null ? pInfo.nome() : hp.stopId());
                    pNode.put("horaChegada", hp.horaChegada());
                    pNode.put("horaPartida", hp.horaPartida());
                    pNode.put("papel", papel);
                    if (pInfo != null && pInfo.lat() != null && pInfo.lon() != null) {
                        pNode.put("lat", pInfo.lat());
                        pNode.put("lon", pInfo.lon());
                        coordsParagens.add(new double[]{pInfo.lat(), pInfo.lon()});
                        minLat = Math.min(minLat, pInfo.lat());
                        maxLat = Math.max(maxLat, pInfo.lat());
                        minLon = Math.min(minLon, pInfo.lon());
                        maxLon = Math.max(maxLon, pInfo.lon());
                    }
                }
            } else {
                adicionarParagemExtremo(paragensOut, coordsParagens, catalogo.paragem(origemId), origemId,
                        horaPartida, horaPartida, idx == 0 ? "ORIGEM" : "TRANSBORDO");
                adicionarParagemExtremo(paragensOut, coordsParagens, catalogo.paragem(destinoId), destinoId,
                        horaChegada, horaChegada, idx == totalSegs - 1 ? "DESTINO" : "TRANSBORDO");
                for (double[] pt : coordsParagens) {
                    minLat = Math.min(minLat, pt[0]);
                    maxLat = Math.max(maxLat, pt[0]);
                    minLon = Math.min(minLon, pt[1]);
                    maxLon = Math.max(maxLon, pt[1]);
                }
            }

            // Recorte do traçado shapes.txt entre a paragem de embarque e a de desembarque
            String shapeId = catalogo.shapeIdDaViagem(tripId);
            List<double[]> pontosTrajeto = List.of();
            if (shapeId != null && shapes.containsKey(shapeId) && coordsParagens.size() >= 2) {
                pontosTrajeto = recortarShape(
                        shapes.get(shapeId),
                        coordsParagens.getFirst(),
                        coordsParagens.getLast()
                );
            }

            if (pontosTrajeto.size() >= 2) {
                temShapes = true;
                sOut.put("origemGeometria", "SHAPES_TXT");
                sOut.put("aproximada", false);
                sOut.put("shapeId", shapeId);
            } else {
                pontosTrajeto = coordsParagens;
                sOut.put("origemGeometria", "PARAGENS_APROXIMADO");
                sOut.put("aproximada", true);
            }

            ArrayNode ptsOut = sOut.putArray("pontos");
            for (double[] pt : pontosTrajeto) {
                ArrayNode coord = ptsOut.addArray();
                coord.add(pt[0]);
                coord.add(pt[1]);
                minLat = Math.min(minLat, pt[0]);
                maxLat = Math.max(maxLat, pt[0]);
                minLon = Math.min(minLon, pt[1]);
                maxLon = Math.max(maxLon, pt[1]);
            }
        }

        // Transbordos e percursos pedonais diferenciados
        ArrayNode trsOut = raiz.putArray("transbordos");
        for (JsonNode tr : escolhida.path("transbordos")) {
            String pChegadaId = tr.path("paragemChegadaId").asText("");
            String pPartidaId = tr.path("paragemPartidaId").asText("");
            String classificacao = tr.path("classificacao").asText("");
            boolean mesmaParagem = pChegadaId.equals(pPartidaId);
            boolean inviavel = "INVIAVEL".equals(classificacao);
            if (inviavel) totalInviaveis++;

            ParagemGtfs pCheg = catalogo.paragem(pChegadaId);
            ParagemGtfs pPart = catalogo.paragem(pPartidaId);

            ObjectNode tOut = trsOut.addObject();
            tOut.put("transbordoId", tr.path("transbordoId").asText(""));
            tOut.put("paragemChegadaId", pChegadaId);
            tOut.put("paragemChegadaNome", pCheg != null ? pCheg.nome() : pChegadaId);
            tOut.put("paragemPartidaId", pPartidaId);
            tOut.put("paragemPartidaNome", pPart != null ? pPart.nome() : pPartidaId);
            tOut.put("horaChegada", tr.path("horaChegada").asText(""));
            tOut.put("horaPartida", tr.path("horaPartida").asText(""));
            tOut.put("classificacao", classificacao);
            tOut.put("esperaProlongada", tr.path("esperaProlongada").asBoolean(false));
            tOut.put("inviavel", inviavel);
            tOut.put("mesmaParagem", mesmaParagem);
            tOut.put("pedonal", !mesmaParagem);
            if (tr.hasNonNull("tempoDisponivelSeg")) tOut.put("tempoDisponivelSeg", tr.get("tempoDisponivelSeg").asInt());
            if (tr.hasNonNull("tempoMinimoSeg")) tOut.put("tempoMinimoSeg", tr.get("tempoMinimoSeg").asInt());
            if (tr.hasNonNull("tempoPedonalSeg")) tOut.put("tempoPedonalSeg", tr.get("tempoPedonalSeg").asInt());
            tOut.put("justificacao", tr.path("justificacao").asText(""));

            if (pCheg != null && pCheg.lat() != null && pCheg.lon() != null) {
                tOut.put("latChegada", pCheg.lat());
                tOut.put("lonChegada", pCheg.lon());
                minLat = Math.min(minLat, pCheg.lat());
                maxLat = Math.max(maxLat, pCheg.lat());
                minLon = Math.min(minLon, pCheg.lon());
                maxLon = Math.max(maxLon, pCheg.lon());
            }
            if (pPart != null && pPart.lat() != null && pPart.lon() != null) {
                tOut.put("latPartida", pPart.lat());
                tOut.put("lonPartida", pPart.lon());
                minLat = Math.min(minLat, pPart.lat());
                maxLat = Math.max(maxLat, pPart.lat());
                minLon = Math.min(minLon, pPart.lon());
                maxLon = Math.max(maxLon, pPart.lon());
            }

            if (!mesmaParagem) {
                temPercursoPedonal = true;
                temPercursoPedonalAproximado = true;
                tOut.put("geometriaPedonalAproximada", true);
                tOut.put("notaGeometria",
                        "Percurso pedonal aproximado em linha reta entre paragens (sem geometria de arruamento disponível).");
                if (geografia != null) {
                    var resPed = geografia.consultarPercurso(pChegadaId, pPartidaId);
                    if (resPed.percursoVerificavel()) {
                        if (resPed.fonteGeografica() != null) tOut.put("fontePedonal", resPed.fonteGeografica());
                        if (resPed.tempoPedonalSeg() != null && !tOut.has("tempoPedonalSeg")) {
                            tOut.put("tempoPedonalSeg", resPed.tempoPedonalSeg());
                        }
                    }
                }
                if (pCheg != null && pCheg.lat() != null && pCheg.lon() != null
                        && pPart != null && pPart.lat() != null && pPart.lon() != null) {
                    tOut.put("distanciaMetros", Math.round(distanciaHaversineMetros(
                            pCheg.lat(), pCheg.lon(), pPart.lat(), pPart.lon())));
                }
                ArrayNode pedPts = tOut.putArray("pontosPedonais");
                if (pCheg != null && pCheg.lat() != null && pCheg.lon() != null
                        && pPart != null && pPart.lat() != null && pPart.lon() != null) {
                    pedPts.addArray().add(pCheg.lat()).add(pCheg.lon());
                    pedPts.addArray().add(pPart.lat()).add(pPart.lon());
                }
            }
        }

        if (Double.isFinite(minLat) && Double.isFinite(minLon)) {
            ObjectNode bounds = raiz.putObject("bounds");
            bounds.put("minLat", minLat);
            bounds.put("minLon", minLon);
            bounds.put("maxLat", maxLat);
            bounds.put("maxLon", maxLon);
        }

        ObjectNode resumo = raiz.putObject("resumo");
        resumo.put("temShapes", temShapes);
        resumo.put("temPercursoPedonal", temPercursoPedonal);
        resumo.put("temPercursoPedonalAproximado", temPercursoPedonalAproximado);
        resumo.put("totalInviaveis", totalInviaveis);
        resumo.put("totalParagensIntermedias", totalIntermedias);
        return raiz;
    }

    private static void adicionarParagemExtremo(
            ArrayNode paragensOut,
            List<double[]> coords,
            ParagemGtfs pInfo,
            String stopId,
            String chegada,
            String partida,
            String papel
    ) {
        ObjectNode pNode = paragensOut.addObject();
        pNode.put("stopId", stopId);
        pNode.put("nome", pInfo != null ? pInfo.nome() : stopId);
        pNode.put("horaChegada", chegada);
        pNode.put("horaPartida", partida);
        pNode.put("papel", papel);
        if (pInfo != null && pInfo.lat() != null && pInfo.lon() != null) {
            pNode.put("lat", pInfo.lat());
            pNode.put("lon", pInfo.lon());
            coords.add(new double[]{pInfo.lat(), pInfo.lon()});
        }
    }

    private static List<HorarioParagem> extrairSubpercurso(
            List<HorarioParagem> todas,
            String origemId,
            String destinoId,
            String horaPartida,
            String horaChegada
    ) {
        if (todas == null || todas.isEmpty()) return List.of();
        int inicio = -1;
        for (int i = 0; i < todas.size(); i++) {
            HorarioParagem h = todas.get(i);
            if (origemId.equals(h.stopId()) && (horaPartida.isBlank() || horaPartida.equals(h.horaPartida()))) {
                inicio = i;
                break;
            }
        }
        if (inicio < 0) {
            for (int i = 0; i < todas.size(); i++) {
                if (origemId.equals(todas.get(i).stopId())) {
                    inicio = i;
                    break;
                }
            }
        }
        if (inicio < 0) return List.of();

        int fim = -1;
        for (int i = inicio + 1; i < todas.size(); i++) {
            HorarioParagem h = todas.get(i);
            if (destinoId.equals(h.stopId()) && (horaChegada.isBlank() || horaChegada.equals(h.horaChegada()))) {
                fim = i;
                break;
            }
        }
        if (fim < 0) {
            for (int i = inicio + 1; i < todas.size(); i++) {
                if (destinoId.equals(todas.get(i).stopId())) {
                    fim = i;
                    break;
                }
            }
        }
        if (fim <= inicio) return List.of();
        return todas.subList(inicio, fim + 1);
    }

    private static List<double[]> recortarShape(List<double[]> shape, double[] inicio, double[] fim) {
        if (shape == null || shape.size() < 2) return List.of();
        int idxInicio = indiceMaisProximo(shape, inicio, 0, shape.size() - 1);
        int idxFim = indiceMaisProximo(shape, fim, idxInicio, shape.size() - 1);
        if (idxFim <= idxInicio) {
            int altFim = indiceMaisProximo(shape, fim, 0, shape.size() - 1);
            if (altFim > idxInicio) {
                idxFim = altFim;
            } else {
                return List.of();
            }
        }
        List<double[]> fatia = new ArrayList<>(idxFim - idxInicio + 3);
        fatia.add(inicio);
        for (int i = idxInicio; i <= idxFim; i++) {
            fatia.add(shape.get(i));
        }
        fatia.add(fim);
        return fatia;
    }

    private static double distanciaHaversineMetros(double lat1, double lon1, double lat2, double lon2) {
        double r = 6_371_000.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private static int indiceMaisProximo(List<double[]> pontos, double[] alvo, int de, int ate) {
        int melhor = de;
        double menorDist = Double.POSITIVE_INFINITY;
        for (int i = de; i <= ate; i++) {
            double[] p = pontos.get(i);
            double dLat = p[0] - alvo[0];
            double dLon = (p[1] - alvo[1]) * COS_LAT_BRAGA;
            double d2 = dLat * dLat + dLon * dLon;
            if (d2 < menorDist) {
                menorDist = d2;
                melhor = i;
            }
        }
        return melhor;
    }

    private static Map<String, List<double[]>> carregarShapes(Path pastaOferta) {
        if (pastaOferta == null) return Map.of();
        Path shapesPath = pastaOferta.resolve("shapes.txt").toAbsolutePath().normalize();
        if (!Files.isRegularFile(shapesPath)) return Map.of();

        synchronized (CACHE_SHAPES) {
            Map<String, List<double[]>> emCache = CACHE_SHAPES.get(shapesPath);
            if (emCache != null) return emCache;
        }

        Map<String, List<PontoShape>> bruto = new HashMap<>();
        try (BufferedReader in = Files.newBufferedReader(shapesPath, StandardCharsets.UTF_8)) {
            String header = in.readLine();
            if (header == null) return Map.of();
            String[] cols = header.replace("\uFEFF", "").split(",", -1);
            int idxId = -1, idxLat = -1, idxLon = -1, idxSeq = -1;
            for (int i = 0; i < cols.length; i++) {
                switch (cols[i].trim()) {
                    case "shape_id" -> idxId = i;
                    case "shape_pt_lat" -> idxLat = i;
                    case "shape_pt_lon" -> idxLon = i;
                    case "shape_pt_sequence" -> idxSeq = i;
                    default -> { }
                }
            }
            if (idxId < 0 || idxLat < 0 || idxLon < 0 || idxSeq < 0) return Map.of();
            int maxIdx = Math.max(Math.max(idxId, idxLat), Math.max(idxLon, idxSeq));

            for (String linha; (linha = in.readLine()) != null;) {
                if (linha.isBlank()) continue;
                String[] vals = linha.split(",", -1);
                if (vals.length <= maxIdx) continue;
                String id = vals[idxId].trim();
                if (id.isEmpty()) continue;
                try {
                    double lat = Double.parseDouble(vals[idxLat].trim());
                    double lon = Double.parseDouble(vals[idxLon].trim());
                    int seq = Integer.parseInt(vals[idxSeq].trim());
                    bruto.computeIfAbsent(id, k -> new ArrayList<>()).add(new PontoShape(seq, lat, lon));
                } catch (NumberFormatException ignored) {
                    // Ignora ponto malformado isolado.
                }
            }
        } catch (IOException e) {
            return Map.of();
        }

        Map<String, List<double[]>> resultado = new HashMap<>(bruto.size());
        bruto.forEach((id, lista) -> {
            lista.sort(Comparator.comparingInt(PontoShape::seq));
            List<double[]> coords = new ArrayList<>(lista.size());
            for (PontoShape p : lista) {
                coords.add(new double[]{p.lat(), p.lon()});
            }
            resultado.put(id, List.copyOf(coords));
        });

        synchronized (CACHE_SHAPES) {
            CACHE_SHAPES.put(shapesPath, resultado);
        }
        return resultado;
    }
}
