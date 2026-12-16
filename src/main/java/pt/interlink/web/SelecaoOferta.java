package pt.interlink.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.realtime.CapturaRealtime;
import pt.interlink.web.AtualizadorOferta.Oferta;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * Seleção inteligente da oferta GTFS Schedule mais adequada para uma análise,
 * considerando data solicitada, cobertura temporal e geográfica, integridade dos
 * dez ficheiros do perfil TUB, compatibilidade com GTFS Realtime e proveniência,
 * produzindo uma explicação estruturada da decisão para apresentação ao utilizador.
 */
final class SelecaoOferta {

    private static final ObjectMapper JSON = new ObjectMapper();

    record MetadadosProvenienca(String fonte, String recurso, Instant publicacao) {
        static MetadadosProvenienca local(String versao) {
            return new MetadadosProvenienca("Oferta local", versao, null);
        }
    }

    record CandidataOferta(
            Oferta oferta,
            Path pasta,
            boolean ativa,
            int ordemPublicacao,
            MetadadosProvenienca proveniencia
    ) {}

    record DecisaoOferta(String versao, ObjectNode explicacao) {}

    private record AvaliacaoCandidata(
            CandidataOferta candidata,
            boolean cobreData,
            int servicosAtivos,
            boolean cobreGeografia,
            boolean integridadeCompleta,
            String nivelIntegridade,
            String compatibilidadeRt,
            int pontuacao
    ) {}

    static DecisaoOferta selecionar(
            List<CandidataOferta> candidatas,
            LocalDate data,
            String origemId,
            String destinoId,
            CapturaRealtime capturaRt
    ) {
        List<AvaliacaoCandidata> elegiveis = new ArrayList<>();
        List<ObjectNode> descartadas = new ArrayList<>();

        for (CandidataOferta c : candidatas) {
            boolean cobreData = c.oferta().dados().cobre(data);
            int servicos = cobreData ? c.oferta().dados().servicosAtivos(data).size() : 0;
            boolean cobreOrigem = c.oferta().catalogo().nomeParagem(origemId) != null;
            boolean cobreDestino = c.oferta().catalogo().nomeParagem(destinoId) != null;
            boolean cobreGeo = cobreOrigem && cobreDestino;

            if (!cobreData || !cobreGeo) {
                descartadas.add(descreverDescartada(c, data, cobreData, cobreOrigem, cobreDestino));
                continue;
            }

            boolean completa = verificarIntegridadeCompleta(c.pasta());
            String nivelIntegridade = completa ? "COMPLETA_10_FICHEIROS" : "PARCIAL";
            String compatRt = avaliarCompatibilidadeRt(c.ativa(), data, capturaRt);

            int pontos = 0;
            if (completa) pontos += 30;
            else pontos += 10;
            if (servicos > 0) pontos += 25;
            if ("COMPATIVEL".equals(compatRt)) pontos += 20;
            if (c.ativa()) pontos += 15;
            else pontos += Math.max(1, 10 - c.ordemPublicacao());
            pontos += pesoProvenienca(c.proveniencia().fonte());

            elegiveis.add(new AvaliacaoCandidata(
                    c, cobreData, servicos, cobreGeo, completa, nivelIntegridade, compatRt, pontos
            ));
        }

        if (elegiveis.isEmpty()) {
            StringBuilder detalhe = new StringBuilder(
                    "Dados GTFS insuficientes para " + data + " ou para as paragens pedidas (" + origemId + " -> " + destinoId + ")."
            );
            if (!candidatas.isEmpty()) {
                detalhe.append(" Ofertas disponíveis: ");
                for (int i = 0; i < candidatas.size(); i++) {
                    CandidataOferta c = candidatas.get(i);
                    if (i > 0) detalhe.append("; ");
                    detalhe.append(c.oferta().id())
                            .append(" [").append(c.proveniencia().fonte()).append("] (")
                            .append(c.oferta().dados().inicio()).append(" a ")
                            .append(c.oferta().dados().fim()).append(")");
                }
                detalhe.append(".");
            }
            throw new IllegalArgumentException(detalhe.toString());
        }

        elegiveis.sort(Comparator
                .comparingInt(AvaliacaoCandidata::pontuacao).reversed()
                .thenComparingInt(a -> a.candidata().ordemPublicacao()));

        AvaliacaoCandidata escolhida = elegiveis.getFirst();
        for (int i = 1; i < elegiveis.size(); i++) {
            AvaliacaoCandidata outra = elegiveis.get(i);
            ObjectNode d = JSON.createObjectNode();
            d.put("versao", outra.candidata().oferta().id());
            d.put("proveniencia", outra.candidata().proveniencia().fonte());
            d.put("inicio", outra.candidata().oferta().dados().inicio().toString());
            d.put("fim", outra.candidata().oferta().dados().fim().toString());
            d.put("motivo", "Elegível, mas preterida face à oferta selecionada (pontuação "
                    + outra.pontuacao() + " vs. " + escolhida.pontuacao() + ").");
            descartadas.add(d);
        }

        return new DecisaoOferta(
                escolhida.candidata().oferta().id(),
                construirExplicacao(escolhida, data, descartadas)
        );
    }

    /**
     * Constrói a explicação automática para uma análise já persistida (ex.: em GET /api/analises/{id}),
     * preservando a rastreabilidade mesmo quando a oferta ativa já mudou ou a oferta histórica expirou.
     */
    static ObjectNode explicarPersistida(
            String versaoEscolhida,
            Oferta ofertaEscolhida,
            Path pastaEscolhida,
            Oferta ofertaAtiva,
            MetadadosProvenienca proveniencia,
            MetadadosProvenienca provenienciaAtiva,
            LocalDate data,
            String origemId,
            String destinoId,
            CapturaRealtime capturaRt
    ) {
        ObjectNode n = JSON.createObjectNode();
        boolean ehAtiva = ofertaAtiva != null && versaoEscolhida.equals(ofertaAtiva.id());
        n.put("versaoEscolhida", versaoEscolhida);
        n.put("ativa", ehAtiva);
        n.put("ofertaHistorica", !ehAtiva);
        n.put("proveniencia", proveniencia.fonte());
        if (proveniencia.recurso() != null) n.put("recurso", proveniencia.recurso());
        if (proveniencia.publicacao() != null) n.put("publicacao", proveniencia.publicacao().toString());
        if (data != null) n.put("dataAnalise", data.toString());

        ArrayNode criterios = n.putArray("criteriosAvaliados");
        ArrayNode descartadas = n.putArray("alternativasDescartadas");

        if (ofertaEscolhida == null) {
            n.put("coberturaTemporal", false);
            n.put("servicosAtivosNaData", 0);
            n.put("coberturaGeografica", false);
            n.put("integridadeFicheiros", "INDISPONIVEL");
            n.put("compatibilidadeRealtime", "OFERTA_HISTORICA");
            criterios.add("Versão histórica registada na análise, já sem ficheiros locais disponíveis.");
            n.put("resumo", "Análise executada sobre a versão histórica " + versaoEscolhida
                    + " (" + proveniencia.fonte() + "), atualmente fora da retenção local.");
            return n;
        }

        boolean cobreData = data != null && ofertaEscolhida.dados().cobre(data);
        int servicos = cobreData ? ofertaEscolhida.dados().servicosAtivos(data).size() : 0;
        boolean cobreGeo = ofertaEscolhida.catalogo().nomeParagem(origemId) != null
                && ofertaEscolhida.catalogo().nomeParagem(destinoId) != null;
        boolean completa = verificarIntegridadeCompleta(pastaEscolhida);
        String nivelIntegridade = completa ? "COMPLETA_10_FICHEIROS" : "PARCIAL";
        String compatRt = avaliarCompatibilidadeRt(ehAtiva, data, capturaRt);

        n.put("inicioCalendario", ofertaEscolhida.dados().inicio().toString());
        n.put("fimCalendario", ofertaEscolhida.dados().fim().toString());
        n.put("coberturaTemporal", cobreData);
        n.put("servicosAtivosNaData", servicos);
        n.put("coberturaGeografica", cobreGeo);
        n.put("integridadeFicheiros", nivelIntegridade);
        n.put("compatibilidadeRealtime", compatRt);

        preencherCriterios(criterios, ofertaEscolhida, proveniencia, data, cobreData, servicos,
                cobreGeo, nivelIntegridade, compatRt, ehAtiva);

        if (!ehAtiva && ofertaAtiva != null && data != null && !ofertaAtiva.dados().cobre(data)) {
            ObjectNode d = descartadas.addObject();
            d.put("versao", ofertaAtiva.id());
            d.put("proveniencia", provenienciaAtiva.fonte());
            d.put("inicio", ofertaAtiva.dados().inicio().toString());
            d.put("fim", ofertaAtiva.dados().fim().toString());
            d.put("motivo", "A oferta ativa não cobre a data " + data + ".");
        }

        n.put("resumo", construirResumo(ehAtiva, versaoEscolhida, proveniencia.fonte(), data,
                ofertaAtiva, nivelIntegridade, compatRt));
        return n;
    }

    private static ObjectNode construirExplicacao(
            AvaliacaoCandidata escolhida,
            LocalDate data,
            List<ObjectNode> descartadas
    ) {
        CandidataOferta c = escolhida.candidata();
        ObjectNode n = JSON.createObjectNode();
        n.put("versaoEscolhida", c.oferta().id());
        n.put("ativa", c.ativa());
        n.put("ofertaHistorica", !c.ativa());
        n.put("proveniencia", c.proveniencia().fonte());
        if (c.proveniencia().recurso() != null) n.put("recurso", c.proveniencia().recurso());
        if (c.proveniencia().publicacao() != null) n.put("publicacao", c.proveniencia().publicacao().toString());
        n.put("dataAnalise", data.toString());
        n.put("inicioCalendario", c.oferta().dados().inicio().toString());
        n.put("fimCalendario", c.oferta().dados().fim().toString());
        n.put("coberturaTemporal", escolhida.cobreData());
        n.put("servicosAtivosNaData", escolhida.servicosAtivos());
        n.put("coberturaGeografica", escolhida.cobreGeografia());
        n.put("integridadeFicheiros", escolhida.nivelIntegridade());
        n.put("compatibilidadeRealtime", escolhida.compatibilidadeRt());
        n.put("pontuacao", escolhida.pontuacao());

        ArrayNode criterios = n.putArray("criteriosAvaliados");
        preencherCriterios(criterios, c.oferta(), c.proveniencia(), data, escolhida.cobreData(),
                escolhida.servicosAtivos(), escolhida.cobreGeografia(), escolhida.nivelIntegridade(),
                escolhida.compatibilidadeRt(), c.ativa());

        ArrayNode descNode = n.putArray("alternativasDescartadas");
        descartadas.forEach(descNode::add);

        n.put("resumo", construirResumo(c.ativa(), c.oferta().id(), c.proveniencia().fonte(), data,
                null, escolhida.nivelIntegridade(), escolhida.compatibilidadeRt()));
        return n;
    }

    private static void preencherCriterios(
            ArrayNode criterios,
            Oferta oferta,
            MetadadosProvenienca proveniencia,
            LocalDate data,
            boolean cobreData,
            int servicos,
            boolean cobreGeo,
            String nivelIntegridade,
            String compatRt,
            boolean ehAtiva
    ) {
        criterios.add("Proveniência: " + proveniencia.fonte()
                + (ehAtiva ? " (oferta ativa)." : " (oferta anterior / histórica)."));
        if (data != null) {
            criterios.add("Cobertura temporal: calendário de " + oferta.dados().inicio()
                    + " a " + oferta.dados().fim() + (cobreData
                    ? " cobre " + data + " (" + servicos + " serviço(s) ativo(s))."
                    : " não cobre " + data + "."));
        }
        criterios.add(cobreGeo
                ? "Cobertura geográfica: paragens de origem e destino presentes no catálogo."
                : "Cobertura geográfica: pelo menos uma das paragens não consta do catálogo.");
        criterios.add("COMPLETA_10_FICHEIROS".equals(nivelIntegridade)
                ? "Integridade dos ficheiros: perfil completo de 10 ficheiros GTFS TUB validado."
                : "Integridade dos ficheiros: conjunto parcial ou legado em disco.");
        criterios.add(switch (compatRt) {
            case "COMPATIVEL" -> "GTFS Realtime: oferta ativa compatível com a captura operacional recente para esta data.";
            case "DATA_DIFERENTE" -> "GTFS Realtime: captura operacional disponível corresponde a outra data.";
            case "OFERTA_HISTORICA" -> "GTFS Realtime: não aplicável a ofertas históricas (avaliação puramente planeada).";
            default -> "GTFS Realtime: sem captura operacional recente utilizável no momento da avaliação.";
        });
    }

    private static String construirResumo(
            boolean ehAtiva,
            String versao,
            String fonte,
            LocalDate data,
            Oferta ofertaAtiva,
            String nivelIntegridade,
            String compatRt
    ) {
        StringBuilder sb = new StringBuilder();
        if (ehAtiva) {
            sb.append("Selecionada a oferta ativa (").append(fonte).append(" · ")
                    .append(versao.substring(0, Math.min(17, versao.length()))).append(")");
            if (data != null) sb.append(" por cobrir ").append(data).append(" e ambas as paragens");
        } else {
            sb.append("Selecionada a oferta anterior (").append(fonte).append(" · ")
                    .append(versao.substring(0, Math.min(17, versao.length()))).append(")");
            if (data != null) {
                if (ofertaAtiva != null && !ofertaAtiva.dados().cobre(data)) {
                    sb.append(" porque a oferta ativa não cobre ").append(data);
                } else {
                    sb.append(" por ser a versão elegível para ").append(data);
                }
            }
        }
        if ("COMPLETA_10_FICHEIROS".equals(nivelIntegridade)) {
            sb.append(", com integridade dos 10 ficheiros GTFS confirmada");
        }
        if ("COMPATIVEL".equals(compatRt)) {
            sb.append(" e compatibilidade com GTFS Realtime");
        }
        sb.append(".");
        return sb.toString();
    }

    private static ObjectNode descreverDescartada(
            CandidataOferta c,
            LocalDate data,
            boolean cobreData,
            boolean cobreOrigem,
            boolean cobreDestino
    ) {
        ObjectNode d = JSON.createObjectNode();
        d.put("versao", c.oferta().id());
        d.put("proveniencia", c.proveniencia().fonte());
        d.put("inicio", c.oferta().dados().inicio().toString());
        d.put("fim", c.oferta().dados().fim().toString());
        List<String> motivos = new ArrayList<>();
        if (!cobreData) {
            motivos.add("calendário (" + c.oferta().dados().inicio() + " a " + c.oferta().dados().fim()
                    + ") não cobre " + data);
        }
        if (!cobreOrigem) motivos.add("paragem de origem ausente no catálogo");
        if (!cobreDestino) motivos.add("paragem de destino ausente no catálogo");
        d.put("motivo", "Descartada: " + String.join("; ", motivos) + ".");
        return d;
    }

    static boolean verificarIntegridadeCompleta(Path pasta) {
        if (pasta == null || !Files.isDirectory(pasta)) return false;
        for (String nome : FonteGtfs.FICHEIROS) {
            if (!Files.isRegularFile(pasta.resolve(nome))) return false;
        }
        return true;
    }

    private static String avaliarCompatibilidadeRt(boolean ehAtiva, LocalDate data, CapturaRealtime capturaRt) {
        if (!ehAtiva) return "OFERTA_HISTORICA";
        if (capturaRt == null) return "SEM_CAPTURA_VALIDA";
        if (data != null && data.equals(capturaRt.instanteCapturaLocal().toLocalDate())) return "COMPATIVEL";
        return "DATA_DIFERENTE";
    }

    private static int pesoProvenienca(String fonte) {
        if (fonte == null) return 0;
        if (fonte.startsWith("TUB")) return 5;
        if (fonte.startsWith("MAP")) return 3;
        if (fonte.contains("direta")) return 2;
        return 1;
    }
}
