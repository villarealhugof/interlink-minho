package pt.interlink.rejeitados;

import com.fasterxml.jackson.core.JsonProcessingException;
import pt.interlink.persistencia.ContratoEstadoPipeline;

import java.time.Clock;
import java.util.Objects;

/**
 * Consumidor de diagnóstico técnico do tópico {@code analise.rejeitados}, idempotente
 * por {@code errorId} (secções 5.1, 5.2 e 5.4 do documento M3).
 */
public class ConsumidorDiagnosticoRejeitados {

    private final ContratoEstadoPipeline repositorio;
    private final Clock clock;

    public ConsumidorDiagnosticoRejeitados(ContratoEstadoPipeline repositorio) {
        this(repositorio, Clock.systemUTC());
    }

    public ConsumidorDiagnosticoRejeitados(ContratoEstadoPipeline repositorio, Clock clock) {
        this.repositorio = Objects.requireNonNull(repositorio, "repositorio é obrigatório");
        this.clock = Objects.requireNonNull(clock, "clock é obrigatório");
    }

    /**
     * Desserializa a ocorrência recebida de {@code analise.rejeitados} e grava-a no registo
     * técnico de diagnóstico de forma idempotente por {@code errorId}.
     *
     * @return {@code true} se criou um novo registo; {@code false} se a ocorrência já existia.
     */
    public boolean registarJson(String ocorrenciaJson) throws JsonProcessingException {
        OcorrenciaRejeicao ocorrencia = OcorrenciaJson.ler(ocorrenciaJson);
        return repositorio.registarDiagnosticoRejeicao(ocorrencia, clock.instant());
    }

    /** Regista diretamente um objeto {@link OcorrenciaRejeicao} no diagnóstico técnico. */
    public boolean registar(OcorrenciaRejeicao ocorrencia) {
        return repositorio.registarDiagnosticoRejeicao(ocorrencia, clock.instant());
    }
}
