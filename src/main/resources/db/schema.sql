-- Esquema de persistência PostgreSQL — InterLink Minho (M3 / COMP06 + Contrato B1-B4)
-- Alinhado com as secções 4.4, 4.7, 5.2, 5.4 e 5.5 do documento M3 (Desafios 1 a 5)
-- e com o Incremento 2 (GTFS Realtime — RF14 e RF15).

-- 1. Estado global das análises (COMP01 cria em 'Pendente'; COMP06 aplica eventos Kafka de B1-B4 e persiste o resultado)
CREATE TABLE IF NOT EXISTS analises (
    analysis_id             TEXT PRIMARY KEY,
    estado                  TEXT NOT NULL CHECK (estado IN (
                                'Pendente',
                                'Em processamento',
                                'A persistir',
                                'Concluída',
                                'Falhada',
                                'Expirada'
                            )),
    ultima_etapa_concluida  TEXT NOT NULL,
    ultima_sequencia        INTEGER NOT NULL DEFAULT 1,
    schema_version          TEXT NOT NULL,
    oferta_version          TEXT NOT NULL,
    criterios_version       TEXT NOT NULL,
    pedido_json             JSONB NOT NULL,
    criado_em               TIMESTAMPTZ NOT NULL,
    deadline_at             TIMESTAMPTZ NOT NULL,
    atualizado_em           TIMESTAMPTZ NOT NULL,
    concluido_em            TIMESTAMPTZ,
    retencao_ate            TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_analises_estado
    ON analises (estado);

CREATE INDEX IF NOT EXISTS idx_analises_deadline
    ON analises (deadline_at);

-- 2. Registo de consumo idempotente por componente e messageId (COMP02 a COMP06)
CREATE TABLE IF NOT EXISTS consumos_mensagens (
    component_id    TEXT NOT NULL,
    message_id      TEXT NOT NULL,
    analysis_id     TEXT NOT NULL REFERENCES analises(analysis_id) ON DELETE CASCADE,
    etapa           TEXT NOT NULL,
    sequence_number INTEGER NOT NULL,
    consumido_em    TIMESTAMPTZ NOT NULL,
    retencao_ate    TIMESTAMPTZ,
    PRIMARY KEY (component_id, message_id),
    CONSTRAINT uq_consumos_analise_componente UNIQUE (analysis_id, component_id)
);

CREATE INDEX IF NOT EXISTS idx_consumos_analysis_id
    ON consumos_mensagens (analysis_id);

-- 3. Resultados finais consolidados (COMP06 / DResultadosAnalise) com unicidade por analysis_id
CREATE TABLE IF NOT EXISTS resultados_analise (
    analysis_id        TEXT PRIMARY KEY REFERENCES analises(analysis_id) ON DELETE CASCADE,
    message_id         TEXT NOT NULL,
    causation_id       TEXT,
    schema_version     TEXT NOT NULL,
    oferta_version     TEXT NOT NULL,
    criterios_version  TEXT NOT NULL,
    pedido_json        JSONB NOT NULL,
    alternativas_json  JSONB NOT NULL,
    msg05_json         JSONB NOT NULL,
    persistido_em      TIMESTAMPTZ NOT NULL,
    retencao_ate       TIMESTAMPTZ NOT NULL
);

-- 4. Ocorrências pendentes para publicação recuperável em analise.rejeitados (Transactional Outbox)
CREATE TABLE IF NOT EXISTS ocorrencias_pendentes (
    error_id          TEXT PRIMARY KEY,
    schema_version    TEXT NOT NULL,
    timestamp_evento  TIMESTAMPTZ NOT NULL,
    analysis_id       TEXT,
    message_id        TEXT,
    component_id      TEXT NOT NULL,
    code              TEXT NOT NULL,
    reason            TEXT NOT NULL,
    deadline_at       TIMESTAMPTZ,
    source_topic      TEXT NOT NULL,
    source_partition  INTEGER,
    source_offset     BIGINT,
    chave_kafka       TEXT NOT NULL,
    payload_json      JSONB NOT NULL,
    estado_publicacao TEXT NOT NULL CHECK (estado_publicacao IN ('PENDENTE', 'PUBLICADA')),
    criado_em         TIMESTAMPTZ NOT NULL,
    publicado_em      TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_ocorrencias_pendentes_estado
    ON ocorrencias_pendentes (estado_publicacao, criado_em);

-- 5. Registo técnico de diagnóstico consumido de analise.rejeitados (idempotente por error_id)
CREATE TABLE IF NOT EXISTS diagnostico_rejeitados (
    error_id          TEXT PRIMARY KEY,
    schema_version    TEXT NOT NULL,
    timestamp_evento  TIMESTAMPTZ NOT NULL,
    analysis_id       TEXT,
    message_id        TEXT,
    component_id      TEXT NOT NULL,
    code              TEXT NOT NULL,
    reason            TEXT NOT NULL,
    deadline_at       TIMESTAMPTZ,
    source_topic      TEXT NOT NULL,
    source_partition  INTEGER,
    source_offset     BIGINT,
    payload_json      JSONB NOT NULL,
    registado_em      TIMESTAMPTZ NOT NULL,
    retencao_ate      TIMESTAMPTZ NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_diagnostico_analysis_id
    ON diagnostico_rejeitados (analysis_id);

-- 6. Resultados de reavaliação operacional GTFS Realtime (Incremento 2 — RF14 e RF15 / COMP06)
CREATE TABLE IF NOT EXISTS resultados_realtime (
    reavaliacao_id                  TEXT PRIMARY KEY,
    analysis_id                     TEXT,
    trip_chegada_id                 TEXT NOT NULL,
    trip_partida_id                 TEXT NOT NULL,
    paragem_chegada_id              TEXT NOT NULL,
    paragem_partida_id              TEXT NOT NULL,
    data_servico                    TEXT NOT NULL,
    oferta_version                  TEXT NOT NULL,
    criterios_version               TEXT NOT NULL,
    instante_captura                TIMESTAMPTZ NOT NULL,
    origem_captura                  TEXT NOT NULL,
    hora_chegada_planeada           TEXT NOT NULL,
    hora_partida_planeada           TEXT NOT NULL,
    hora_chegada_prevista           TEXT,
    hora_partida_prevista           TEXT,
    tempo_planeado_seg              INTEGER NOT NULL,
    tempo_previsto_seg              INTEGER,
    dados_operacionais_suficientes  BOOLEAN NOT NULL,
    motivos_indisponibilidade_json  JSONB NOT NULL,
    tempo_minimo_seg                INTEGER,
    tempo_pedonal_seg               INTEGER,
    percurso_verificavel            BOOLEAN NOT NULL,
    lacunas_dados_json              JSONB NOT NULL,
    fontes_json                     JSONB NOT NULL,
    classificacao_planeada          TEXT NOT NULL,
    espera_prolongada_planeada      BOOLEAN,
    classificacao_prevista          TEXT,
    espera_prolongada_prevista      BOOLEAN,
    justificacao_comparativa        TEXT NOT NULL,
    resultado_completo_json         JSONB NOT NULL,
    persistido_em                   TIMESTAMPTZ NOT NULL,
    retencao_ate                    TIMESTAMPTZ NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_resultados_realtime_analysis_id
    ON resultados_realtime (analysis_id);

CREATE INDEX IF NOT EXISTS idx_resultados_realtime_viagens
    ON resultados_realtime (trip_chegada_id, trip_partida_id, instante_captura);

-- Cada filtro escreve apenas a sua tabela. Sem dependência da linha de analises.
CREATE TABLE IF NOT EXISTS consumos_b1 (
    analysis_id TEXT PRIMARY KEY,
    message_id TEXT NOT NULL UNIQUE,
    consumido_em TIMESTAMPTZ NOT NULL,
    sucesso BOOLEAN NOT NULL
);
CREATE TABLE IF NOT EXISTS consumos_b2 (
    analysis_id TEXT PRIMARY KEY,
    message_id TEXT NOT NULL UNIQUE,
    consumido_em TIMESTAMPTZ NOT NULL,
    sucesso BOOLEAN NOT NULL
);
CREATE TABLE IF NOT EXISTS consumos_b3 (
    analysis_id TEXT PRIMARY KEY,
    message_id TEXT NOT NULL UNIQUE,
    consumido_em TIMESTAMPTZ NOT NULL,
    sucesso BOOLEAN NOT NULL
);
CREATE TABLE IF NOT EXISTS consumos_b4 (
    analysis_id TEXT PRIMARY KEY,
    message_id TEXT NOT NULL UNIQUE,
    consumido_em TIMESTAMPTZ NOT NULL,
    sucesso BOOLEAN NOT NULL
);

-- Migração idempotente de consumos anteriores à separação por filtro.
INSERT INTO consumos_b1 (analysis_id, message_id, consumido_em, sucesso)
SELECT analysis_id, message_id, consumido_em, TRUE FROM consumos_mensagens WHERE component_id = 'COMP02'
ON CONFLICT DO NOTHING;
INSERT INTO consumos_b2 (analysis_id, message_id, consumido_em, sucesso)
SELECT analysis_id, message_id, consumido_em, TRUE FROM consumos_mensagens WHERE component_id = 'COMP03'
ON CONFLICT DO NOTHING;
INSERT INTO consumos_b3 (analysis_id, message_id, consumido_em, sucesso)
SELECT analysis_id, message_id, consumido_em, TRUE FROM consumos_mensagens WHERE component_id = 'COMP04'
ON CONFLICT DO NOTHING;
INSERT INTO consumos_b4 (analysis_id, message_id, consumido_em, sucesso)
SELECT analysis_id, message_id, consumido_em, TRUE FROM consumos_mensagens WHERE component_id = 'COMP05'
ON CONFLICT DO NOTHING;
