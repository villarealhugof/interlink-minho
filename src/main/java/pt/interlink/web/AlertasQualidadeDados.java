package pt.interlink.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pt.interlink.persistencia.EstadoAnalise;
import pt.interlink.persistencia.RegistoAnalise;
import pt.interlink.web.AtualizadorOferta.Oferta;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Avaliador de alertas de qualidade e atualidade dos dados (GTFS Schedule e Realtime),
 * classificando ocorrências em gravidade Crítica, Aviso ou Informativa.
 */
final class AlertasQualidadeDados {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId LISBOA = ZoneId.of("Europe/Lisbon");
    static final double LIMIAR_VARIACAO_VIAGENS_PCT = 10.0;

    enum Gravidade {
        CRITICA(0), AVISO(1), INFORMATIVA(2);
        final int ordem;
        Gravidade(int ordem) { this.ordem = ordem; }
    }

    private record Alerta(
            String codigo,
            String titulo,
            Gravidade gravidade,
            String descricao,
            String detalhe,
            Instant instante
    ) {}

    static ObjectNode avaliar(
            Oferta ativa,
            Oferta anterior,
            JsonNode gtfsNode,
            JsonNode realtimeNode,
            List<RegistoAnalise> analises,
            JsonNode historicoNode,
            Clock clock
    ) {
        Instant agora = clock.instant();
        LocalDate hoje = LocalDate.now(clock.withZone(LISBOA));
        List<Alerta> lista = new ArrayList<>();

        // 1. Calendário expirado (Crítica)
        LocalDate inicio = ativa.dados().inicio();
        LocalDate fim = ativa.dados().fim();
        boolean expirado = hoje.isAfter(fim);
        if (expirado) {
            lista.add(new Alerta(
                    "CALENDARIO_EXPIRADO",
                    "Calendário expirado",
                    Gravidade.CRITICA,
                    "A oferta ativa (" + abreviar(ativa.id()) + ") terminou a validade em " + fim + ".",
                    "Intervalo da oferta: " + inicio + " a " + fim + " (data atual: " + hoje + ").",
                    agora
            ));
        }

        // 2. Ausência de cobertura temporal (Crítica)
        boolean cobreHoje = ativa.dados().cobre(hoje);
        int servicosHoje = cobreHoje ? ativa.dados().servicosAtivos(hoje).size() : 0;
        if (!cobreHoje || servicosHoje == 0) {
            String desc = expirado
                    ? "Não existe cobertura temporal ativa para hoje (" + hoje + ") porque a oferta expirou."
                    : !cobreHoje
                    ? "A data atual (" + hoje + ") está fora do intervalo de validade (" + inicio + " a " + fim + ")."
                    : "A data atual (" + hoje + ") está dentro do calendário, mas não tem serviços ativos.";
            lista.add(new Alerta(
                    "AUSENCIA_COBERTURA_TEMPORAL",
                    "Ausência de cobertura temporal",
                    Gravidade.CRITICA,
                    desc,
                    "Serviços ativos hoje: " + servicosHoje + ".",
                    agora
            ));
        }

        // 3. Previsões desatualizadas (Aviso)
        if (realtimeNode != null && !realtimeNode.isMissingNode()) {
            String estadoRt = realtimeNode.path("estado").asText("");
            boolean utilizavel = realtimeNode.path("utilizavel").asBoolean(false);
            if ("Captura desatualizada".equals(estadoRt)
                    || (!utilizavel && realtimeNode.hasNonNull("captura"))) {
                long idade = realtimeNode.path("idadeSeg").asLong(-1);
                long limite = realtimeNode.path("limiteSeg").asLong(90);
                lista.add(new Alerta(
                        "PREVISOES_DESATUALIZADAS",
                        "Previsões desatualizadas",
                        Gravidade.AVISO,
                        "A captura GTFS Realtime (Trip Updates) excede a idade máxima admitida (" + limite + " s); mantém-se a avaliação planeada.",
                        idade >= 0 ? "Idade da captura: " + idade + " s (limite: " + limite + " s)." : "Estado: " + estadoRt + ".",
                        agora
                ));
            }
        }

        // 4. Fonte indisponível (Aviso)
        boolean configurada = gtfsNode != null && gtfsNode.path("configurada").asBoolean(false);
        String avisoGtfs = gtfsNode != null && gtfsNode.hasNonNull("aviso") ? gtfsNode.path("aviso").asText() : null;
        String erroRt = realtimeNode != null && realtimeNode.hasNonNull("erro") ? realtimeNode.path("erro").asText() : null;
        if (!configurada) {
            lista.add(new Alerta(
                    "FONTE_INDISPONIVEL",
                    "Fonte indisponível",
                    Gravidade.AVISO,
                    "Nenhuma fonte remota GTFS Schedule está configurada; o sistema opera apenas com a oferta local.",
                    "Defina GTFS_TUB_URL ou GTFS_URL para ativar a atualização automática.",
                    agora
            ));
        } else if ((avisoGtfs != null && !avisoGtfs.isBlank() && !"Atualidade por confirmar".equals(avisoGtfs))
                || (erroRt != null && !erroRt.isBlank())) {
            List<String> partes = new ArrayList<>();
            if (avisoGtfs != null && !avisoGtfs.isBlank() && !"Atualidade por confirmar".equals(avisoGtfs)) {
                partes.add("Horários: " + avisoGtfs);
            }
            if (erroRt != null && !erroRt.isBlank()) {
                partes.add("Trip Updates: " + erroRt);
            }
            lista.add(new Alerta(
                    "FONTE_INDISPONIVEL",
                    "Fonte indisponível",
                    Gravidade.AVISO,
                    "Ocorreu uma falha total ou parcial ao consultar as fontes externas de dados.",
                    String.join(" · ", partes),
                    agora
            ));
        }

        // 5. Alteração significativa do número de viagens (Aviso)
        if (anterior != null) {
            int viagensAntes = anterior.dados().viagens().size();
            int viagensAgora = ativa.dados().viagens().size();
            if (viagensAntes > 0) {
                int delta = viagensAgora - viagensAntes;
                double pct = Math.abs(delta) * 100.0 / viagensAntes;
                if (pct >= LIMIAR_VARIACAO_VIAGENS_PCT) {
                    String sinal = delta > 0 ? "+" : "";
                    lista.add(new Alerta(
                            "ALTERACAO_SIGNIFICATIVA_VIAGENS",
                            "Alteração significativa do número de viagens",
                            Gravidade.AVISO,
                            String.format(Locale.ROOT,
                                    "Variação de %s%d viagens (%s%.1f%%) entre %s e a oferta ativa %s.",
                                    sinal, delta, sinal, (delta * 100.0 / viagensAntes),
                                    abreviar(anterior.id()), abreviar(ativa.id())),
                            "Referência: " + viagensAntes + " viagens → Ativa: " + viagensAgora + " viagens (limiar: "
                                    + (int) LIMIAR_VARIACAO_VIAGENS_PCT + "%).",
                            agora
                    ));
                }
            }
        }

        // 6. Nova oferta disponível (Informativa)
        boolean ultimaFoiAtualizada = historicoNode != null && historicoNode.isArray() && !historicoNode.isEmpty()
                && "ATUALIZADA".equals(historicoNode.get(0).path("resultado").asText());
        long analisesDesatualizadas = analises == null ? 0 : analises.stream()
                .filter(a -> a.estado() == EstadoAnalise.CONCLUIDA && !ativa.id().equals(a.ofertaVersion()))
                .count();
        if (ultimaFoiAtualizada || analisesDesatualizadas > 0) {
            String desc = analisesDesatualizadas > 0
                    ? "A oferta ativa (" + abreviar(ativa.id()) + ") é mais recente do que "
                    + analisesDesatualizadas + " análise(s) concluída(s) anteriormente."
                    : "Foi publicada uma nova versão da oferta GTFS (" + abreviar(ativa.id()) + ").";
            lista.add(new Alerta(
                    "NOVA_OFERTA_DISPONIVEL",
                    "Nova oferta disponível",
                    Gravidade.INFORMATIVA,
                    desc,
                    "Pode reavaliar análises anteriores em Resultados ou comparar versões em Gestão de dados.",
                    agora
            ));
        }

        lista.sort(Comparator.comparingInt(a -> a.gravidade().ordem));

        ObjectNode saida = JSON.createObjectNode();
        ArrayNode arr = saida.putArray("alertas");
        int criticas = 0, avisos = 0, informativas = 0;
        for (Alerta a : lista) {
            ObjectNode n = arr.addObject();
            n.put("codigo", a.codigo());
            n.put("titulo", a.titulo());
            n.put("gravidade", a.gravidade().name());
            n.put("descricao", a.descricao());
            n.put("detalhe", a.detalhe());
            n.put("instante", a.instante().toString());
            switch (a.gravidade()) {
                case CRITICA -> criticas++;
                case AVISO -> avisos++;
                case INFORMATIVA -> informativas++;
            }
        }
        ObjectNode resumo = saida.putObject("resumo");
        resumo.put("criticas", criticas);
        resumo.put("avisos", avisos);
        resumo.put("informativas", informativas);
        resumo.put("total", lista.size());
        return saida;
    }

    private static String abreviar(String id) {
        return id == null ? "—" : id.substring(0, Math.min(17, id.length()));
    }
}
