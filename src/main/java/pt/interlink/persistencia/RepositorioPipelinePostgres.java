package pt.interlink.persistencia;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import pt.interlink.mensagens.EnvelopeMensagem;
import pt.interlink.persistencia.ResultadoPersistenciaComp06.DecisaoPersistencia;
import pt.interlink.persistencia.ResultadoValidacaoEtapa.DecisaoConsumoEtapa;
import pt.interlink.rejeitados.OcorrenciaJson;
import pt.interlink.rejeitados.OcorrenciaPendente;
import pt.interlink.rejeitados.OcorrenciaPendente.EstadoPublicacao;
import pt.interlink.rejeitados.OcorrenciaRejeicao;
import pt.interlink.rejeitados.OrigemMensagem;
import pt.interlink.rejeitados.RegistoDiagnostico;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Implementação JDBC transacional em PostgreSQL de {@link ContratoEstadoPipeline}.
 *
 * <p>Garante atomicidade em transação única nas operações críticas de COMP06 (gravação de
 * resultado + consumo + estado {@code Concluída}, ou transição para {@code Expirada} +
 * ocorrência {@code PRAZO_EXPIRADO} em {@code ocorrencias_pendentes}), bem como bloqueio
 * pessimista ({@code SELECT ... FOR UPDATE}) por {@code analysis_id} para isolamento sob
 * concorrência (cenário T07).</p>
 */
public class RepositorioPipelinePostgres implements ContratoEstadoPipeline {

    private static final String CAMINHO_SCHEMA = "/db/schema.sql";
    private static final Duration RETENCAO_30_DIAS = Duration.ofDays(30);

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final ConfiguracaoPostgres configuracao;
    private final Supplier<String> geradorErrorId;

    public RepositorioPipelinePostgres(ConfiguracaoPostgres configuracao) {
        this(configuracao, () -> "ERR-" + UUID.randomUUID());
    }

    public RepositorioPipelinePostgres(ConfiguracaoPostgres configuracao, Supplier<String> geradorErrorId) {
        this.configuracao = Objects.requireNonNull(configuracao, "configuracao é obrigatória");
        this.geradorErrorId = Objects.requireNonNull(geradorErrorId, "geradorErrorId é obrigatório");
    }

    /**
     * Executa de forma idempotente o ficheiro {@code /db/schema.sql} para criar todas as
     * tabelas e índices exigidos em PostgreSQL caso ainda não existam.
     */
    public void inicializarEsquema() {
        String sql = carregarSchemaSql();
        try (Connection conn = configuracao.abrirLigacao();
             Statement stmt = conn.createStatement()) {
            stmt.execute(sql);
        } catch (SQLException e) {
            throw new PersistenciaException("Erro ao inicializar o esquema PostgreSQL.", e);
        }
    }

    /**
     * Remove todos os registos das tabelas da Pipeline B (uso exclusivo em testes de integração).
     * Protegido por {@link ProtecaoBaseDados#exigirBaseDeTestes(String)} contra execução na base principal.
     */
    public void limparTabelas() {
        ProtecaoBaseDados.exigirBaseDeTestes(configuracao.jdbcUrl());
        String sql = """
                TRUNCATE TABLE
                    resultados_realtime,
                    diagnostico_rejeitados,
                    ocorrencias_pendentes,
                    resultados_analise,
                    consumos_b1, consumos_b2, consumos_b3, consumos_b4,
                    consumos_mensagens,
                    analises
                RESTART IDENTITY CASCADE
                """;
        try (Connection conn = configuracao.abrirLigacao();
             Statement stmt = conn.createStatement()) {
            stmt.execute(sql);
        } catch (SQLException e) {
            throw new PersistenciaException("Erro ao limpar tabelas PostgreSQL.", e);
        }
    }

    @Override
    public RegistoAnalise registarAnalisePendente(EnvelopeMensagem msg01, Instant agora) {
        Objects.requireNonNull(msg01, "msg01 é obrigatória");
        Objects.requireNonNull(agora, "agora é obrigatório");

        String sqlInsert = """
                INSERT INTO analises (
                    analysis_id, estado, ultima_etapa_concluida, ultima_sequencia,
                    schema_version, oferta_version, criterios_version,
                    pedido_json, criado_em, deadline_at, atualizado_em, concluido_em, retencao_ate
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, NULL, NULL)
                ON CONFLICT (analysis_id) DO NOTHING
                """;

        return executarEmTransacao(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sqlInsert)) {
                ps.setString(1, msg01.analysisId());
                ps.setString(2, EstadoAnalise.PENDENTE.valor());
                ps.setString(3, EtapaPipeline.COMP01.componentId());
                ps.setInt(4, 1);
                ps.setString(5, msg01.schemaVersion());
                ps.setString(6, msg01.ofertaVersion());
                ps.setString(7, msg01.criteriosVersion());
                ps.setString(8, paraJson(msg01.payload()));
                setInstant(ps, 9, agora);
                setInstant(ps, 10, msg01.deadlineAt());
                setInstant(ps, 11, agora);
                ps.executeUpdate();
            }
            return obterAnaliseInterno(conn, msg01.analysisId(), false)
                    .orElseThrow(() -> new PersistenciaException(
                            "Falha ao ler análise recém-registada: " + msg01.analysisId()));
        });
    }

    @Override
    public ResultadoValidacaoEtapa verificarEntradaEtapa(
            EtapaPipeline etapa,
            EnvelopeMensagem mensagem,
            OrigemMensagem origem,
            Instant agora
    ) {
        Objects.requireNonNull(etapa, "etapa é obrigatória");
        Objects.requireNonNull(mensagem, "mensagem é obrigatória");
        Objects.requireNonNull(origem, "origem é obrigatória");
        Objects.requireNonNull(agora, "agora é obrigatório");

        String componentId = etapa.componentId();
        String analysisId = mensagem.analysisId();
        String messageId = mensagem.messageId();

        return executarEmTransacao(conn -> {
            // 1. Idempotência por (component_id, message_id)
            if (jaConsumiuInterno(conn, componentId, messageId)) {
                EstadoAnalise estado = obterAnaliseInterno(conn, analysisId, false)
                        .map(RegistoAnalise::estado)
                        .orElse(null);
                return new ResultadoValidacaoEtapa(
                        DecisaoConsumoEtapa.DUPLICADA_IGNORAR,
                        estado,
                        null,
                        "Mensagem já consumida por " + componentId + " (idempotência)."
                );
            }

            // 2. Validação da sequência esperada
            if (mensagem.sequenceNumber() != etapa.sequenceEntrada()) {
                OcorrenciaRejeicao ocorrencia = criarOcorrencia(
                        componentId,
                        analysisId,
                        messageId,
                        OcorrenciaRejeicao.CODIGO_SEQUENCIA_INVALIDA,
                        "Sequência inválida para " + componentId + ": esperado "
                                + etapa.sequenceEntrada() + ", recebido " + mensagem.sequenceNumber() + ".",
                        mensagem.deadlineAt(),
                        origem,
                        agora
                ).comMensagemOriginal(paraJsonSeguro(mensagem));
                inserirOcorrenciaPendenteInterno(conn, ocorrencia, agora);
                EstadoAnalise estado = obterAnaliseInterno(conn, analysisId, false)
                        .map(RegistoAnalise::estado)
                        .orElse(null);
                return new ResultadoValidacaoEtapa(
                        DecisaoConsumoEtapa.SEQUENCIA_INVALIDA_REJEITAR,
                        estado,
                        ocorrencia,
                        ocorrencia.reason()
                );
            }

            Optional<RegistoAnalise> analiseOpt = obterAnaliseInterno(conn, analysisId, true);

            // 3. Estado terminal
            if (analiseOpt.isPresent() && analiseOpt.get().estado().isTerminal()) {
                EstadoAnalise estado = analiseOpt.get().estado();
                return new ResultadoValidacaoEtapa(
                        DecisaoConsumoEtapa.TERMINAL_IGNORAR,
                        estado,
                        null,
                        "Análise já se encontra no estado terminal " + estado.valor() + "."
                );
            }

            // 4. Verificação do prazo global (deadlineAt)
            Instant deadline = analiseOpt.map(RegistoAnalise::deadlineAt).orElse(mensagem.deadlineAt());
            if (deadline != null && agora.isAfter(deadline)) {
                OcorrenciaRejeicao ocorrencia = criarOcorrencia(
                        componentId,
                        analysisId,
                        messageId,
                        OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO,
                        "Prazo global ultrapassado antes do processamento em " + componentId + ".",
                        deadline,
                        origem,
                        agora
                ).comMensagemOriginal(paraJsonSeguro(mensagem));
                if (analiseOpt.isPresent()) {
                    atualizarEstadoTerminalInterno(conn, analysisId, EstadoAnalise.EXPIRADA, agora);
                }
                inserirOcorrenciaPendenteInterno(conn, ocorrencia, agora);
                return new ResultadoValidacaoEtapa(
                        DecisaoConsumoEtapa.EXPIRADA_REJEITAR,
                        EstadoAnalise.EXPIRADA,
                        ocorrencia,
                        ocorrencia.reason()
                );
            }

            // 5. Verificação de ordem / etapa já concluída
            if (analiseOpt.isPresent()) {
                RegistoAnalise analise = analiseOpt.get();
                if (jaConsumiuAnaliseEtapaInterno(conn, analysisId, componentId)
                        || analise.ultimaSequencia() >= etapa.sequenceSaida()) {
                    return new ResultadoValidacaoEtapa(
                            DecisaoConsumoEtapa.DUPLICADA_IGNORAR,
                            analise.estado(),
                            null,
                            "Etapa " + componentId + " já concluída para a análise " + analysisId + "."
                    );
                }
                if (etapa.sequenceEntrada() > analise.ultimaSequencia()) {
                    return new ResultadoValidacaoEtapa(
                            DecisaoConsumoEtapa.FORA_DE_ORDEM_AGUARDAR,
                            analise.estado(),
                            null,
                            "Dependência anterior ainda não concluída (última sequência="
                                    + analise.ultimaSequencia() + ", esperada=" + etapa.sequenceEntrada() + ")."
                    );
                }
            }

            return new ResultadoValidacaoEtapa(
                    DecisaoConsumoEtapa.PROCESSAR,
                    analiseOpt.map(RegistoAnalise::estado).orElse(EstadoAnalise.PENDENTE),
                    null,
                    "Mensagem validada para processamento em " + componentId + "."
            );
        });
    }

    @Override
    public boolean registarConclusaoEtapa(
            EtapaPipeline etapa,
            String analysisId,
            String messageId,
            Instant agora
    ) {
        Objects.requireNonNull(etapa, "etapa é obrigatória");
        Objects.requireNonNull(analysisId, "analysisId é obrigatório");
        Objects.requireNonNull(messageId, "messageId é obrigatório");
        Objects.requireNonNull(agora, "agora é obrigatório");

        return executarEmTransacao(conn -> {
            Optional<RegistoAnalise> analiseOpt = obterAnaliseInterno(conn, analysisId, true);
            if (analiseOpt.isEmpty()) {
                return false;
            }
            RegistoAnalise analise = analiseOpt.get();
            if (analise.estado().isTerminal() || analise.ultimaSequencia() != etapa.sequenceEntrada()) {
                return false;
            }
            if (jaConsumiuInterno(conn, etapa.componentId(), messageId)
                    || jaConsumiuAnaliseEtapaInterno(conn, analysisId, etapa.componentId())) {
                return false;
            }

            inserirConsumoInterno(conn, etapa.componentId(), messageId, analysisId, etapa.name(),
                    etapa.sequenceEntrada(), agora, null);

            String sqlUpdate = """
                    UPDATE analises
                       SET estado = ?,
                           ultima_etapa_concluida = ?,
                           ultima_sequencia = ?,
                           atualizado_em = ?
                     WHERE analysis_id = ?
                       AND ultima_sequencia = ?
                       AND estado NOT IN ('Concluída', 'Falhada', 'Expirada')
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sqlUpdate)) {
                ps.setString(1, etapa.estadoAposConclusao().valor());
                ps.setString(2, etapa.componentId());
                ps.setInt(3, etapa.sequenceSaida());
                setInstant(ps, 4, agora);
                ps.setString(5, analysisId);
                ps.setInt(6, etapa.sequenceEntrada());
                return ps.executeUpdate() == 1;
            }
        });
    }

    @Override
    public OcorrenciaRejeicao registarFalhaDefinitiva(
            String componentId,
            String analysisId,
            String messageId,
            String code,
            String reason,
            Instant deadlineAt,
            OrigemMensagem origem,
            boolean marcarAnaliseFalhada,
            Instant agora
    ) {
        return registarFalhaDefinitiva(componentId, analysisId, messageId, code, reason,
                deadlineAt, origem, marcarAnaliseFalhada, agora, null);
    }

    @Override
    public OcorrenciaRejeicao registarFalhaDefinitiva(
            String componentId,
            String analysisId,
            String messageId,
            String code,
            String reason,
            Instant deadlineAt,
            OrigemMensagem origem,
            boolean marcarAnaliseFalhada,
            Instant agora,
            String originalPayload
    ) {
        Objects.requireNonNull(agora, "agora é obrigatório");
        return executarEmTransacao(conn -> {
            OcorrenciaRejeicao ocorrencia = criarOcorrencia(
                    componentId, analysisId, messageId, code, reason, deadlineAt, origem, agora
            ).comMensagemOriginal(originalPayload);
            if (marcarAnaliseFalhada && analysisId != null && !analysisId.isBlank()) {
                Optional<RegistoAnalise> analiseOpt = obterAnaliseInterno(conn, analysisId, true);
                if (analiseOpt.isPresent() && !analiseOpt.get().estado().isTerminal()) {
                    atualizarEstadoTerminalInterno(conn, analysisId, EstadoAnalise.FALHADA, agora);
                }
            }
            inserirOcorrenciaPendenteInterno(conn, ocorrencia, agora);
            return ocorrencia;
        });
    }

    @Override
    public OcorrenciaRejeicao registarEnvelopeDanificado(
            String componentId,
            String reason,
            OrigemMensagem origem,
            Instant agora
    ) {
        return registarEnvelopeDanificado(componentId, reason, origem, agora, null);
    }

    @Override
    public OcorrenciaRejeicao registarEnvelopeDanificado(
            String componentId,
            String reason,
            OrigemMensagem origem,
            Instant agora,
            String originalPayload
    ) {
        Objects.requireNonNull(agora, "agora é obrigatório");
        return executarEmTransacao(conn -> {
            OcorrenciaRejeicao ocorrencia = criarOcorrencia(
                    componentId,
                    null,
                    null,
                    OcorrenciaRejeicao.CODIGO_CONTRATO_INVALIDO,
                    reason,
                    null,
                    origem,
                    agora
            ).comMensagemOriginal(originalPayload);
            inserirOcorrenciaPendenteInterno(conn, ocorrencia, agora);
            return ocorrencia;
        });
    }

    @Override
    public ResultadoPersistenciaComp06 processarMsg05Transacional(
            EnvelopeMensagem msg05,
            OrigemMensagem origem,
            Instant agora
    ) {
        return processarMsg05Transacional(msg05, origem, agora, paraJsonSeguro(msg05));
    }

    @Override
    public ResultadoPersistenciaComp06 processarMsg05Transacional(
            EnvelopeMensagem msg05, OrigemMensagem origem, Instant agora, String original) {
        Objects.requireNonNull(msg05, "msg05 é obrigatória");
        Objects.requireNonNull(origem, "origem é obrigatória");
        Objects.requireNonNull(agora, "agora é obrigatório");

        String analysisId = msg05.analysisId();
        String messageId = msg05.messageId();
        String comp06 = EtapaPipeline.COMP06.componentId();

        return executarEmTransacao(conn -> {
            // 1. Verificar duplicação por (COMP06, messageId) -> preserva resultado mesmo após prazo (T03)
            if (jaConsumiuInterno(conn, comp06, messageId)) {
                EstadoAnalise estado = obterAnaliseInterno(conn, analysisId, false)
                        .map(RegistoAnalise::estado)
                        .orElse(EstadoAnalise.CONCLUIDA);
                return new ResultadoPersistenciaComp06(
                        DecisaoPersistencia.DUPLICADA_PRESERVADA,
                        analysisId,
                        estado,
                        null,
                        "MSG05 repetida reconhecida por messageId; resultado anterior preservado."
                );
            }

            // 2. Bloquear linha da análise ou inicializar em 'A persistir' em execução autónoma de COMP06
            Optional<RegistoAnalise> analiseOpt = obterAnaliseInterno(conn, analysisId, true);
            RegistoAnalise analise;
            if (analiseOpt.isEmpty()) {
                JsonNode pedidoNode = msg05.payload().path("pedido");
                String pedidoJson = paraJson(pedidoNode.isMissingNode() ? MAPPER.createObjectNode() : pedidoNode);
                Instant criadoEm = msg05.timestamp() != null ? msg05.timestamp() : agora;
                String sqlSeed = """
                        INSERT INTO analises (
                            analysis_id, estado, ultima_etapa_concluida, ultima_sequencia,
                            schema_version, oferta_version, criterios_version,
                            pedido_json, criado_em, deadline_at, atualizado_em, concluido_em, retencao_ate
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, NULL, NULL)
                        ON CONFLICT (analysis_id) DO NOTHING
                        """;
                try (PreparedStatement ps = conn.prepareStatement(sqlSeed)) {
                    ps.setString(1, analysisId);
                    ps.setString(2, EstadoAnalise.A_PERSISTIR.valor());
                    ps.setString(3, EtapaPipeline.COMP05_B4.componentId());
                    ps.setInt(4, 5);
                    ps.setString(5, msg05.schemaVersion());
                    ps.setString(6, msg05.ofertaVersion());
                    ps.setString(7, msg05.criteriosVersion());
                    ps.setString(8, pedidoJson);
                    setInstant(ps, 9, criadoEm);
                    setInstant(ps, 10, msg05.deadlineAt());
                    setInstant(ps, 11, agora);
                    ps.executeUpdate();
                }
                analise = obterAnaliseInterno(conn, analysisId, true)
                        .orElseThrow(() -> new PersistenciaException("Análise não encontrada após criação: " + analysisId));
            } else {
                analise = analiseOpt.get();
            }

            // 3. Já concluída -> preservar resultado mesmo após deadlineAt (secção 5.1 / T03)
            if (analise.estado() == EstadoAnalise.CONCLUIDA) {
                return new ResultadoPersistenciaComp06(
                        DecisaoPersistencia.DUPLICADA_PRESERVADA,
                        analysisId,
                        EstadoAnalise.CONCLUIDA,
                        null,
                        "Análise já Concluída; resultado preservado sem duplicação."
                );
            }

            // 4. Já num estado terminal (Expirada ou Falhada)
            if (analise.estado() == EstadoAnalise.EXPIRADA || analise.estado() == EstadoAnalise.FALHADA) {
                return new ResultadoPersistenciaComp06(
                        DecisaoPersistencia.TERMINAL_IGNORADA,
                        analysisId,
                        analise.estado(),
                        null,
                        "Análise já no estado terminal " + analise.estado().valor() + "; resultado não gravado."
                );
            }

            // 5. Verificar prazo global (deadlineAt) enquanto aberta (T05)
            Instant deadline = analise.deadlineAt() != null ? analise.deadlineAt() : msg05.deadlineAt();
            if (deadline != null && agora.isAfter(deadline)) {
                OcorrenciaRejeicao ocorrencia = criarOcorrencia(
                        comp06,
                        analysisId,
                        messageId,
                        OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO,
                        "Prazo global ultrapassado antes da persistência.",
                        deadline,
                        origem,
                        agora
                ).comMensagemOriginal(original);
                atualizarEstadoTerminalInterno(conn, analysisId, EstadoAnalise.EXPIRADA, agora);
                inserirOcorrenciaPendenteInterno(conn, ocorrencia, agora);
                return new ResultadoPersistenciaComp06(
                        DecisaoPersistencia.EXPIRADA_REJEITADA,
                        analysisId,
                        EstadoAnalise.EXPIRADA,
                        ocorrencia,
                        "Prazo global expirado; análise marcada como Expirada e ocorrência PRAZO_EXPIRADO pendente."
                );
            }

            // 6. Verificar ordem das etapas (T06: exige conclusão de B4 -> A persistir / seq 5)
            if (analise.estado() != EstadoAnalise.A_PERSISTIR && analise.ultimaSequencia() < 5) {
                return new ResultadoPersistenciaComp06(
                        DecisaoPersistencia.FORA_DE_ORDEM_AGUARDAR,
                        analysisId,
                        analise.estado(),
                        null,
                        "MSG05 recebida antes da conclusão de B4 (estado=" + analise.estado().valor()
                                + ", ultimaSequencia=" + analise.ultimaSequencia() + ")."
                );
            }

            // 7. Caso válido: gravar resultado, consumo e estado Concluída na mesma transação
            Instant retencaoAte = agora.plus(RETENCAO_30_DIAS);

            String sqlResultado = """
                    INSERT INTO resultados_analise (
                        analysis_id, message_id, causation_id,
                        schema_version, oferta_version, criterios_version,
                        pedido_json, alternativas_json, msg05_json,
                        persistido_em, retencao_ate
                    ) VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?::jsonb, ?, ?)
                    ON CONFLICT (analysis_id) DO NOTHING
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sqlResultado)) {
                ps.setString(1, analysisId);
                ps.setString(2, messageId);
                ps.setString(3, msg05.causationId());
                ps.setString(4, msg05.schemaVersion());
                ps.setString(5, msg05.ofertaVersion());
                ps.setString(6, msg05.criteriosVersion());
                ps.setString(7, paraJson(msg05.payload().path("pedido")));
                ps.setString(8, paraJson(msg05.payload().path("alternativas")));
                ps.setString(9, paraJson(msg05));
                setInstant(ps, 10, agora);
                setInstant(ps, 11, retencaoAte);
                ps.executeUpdate();
            }

            inserirConsumoInterno(conn, comp06, messageId, analysisId, EtapaPipeline.COMP06.name(),
                    5, agora, retencaoAte);

            String sqlConcluir = """
                    UPDATE analises
                       SET estado = ?,
                           ultima_etapa_concluida = ?,
                           ultima_sequencia = 5,
                           atualizado_em = ?,
                           concluido_em = ?,
                           retencao_ate = ?
                     WHERE analysis_id = ?
                    """;
            try (PreparedStatement ps = conn.prepareStatement(sqlConcluir)) {
                ps.setString(1, EstadoAnalise.CONCLUIDA.valor());
                ps.setString(2, comp06);
                setInstant(ps, 3, agora);
                setInstant(ps, 4, agora);
                setInstant(ps, 5, retencaoAte);
                ps.setString(6, analysisId);
                ps.executeUpdate();
            }

            return new ResultadoPersistenciaComp06(
                    DecisaoPersistencia.CONCLUIDA_PERSISTIDA,
                    analysisId,
                    EstadoAnalise.CONCLUIDA,
                    null,
                    "Resultado persistido e análise marcada como Concluída."
            );
        });
    }

    @Override
    public ResultadoRealtimePersistido persistirResultadoRealtime(
            String reavaliacaoId,
            String analysisId,
            JsonNode resultadoRealtimeB4,
            Instant agora
    ) {
        ResultadoRealtimePersistido registo = ExtratorResultadoRealtime.construir(
                reavaliacaoId, analysisId, resultadoRealtimeB4, agora
        );

        String sql = """
                INSERT INTO resultados_realtime (
                    reavaliacao_id, analysis_id,
                    trip_chegada_id, trip_partida_id, paragem_chegada_id, paragem_partida_id,
                    data_servico, oferta_version, criterios_version,
                    instante_captura, origem_captura,
                    hora_chegada_planeada, hora_partida_planeada,
                    hora_chegada_prevista, hora_partida_prevista,
                    tempo_planeado_seg, tempo_previsto_seg,
                    dados_operacionais_suficientes, motivos_indisponibilidade_json,
                    tempo_minimo_seg, tempo_pedonal_seg, percurso_verificavel,
                    lacunas_dados_json, fontes_json,
                    classificacao_planeada, espera_prolongada_planeada,
                    classificacao_prevista, espera_prolongada_prevista,
                    justificacao_comparativa, resultado_completo_json,
                    persistido_em, retencao_ate
                ) VALUES (
                    ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb,
                    ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, ?::jsonb, ?, ?
                )
                ON CONFLICT (reavaliacao_id) DO NOTHING
                """;

        return executarEmTransacao(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, registo.reavaliacaoId());
                setStringOpcional(ps, 2, registo.analysisId());
                ps.setString(3, registo.tripChegadaId());
                ps.setString(4, registo.tripPartidaId());
                ps.setString(5, registo.paragemChegadaId());
                ps.setString(6, registo.paragemPartidaId());
                ps.setString(7, registo.dataServico());
                ps.setString(8, registo.ofertaVersion());
                ps.setString(9, registo.criteriosVersion());
                setInstant(ps, 10, registo.instanteCaptura());
                ps.setString(11, registo.origemCaptura());
                ps.setString(12, registo.horaChegadaPlaneada());
                ps.setString(13, registo.horaPartidaPlaneada());
                setStringOpcional(ps, 14, registo.horaChegadaPrevista());
                setStringOpcional(ps, 15, registo.horaPartidaPrevista());
                ps.setInt(16, registo.tempoPlaneadoSeg());
                setIntegerOpcional(ps, 17, registo.tempoPrevistoSeg());
                ps.setBoolean(18, registo.dadosOperacionaisSuficientes());
                ps.setString(19, paraJson(registo.motivosIndisponibilidadeOperacional()));
                setIntegerOpcional(ps, 20, registo.tempoMinimoSeg());
                setIntegerOpcional(ps, 21, registo.tempoPedonalSeg());
                ps.setBoolean(22, registo.percursoVerificavel());
                ps.setString(23, paraJson(registo.lacunasDados()));
                ps.setString(24, paraJson(registo.fontes()));
                ps.setString(25, registo.classificacaoPlaneada());
                setBooleanOpcional(ps, 26, registo.esperaProlongadaPlaneada());
                setStringOpcional(ps, 27, registo.classificacaoPrevista());
                setBooleanOpcional(ps, 28, registo.esperaProlongadaPrevista());
                ps.setString(29, registo.justificacaoComparativa());
                ps.setString(30, paraJson(registo.resultadoCompleto()));
                setInstant(ps, 31, registo.persistidoEm());
                setInstant(ps, 32, registo.retencaoAte());
                ps.executeUpdate();
            }
            return obterResultadoRealtimeInterno(conn, reavaliacaoId)
                    .orElseThrow(() -> new PersistenciaException(
                            "Falha ao ler resultado Realtime persistido: " + reavaliacaoId));
        });
    }

    @Override
    public boolean jaConsumiu(String componentId, String messageId) {
        return executarLeitura(conn -> jaConsumiuInterno(conn, componentId, messageId));
    }

    @Override
    public Optional<RegistoAnalise> obterAnalise(String analysisId) {
        return executarLeitura(conn -> obterAnaliseInterno(conn, analysisId, false));
    }

    @Override
    public List<RegistoAnalise> listarAnalises() {
        String sql = """
                SELECT analysis_id, estado, ultima_etapa_concluida, ultima_sequencia,
                       schema_version, oferta_version, criterios_version,
                       pedido_json, criado_em, deadline_at, atualizado_em, concluido_em, retencao_ate
                  FROM analises
                 ORDER BY criado_em DESC, analysis_id ASC
                """;
        return executarLeitura(conn -> {
            List<RegistoAnalise> lista = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lista.add(new RegistoAnalise(
                            rs.getString("analysis_id"),
                            EstadoAnalise.deValor(rs.getString("estado")),
                            rs.getString("ultima_etapa_concluida"),
                            rs.getInt("ultima_sequencia"),
                            rs.getString("schema_version"),
                            rs.getString("oferta_version"),
                            rs.getString("criterios_version"),
                            lerJson(rs.getString("pedido_json")),
                            getInstant(rs, "criado_em"),
                            getInstant(rs, "deadline_at"),
                            getInstant(rs, "atualizado_em"),
                            getInstant(rs, "concluido_em"),
                            getInstant(rs, "retencao_ate")
                    ));
                }
            }
            return lista;
        });
    }

    @Override
    public Optional<ResultadoAnalisePersistido> obterResultado(String analysisId) {
        String sql = """
                SELECT analysis_id, message_id, causation_id,
                       schema_version, oferta_version, criterios_version,
                       pedido_json, alternativas_json, msg05_json,
                       persistido_em, retencao_ate
                  FROM resultados_analise
                 WHERE analysis_id = ?
                """;
        return executarLeitura(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, analysisId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.empty();
                    }
                    return Optional.of(new ResultadoAnalisePersistido(
                            rs.getString("analysis_id"),
                            rs.getString("message_id"),
                            rs.getString("causation_id"),
                            rs.getString("schema_version"),
                            rs.getString("oferta_version"),
                            rs.getString("criterios_version"),
                            lerJson(rs.getString("pedido_json")),
                            lerJson(rs.getString("alternativas_json")),
                            lerJson(rs.getString("msg05_json")),
                            getInstant(rs, "persistido_em"),
                            getInstant(rs, "retencao_ate")
                    ));
                }
            }
        });
    }

    @Override
    public int contarResultados(String analysisId) {
        String sql = "SELECT COUNT(*) FROM resultados_analise WHERE analysis_id = ?";
        return executarLeitura(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, analysisId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }

    @Override
    public List<OcorrenciaPendente> listarOcorrenciasPendentes() {
        String sql = """
                SELECT payload_json, chave_kafka, estado_publicacao, criado_em, publicado_em
                  FROM ocorrencias_pendentes
                 WHERE estado_publicacao = 'PENDENTE'
                 ORDER BY criado_em ASC, error_id ASC
                """;
        return executarLeitura(conn -> {
            List<OcorrenciaPendente> lista = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    OcorrenciaRejeicao ocorrencia = OcorrenciaJson.ler(rs.getString("payload_json"));
                    lista.add(new OcorrenciaPendente(
                            ocorrencia,
                            rs.getString("chave_kafka"),
                            EstadoPublicacao.valueOf(rs.getString("estado_publicacao")),
                            getInstant(rs, "criado_em"),
                            getInstant(rs, "publicado_em")
                    ));
                }
            } catch (JsonProcessingException e) {
                throw new PersistenciaException("Erro ao desserializar ocorrência pendente.", e);
            }
            return lista;
        });
    }

    @Override
    public boolean marcarOcorrenciaPublicada(String errorId, Instant publicadoEm) {
        String sql = """
                UPDATE ocorrencias_pendentes
                   SET estado_publicacao = 'PUBLICADA',
                       publicado_em = ?
                 WHERE error_id = ?
                   AND estado_publicacao = 'PENDENTE'
                """;
        return executarEmTransacao(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                setInstant(ps, 1, publicadoEm);
                ps.setString(2, errorId);
                return ps.executeUpdate() == 1;
            }
        });
    }

    @Override
    public boolean registarDiagnosticoRejeicao(OcorrenciaRejeicao ocorrencia, Instant registadoEm) {
        Objects.requireNonNull(ocorrencia, "ocorrencia é obrigatória");
        Objects.requireNonNull(registadoEm, "registadoEm é obrigatório");

        String sql = """
                INSERT INTO diagnostico_rejeitados (
                    error_id, schema_version, timestamp_evento,
                    analysis_id, message_id, component_id, code, reason, deadline_at,
                    source_topic, source_partition, source_offset,
                    payload_json, registado_em, retencao_ate
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                ON CONFLICT (error_id) DO NOTHING
                """;

        return executarEmTransacao(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, ocorrencia.errorId());
                ps.setString(2, ocorrencia.schemaVersion());
                setInstant(ps, 3, ocorrencia.timestamp());
                setStringOpcional(ps, 4, ocorrencia.analysisId());
                setStringOpcional(ps, 5, ocorrencia.messageId());
                ps.setString(6, ocorrencia.componentId());
                ps.setString(7, ocorrencia.code());
                ps.setString(8, ocorrencia.reason());
                setInstant(ps, 9, ocorrencia.deadlineAt());
                ps.setString(10, ocorrencia.source().topic());
                setIntegerOpcional(ps, 11, ocorrencia.source().partition());
                setLongOpcional(ps, 12, ocorrencia.source().offset());
                ps.setString(13, OcorrenciaJson.escrever(ocorrencia));
                setInstant(ps, 14, registadoEm);
                setInstant(ps, 15, registadoEm.plus(RETENCAO_30_DIAS));
                return ps.executeUpdate() == 1;
            } catch (JsonProcessingException e) {
                throw new PersistenciaException("Erro ao serializar ocorrência para diagnóstico.", e);
            }
        });
    }

    @Override
    public Optional<RegistoDiagnostico> obterDiagnostico(String errorId) {
        String sql = """
                SELECT payload_json, registado_em, retencao_ate
                  FROM diagnostico_rejeitados
                 WHERE error_id = ?
                """;
        return executarLeitura(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, errorId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.empty();
                    }
                    return Optional.of(new RegistoDiagnostico(
                            OcorrenciaJson.ler(rs.getString("payload_json")),
                            getInstant(rs, "registado_em"),
                            getInstant(rs, "retencao_ate")
                    ));
                }
            } catch (JsonProcessingException e) {
                throw new PersistenciaException("Erro ao ler diagnóstico de rejeição.", e);
            }
        });
    }

    @Override
    public int contarDiagnosticos(String errorId) {
        String sql = "SELECT COUNT(*) FROM diagnostico_rejeitados WHERE error_id = ?";
        return executarLeitura(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, errorId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        });
    }

    @Override
    public List<RegistoDiagnostico> listarDiagnosticos() {
        String sql = """
                SELECT payload_json, registado_em, retencao_ate
                  FROM diagnostico_rejeitados
                 ORDER BY registado_em ASC, error_id ASC
                """;
        return executarLeitura(conn -> {
            List<RegistoDiagnostico> lista = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lista.add(new RegistoDiagnostico(
                            OcorrenciaJson.ler(rs.getString("payload_json")),
                            getInstant(rs, "registado_em"),
                            getInstant(rs, "retencao_ate")
                    ));
                }
            } catch (JsonProcessingException e) {
                throw new PersistenciaException("Erro ao listar diagnósticos.", e);
            }
            return lista;
        });
    }

    @Override
    public Optional<ResultadoRealtimePersistido> obterResultadoRealtime(String reavaliacaoId) {
        return executarLeitura(conn -> obterResultadoRealtimeInterno(conn, reavaliacaoId));
    }

    @Override
    public List<ResultadoRealtimePersistido> listarResultadosRealtimePorAnalise(String analysisId) {
        String sql = """
                SELECT *
                  FROM resultados_realtime
                 WHERE analysis_id = ?
                 ORDER BY persistido_em ASC, reavaliacao_id ASC
                """;
        return executarLeitura(conn -> {
            List<ResultadoRealtimePersistido> lista = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, analysisId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        lista.add(mapearResultadoRealtime(rs));
                    }
                }
            }
            return lista;
        });
    }

    @Override
    public List<ResultadoRealtimePersistido> listarResultadosRealtime() {
        String sql = """
                SELECT *
                  FROM resultados_realtime
                 ORDER BY persistido_em DESC, reavaliacao_id ASC
                """;
        return executarLeitura(conn -> {
            List<ResultadoRealtimePersistido> lista = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lista.add(mapearResultadoRealtime(rs));
                }
            }
            return lista;
        });
    }

    // ---- Métodos internos auxiliares sobre uma ligação/transação ativa ----

    private Optional<RegistoAnalise> obterAnaliseInterno(Connection conn, String analysisId, boolean forUpdate)
            throws SQLException {
        String sql = """
                SELECT analysis_id, estado, ultima_etapa_concluida, ultima_sequencia,
                       schema_version, oferta_version, criterios_version,
                       pedido_json, criado_em, deadline_at, atualizado_em, concluido_em, retencao_ate
                  FROM analises
                 WHERE analysis_id = ?
                """ + (forUpdate ? " FOR UPDATE" : "");
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, analysisId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new RegistoAnalise(
                        rs.getString("analysis_id"),
                        EstadoAnalise.deValor(rs.getString("estado")),
                        rs.getString("ultima_etapa_concluida"),
                        rs.getInt("ultima_sequencia"),
                        rs.getString("schema_version"),
                        rs.getString("oferta_version"),
                        rs.getString("criterios_version"),
                        lerJson(rs.getString("pedido_json")),
                        getInstant(rs, "criado_em"),
                        getInstant(rs, "deadline_at"),
                        getInstant(rs, "atualizado_em"),
                        getInstant(rs, "concluido_em"),
                        getInstant(rs, "retencao_ate")
                ));
            }
        }
    }

    private Optional<ResultadoRealtimePersistido> obterResultadoRealtimeInterno(Connection conn, String reavaliacaoId)
            throws SQLException {
        String sql = "SELECT * FROM resultados_realtime WHERE reavaliacao_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, reavaliacaoId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapearResultadoRealtime(rs));
            }
        }
    }

    private ResultadoRealtimePersistido mapearResultadoRealtime(ResultSet rs) throws SQLException {
        return new ResultadoRealtimePersistido(
                rs.getString("reavaliacao_id"),
                rs.getString("analysis_id"),
                rs.getString("trip_chegada_id"),
                rs.getString("trip_partida_id"),
                rs.getString("paragem_chegada_id"),
                rs.getString("paragem_partida_id"),
                rs.getString("data_servico"),
                rs.getString("oferta_version"),
                rs.getString("criterios_version"),
                getInstant(rs, "instante_captura"),
                rs.getString("origem_captura"),
                rs.getString("hora_chegada_planeada"),
                rs.getString("hora_partida_planeada"),
                rs.getString("hora_chegada_prevista"),
                rs.getString("hora_partida_prevista"),
                rs.getInt("tempo_planeado_seg"),
                getIntegerOpcional(rs, "tempo_previsto_seg"),
                rs.getBoolean("dados_operacionais_suficientes"),
                ExtratorResultadoRealtime.listaTextos(lerJson(rs.getString("motivos_indisponibilidade_json"))),
                getIntegerOpcional(rs, "tempo_minimo_seg"),
                getIntegerOpcional(rs, "tempo_pedonal_seg"),
                rs.getBoolean("percurso_verificavel"),
                ExtratorResultadoRealtime.listaTextos(lerJson(rs.getString("lacunas_dados_json"))),
                ExtratorResultadoRealtime.listaTextos(lerJson(rs.getString("fontes_json"))),
                rs.getString("classificacao_planeada"),
                getBooleanOpcional(rs, "espera_prolongada_planeada"),
                rs.getString("classificacao_prevista"),
                getBooleanOpcional(rs, "espera_prolongada_prevista"),
                rs.getString("justificacao_comparativa"),
                lerJson(rs.getString("resultado_completo_json")),
                getInstant(rs, "persistido_em"),
                getInstant(rs, "retencao_ate")
        );
    }

    private boolean jaConsumiuInterno(Connection conn, String componentId, String messageId) throws SQLException {
        String sql = "SELECT 1 FROM consumos_mensagens WHERE component_id = ? AND message_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, componentId);
            ps.setString(2, messageId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private boolean jaConsumiuAnaliseEtapaInterno(Connection conn, String analysisId, String componentId)
            throws SQLException {
        String sql = "SELECT 1 FROM consumos_mensagens WHERE analysis_id = ? AND component_id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, analysisId);
            ps.setString(2, componentId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private void inserirConsumoInterno(
            Connection conn,
            String componentId,
            String messageId,
            String analysisId,
            String etapa,
            int sequenceNumber,
            Instant consumidoEm,
            Instant retencaoAte
    ) throws SQLException {
        String sql = """
                INSERT INTO consumos_mensagens (
                    component_id, message_id, analysis_id, etapa, sequence_number, consumido_em, retencao_ate
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, componentId);
            ps.setString(2, messageId);
            ps.setString(3, analysisId);
            ps.setString(4, etapa);
            ps.setInt(5, sequenceNumber);
            setInstant(ps, 6, consumidoEm);
            setInstant(ps, 7, retencaoAte);
            ps.executeUpdate();
        }
    }

    /** Uma entrega repetida não cria outra ocorrência nem faz recuar uma análise. */
    public void aplicarEvento(EventoFiltro evento) {
        executarEmTransacao(conn -> {
            var etapa = evento.etapa();
            var erro = evento.erro();
            if (erro != null) {
                if (evento.terminal() && evento.analysisId() != null) {
                    var estado = OcorrenciaRejeicao.CODIGO_PRAZO_EXPIRADO.equals(erro.code())
                            ? EstadoAnalise.EXPIRADA : EstadoAnalise.FALHADA;
                    atualizarEstadoTerminalInterno(conn, evento.analysisId(), estado, evento.instante());
                }
                inserirOcorrenciaPendenteInterno(conn, erro, evento.instante());
            } else {
                String sql = """
                        UPDATE analises
                           SET estado = ?, ultima_etapa_concluida = ?, ultima_sequencia = ?,
                               atualizado_em = GREATEST(atualizado_em, ?)
                         WHERE analysis_id = ? AND ultima_sequencia < ?
                           AND estado NOT IN ('Concluída', 'Falhada', 'Expirada')
                        """;
                try (var ps = conn.prepareStatement(sql)) {
                    ps.setString(1, etapa.estadoAposConclusao().valor());
                    ps.setString(2, etapa.componentId());
                    ps.setInt(3, etapa.sequenceSaida());
                    setInstant(ps, 4, evento.instante());
                    ps.setString(5, evento.analysisId());
                    ps.setInt(6, etapa.sequenceSaida());
                    ps.executeUpdate();
                }
            }
            return null;
        });
    }

    private void atualizarEstadoTerminalInterno(
            Connection conn,
            String analysisId,
            EstadoAnalise estadoTerminal,
            Instant agora
    ) throws SQLException {
        String sql = """
                UPDATE analises
                   SET estado = ?,
                       atualizado_em = ?,
                       concluido_em = ?,
                       retencao_ate = ?
                 WHERE analysis_id = ?
                   AND estado NOT IN ('Concluída', 'Falhada', 'Expirada')
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, estadoTerminal.valor());
            setInstant(ps, 2, agora);
            setInstant(ps, 3, agora);
            setInstant(ps, 4, agora.plus(RETENCAO_30_DIAS));
            ps.setString(5, analysisId);
            ps.executeUpdate();
        }
    }

    private void inserirOcorrenciaPendenteInterno(
            Connection conn,
            OcorrenciaRejeicao ocorrencia,
            Instant criadoEm
    ) throws SQLException {
        String sql = """
                INSERT INTO ocorrencias_pendentes (
                    error_id, schema_version, timestamp_evento,
                    analysis_id, message_id, component_id, code, reason, deadline_at,
                    source_topic, source_partition, source_offset,
                    chave_kafka, payload_json, estado_publicacao, criado_em, publicado_em
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, 'PENDENTE', ?, NULL)
                ON CONFLICT (error_id) DO NOTHING
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ocorrencia.errorId());
            ps.setString(2, ocorrencia.schemaVersion());
            setInstant(ps, 3, ocorrencia.timestamp());
            setStringOpcional(ps, 4, ocorrencia.analysisId());
            setStringOpcional(ps, 5, ocorrencia.messageId());
            ps.setString(6, ocorrencia.componentId());
            ps.setString(7, ocorrencia.code());
            ps.setString(8, ocorrencia.reason());
            setInstant(ps, 9, ocorrencia.deadlineAt());
            ps.setString(10, ocorrencia.source().topic());
            setIntegerOpcional(ps, 11, ocorrencia.source().partition());
            setLongOpcional(ps, 12, ocorrencia.source().offset());
            ps.setString(13, ocorrencia.chaveKafka());
            ps.setString(14, OcorrenciaJson.escrever(ocorrencia));
            setInstant(ps, 15, criadoEm);
            ps.executeUpdate();
        } catch (JsonProcessingException e) {
            throw new PersistenciaException("Erro ao serializar ocorrência pendente.", e);
        }
    }

    private OcorrenciaRejeicao criarOcorrencia(
            String componentId,
            String analysisId,
            String messageId,
            String code,
            String reason,
            Instant deadlineAt,
            OrigemMensagem origem,
            Instant agora
    ) {
        return new OcorrenciaRejeicao(
                geradorErrorId.get(),
                OcorrenciaRejeicao.SCHEMA_VERSION_PADRAO,
                agora.truncatedTo(ChronoUnit.SECONDS),
                analysisId,
                messageId,
                componentId,
                code,
                reason,
                deadlineAt,
                origem
        );
    }

    @FunctionalInterface
    private interface AcaoSql<T> {
        T executar(Connection conn) throws SQLException;
    }

    private <T> T executarEmTransacao(AcaoSql<T> acao) {
        try (Connection conn = configuracao.abrirLigacao()) {
            conn.setAutoCommit(false);
            try {
                T resultado = acao.executar(conn);
                conn.commit();
                return resultado;
            } catch (Exception e) {
                try {
                    conn.rollback();
                } catch (SQLException rollbackEx) {
                    e.addSuppressed(rollbackEx);
                }
                if (e instanceof PersistenciaException pe) {
                    throw pe;
                }
                throw new PersistenciaException("Erro na transação PostgreSQL: " + e.getMessage(), e);
            }
        } catch (SQLException e) {
            throw new PersistenciaException("Erro ao abrir ligação PostgreSQL: " + e.getMessage(), e);
        }
    }

    private <T> T executarLeitura(AcaoSql<T> acao) {
        try (Connection conn = configuracao.abrirLigacao()) {
            return acao.executar(conn);
        } catch (SQLException e) {
            throw new PersistenciaException("Erro ao consultar PostgreSQL: " + e.getMessage(), e);
        }
    }

    private static String carregarSchemaSql() {
        try (InputStream is = RepositorioPipelinePostgres.class.getResourceAsStream(CAMINHO_SCHEMA)) {
            if (is == null) {
                throw new PersistenciaException("Ficheiro de esquema não encontrado no classpath: " + CAMINHO_SCHEMA);
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new PersistenciaException("Erro ao ler o ficheiro " + CAMINHO_SCHEMA, e);
        }
    }

    private static String paraJson(Object valor) {
        try {
            return MAPPER.writeValueAsString(valor);
        } catch (JsonProcessingException e) {
            throw new PersistenciaException("Erro ao serializar JSON.", e);
        }
    }

    private static JsonNode lerJson(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new PersistenciaException("Erro ao ler JSON da base de dados.", e);
        }
    }

    private static void setInstant(PreparedStatement ps, int idx, Instant instant) throws SQLException {
        if (instant == null) {
            ps.setNull(idx, Types.TIMESTAMP_WITH_TIMEZONE);
        } else {
            ps.setObject(idx, instant.atOffset(ZoneOffset.UTC));
        }
    }

    private static Instant getInstant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime odt = rs.getObject(col, OffsetDateTime.class);
        return odt == null ? null : odt.toInstant();
    }

    private static void setStringOpcional(PreparedStatement ps, int idx, String valor) throws SQLException {
        if (valor == null) {
            ps.setNull(idx, Types.VARCHAR);
        } else {
            ps.setString(idx, valor);
        }
    }

    private static void setIntegerOpcional(PreparedStatement ps, int idx, Integer valor) throws SQLException {
        if (valor == null) {
            ps.setNull(idx, Types.INTEGER);
        } else {
            ps.setInt(idx, valor);
        }
    }

    private static void setLongOpcional(PreparedStatement ps, int idx, Long valor) throws SQLException {
        if (valor == null) {
            ps.setNull(idx, Types.BIGINT);
        } else {
            ps.setLong(idx, valor);
        }
    }

    private static void setBooleanOpcional(PreparedStatement ps, int idx, Boolean valor) throws SQLException {
        if (valor == null) {
            ps.setNull(idx, Types.BOOLEAN);
        } else {
            ps.setBoolean(idx, valor);
        }
    }

    private static Integer getIntegerOpcional(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static String paraJsonSeguro(Object obj) {
        try {
            return MAPPER.writeValueAsString(obj);
        } catch (Exception e) {
            return null;
        }
    }

    private static Boolean getBooleanOpcional(ResultSet rs, String col) throws SQLException {
        boolean v = rs.getBoolean(col);
        return rs.wasNull() ? null : v;
    }
}
