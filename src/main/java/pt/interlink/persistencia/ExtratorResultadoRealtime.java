package pt.interlink.persistencia;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Utilitário partilhado para extrair e validar os campos estruturados da saída JSON
 * produzida por {@code ClassificadorRealtimeB4} (Incremento 2 — RF14 e RF15) antes da
 * sua persistência em COMP06.
 */
final class ExtratorResultadoRealtime {

    static final Duration RETENCAO_30_DIAS = Duration.ofDays(30);

    private ExtratorResultadoRealtime() {
    }

    static ResultadoRealtimePersistido construir(
            String reavaliacaoId,
            String analysisId,
            JsonNode no,
            Instant persistidoEm
    ) {
        if (reavaliacaoId == null || reavaliacaoId.isBlank()) {
            throw new IllegalArgumentException("reavaliacaoId é obrigatório.");
        }
        Objects.requireNonNull(no, "O documento JSON de reavaliação Realtime é obrigatório.");
        Objects.requireNonNull(persistidoEm, "persistidoEm é obrigatório.");

        String tripChegadaId = textoObrigatorio(no, "tripChegadaId");
        String tripPartidaId = textoObrigatorio(no, "tripPartidaId");
        String paragemChegadaId = textoObrigatorio(no, "paragemChegadaId");
        String paragemPartidaId = textoObrigatorio(no, "paragemPartidaId");
        String dataServico = textoObrigatorio(no, "dataServico");
        String ofertaVersion = textoObrigatorio(no, "ofertaVersion");
        String criteriosVersion = textoObrigatorio(no, "criteriosVersion");
        Instant instanteCaptura = Instant.parse(textoObrigatorio(no, "instanteCaptura"));
        String origemCaptura = textoObrigatorio(no, "origemCaptura");

        String horaChegadaPlaneada = textoObrigatorio(no, "horaChegadaPlaneada");
        String horaPartidaPlaneada = textoObrigatorio(no, "horaPartidaPlaneada");
        String horaChegadaPrevista = textoOpcional(no, "horaChegadaPrevista");
        String horaPartidaPrevista = textoOpcional(no, "horaPartidaPrevista");

        int tempoPlaneadoSeg = inteiroObrigatorio(no, "tempoPlaneadoSeg");
        Integer tempoPrevistoSeg = inteiroOpcional(no, "tempoPrevistoSeg");

        boolean dadosOperacionaisSuficientes = booleanoObrigatorio(no, "dadosOperacionaisSuficientes");
        List<String> motivosIndisponibilidade = listaTextos(no.path("motivosIndisponibilidadeOperacional"));

        Integer tempoMinimoSeg = inteiroOpcional(no, "tempoMinimoSeg");
        Integer tempoPedonalSeg = inteiroOpcional(no, "tempoPedonalSeg");
        boolean percursoVerificavel = no.path("percursoVerificavel").asBoolean(false);
        List<String> lacunasDados = listaTextos(no.path("lacunasDados"));
        List<String> fontes = listaTextos(no.path("fontes"));

        String classificacaoPlaneada = textoObrigatorio(no, "classificacaoPlaneada");
        Boolean esperaProlongadaPlaneada = booleanoOpcional(no, "esperaProlongadaPlaneada");
        String classificacaoPrevista = textoOpcional(no, "classificacaoPrevista");
        Boolean esperaProlongadaPrevista = booleanoOpcional(no, "esperaProlongadaPrevista");
        String justificacaoComparativa = textoObrigatorio(no, "justificacaoComparativa");

        return new ResultadoRealtimePersistido(
                reavaliacaoId,
                analysisId,
                tripChegadaId,
                tripPartidaId,
                paragemChegadaId,
                paragemPartidaId,
                dataServico,
                ofertaVersion,
                criteriosVersion,
                instanteCaptura,
                origemCaptura,
                horaChegadaPlaneada,
                horaPartidaPlaneada,
                horaChegadaPrevista,
                horaPartidaPrevista,
                tempoPlaneadoSeg,
                tempoPrevistoSeg,
                dadosOperacionaisSuficientes,
                motivosIndisponibilidade,
                tempoMinimoSeg,
                tempoPedonalSeg,
                percursoVerificavel,
                lacunasDados,
                fontes,
                classificacaoPlaneada,
                esperaProlongadaPlaneada,
                classificacaoPrevista,
                esperaProlongadaPrevista,
                justificacaoComparativa,
                no.deepCopy(),
                persistidoEm,
                persistidoEm.plus(RETENCAO_30_DIAS)
        );
    }

    private static String textoObrigatorio(JsonNode no, String campo) {
        JsonNode valor = no.get(campo);
        if (valor == null || !valor.isTextual() || valor.asText().isBlank()) {
            throw new IllegalArgumentException("Campo textual obrigatório em falta na reavaliação Realtime: " + campo);
        }
        return valor.asText();
    }

    private static String textoOpcional(JsonNode no, String campo) {
        JsonNode valor = no.get(campo);
        if (valor == null || valor.isNull() || valor.isMissingNode()) {
            return null;
        }
        return valor.asText();
    }

    private static int inteiroObrigatorio(JsonNode no, String campo) {
        JsonNode valor = no.get(campo);
        if (valor == null || !valor.isIntegralNumber()) {
            throw new IllegalArgumentException("Campo inteiro obrigatório em falta na reavaliação Realtime: " + campo);
        }
        return valor.asInt();
    }

    private static Integer inteiroOpcional(JsonNode no, String campo) {
        JsonNode valor = no.get(campo);
        if (valor == null || valor.isNull() || valor.isMissingNode()) {
            return null;
        }
        return valor.asInt();
    }

    private static boolean booleanoObrigatorio(JsonNode no, String campo) {
        JsonNode valor = no.get(campo);
        if (valor == null || !valor.isBoolean()) {
            throw new IllegalArgumentException("Campo booleano obrigatório em falta na reavaliação Realtime: " + campo);
        }
        return valor.asBoolean();
    }

    private static Boolean booleanoOpcional(JsonNode no, String campo) {
        JsonNode valor = no.get(campo);
        if (valor == null || valor.isNull() || valor.isMissingNode()) {
            return null;
        }
        return valor.asBoolean();
    }

    static List<String> listaTextos(JsonNode arrayNode) {
        List<String> lista = new ArrayList<>();
        if (arrayNode != null && arrayNode.isArray()) {
            for (JsonNode item : arrayNode) {
                lista.add(item.asText());
            }
        }
        return lista;
    }
}
