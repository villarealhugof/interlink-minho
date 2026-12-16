# Contrato Comum de Persistência, Estados, Idempotência e Rejeitados

> Responsável: Bernardo (`COMP06` — Tarefas 26 a 29)  
> Esquema SQL: `src/main/resources/db/schema.sql`  
> Pacotes Java: `pt.interlink.persistencia` e `pt.interlink.rejeitados`

Este documento descreve o esquema PostgreSQL e as interfaces Java de controlo e persistência (`ControloFiltro` / `ControloFiltroKafka` nos filtros `B1–B4` e `ContratoEstadoPipeline` em `COMP01` e `COMP06`).

---

## 1. Ligação PostgreSQL e Inicialização do Esquema

O serviço `postgres` em `compose.yaml` usa por omissão:

- `POSTGRES_URL`: `jdbc:postgresql://localhost:5432/interlink`
- `POSTGRES_USER`: `interlink`
- `POSTGRES_PASSWORD`: `interlink_dev`

Inicialização em Java (idempotente com `CREATE TABLE IF NOT EXISTS`):

```java
ConfiguracaoPostgres cfg = ConfiguracaoPostgres.deAmbiente();
RepositorioPipelinePostgres repo = new RepositorioPipelinePostgres(cfg);
repo.inicializarEsquema();
```

---

## 2. Tabelas PostgreSQL

| Tabela | Chave / Unicidade | Finalidade | Retenção (secção 5.5 M3) |
|---|---|---|---|
| `analises` | `PK (analysis_id)` | Estado global (`Pendente`, `Em processamento`, `A persistir`, `Concluída`, `Falhada`, `Expirada`), última etapa concluída, versões e `deadline_at`. Criada por `COMP01` e atualizada em exclusivo por `COMP06` (`RotaEstadoComp06` e `RotaPersistenciaComp06`). | Execução + 30 dias após estado terminal |
| `consumos_b1` .. `consumos_b4` | `PK (analysis_id)` e `UNIQUE (message_id)` | Tabela privada de idempotência por filtro (`B1`–`B4`), acessível apenas às réplicas do próprio filtro (sem leitura nem escrita entre filtros). | Execução |
| `consumos_mensagens` | `PK (component_id, message_id)` e `UNIQUE (analysis_id, component_id)` | Projeção consolidada de consumo idempotente mantida exclusivamente por `COMP06`. | Execução + 30 dias após fecho |
| `resultados_analise` | `PK (analysis_id)` | Resultado consolidado final gravado por `COMP06` (`DResultadosAnalise`), garantindo unicidade por `analysisId`. | 30 dias após conclusão |
| `ocorrencias_pendentes` | `PK (error_id)` | Caixa de saída transacional (*Transactional Outbox*) para publicação recuperável em `analise.rejeitados`. | Até confirmação de publicação |
| `diagnostico_rejeitados` | `PK (error_id)` | Registo técnico mantido pelo consumidor idempotente de `analise.rejeitados`. | 30 dias após publicação |
| `resultados_realtime` | `PK (reavaliacao_id)` | Reavaliações operacionais do Incremento 2 (RF14/RF15): horários planeados e previstos, ambos os intervalos (incluindo negativo), ambas as classificações, `criterios_version`, `instante_captura` e suficiência operacional. | 30 dias após persistência |

---

## 3. Como Integrar em `COMP01` e `B1–B4`

### 3.1. `COMP01` (Submissão do pedido)

Após criar a `MSG01` válida:

```java
repo.registarAnalisePendente(msg01, Instant.now());
```

Cria o registo em `analises` com `estado = 'Pendente'`, `ultima_etapa_concluida = 'COMP01'` e `ultima_sequencia = 1`.

### 3.2. Filtros `B1` (`COMP02`), `B2` (`COMP03`), `B3` (`COMP04`) e `B4` (`COMP05`)

Em execução distribuída (`Pipeline.java` / `compose.yaml`), os filtros **não leem nem escrevem nas tabelas globais** (`analises`, `consumos_mensagens`, `ocorrencias_pendentes`). Cada filtro usa `ControloFiltroKafka` (via `RotaEstadoComp06.emissor(...)`):

- **Idempotência isolada por filtro:** consulta e grava exclusivamente a sua tabela privada (`consumos_b1`..`consumos_b4`), partilhada apenas entre réplicas do mesmo filtro (ex.: 3 réplicas de `b3`).
- **Validação local sobre o envelope Kafka:** verifica `sequenceNumber` esperado e `deadlineAt` diretamente na mensagem recebida, sem consultar o estado de outros filtros na base de dados.
- **Projeção assíncrona via `analise.estado`:** cada conclusão ou rejeição é publicada de forma síncrona como `EventoFiltro` no tópico Kafka `analise.estado`. O serviço `persistencia` (`COMP06` / `RotaEstadoComp06`) é o **único consumidor e escritor** que projeta estes eventos em `analises`, `consumos_mensagens` e `ocorrencias_pendentes` (garantindo transições não-regressivas e idempotência).

*(Nota: em testes unitários em memória, `RepositorioPipelineMemoria` implementa a mesma interface `ControloFiltro`, preservando compatibilidade com toda a bateria de testes.)*

### 3.3. Tratamento de Expiração e Falha Definitiva (`analise.rejeitados`)

- **Prazo ultrapassado (`agora > deadlineAt`):** em `B1–B4`, `ControloFiltroKafka.verificarEntradaEtapa(...)` emite um `EventoFiltro` terminal com `PRAZO_EXPIRADO` para `analise.estado`, e `COMP06` (`RotaEstadoComp06`) atualiza `analises` para `Expirada` e grava a ocorrência em `ocorrencias_pendentes` **na mesma transação**; em `COMP06`, `processarMsg05Transacional` faz o mesmo diretamente.
- **Envelope danificado:** `registarEnvelopeDanificado(componentId, motivo, origem, agora, originalPayload)` gera uma ocorrência com `analysisId = null`, `messageId = null`, `deadlineAt = null`, `chaveKafka = errorId` e `originalPayload` integral (emitida via `analise.estado` nos filtros ou gravada diretamente por `COMP06`).
- **Falha definitiva:** `registarFalhaDefinitiva(...)` com `terminal = true` marca apenas a análise afetada como `Falhada` (via `COMP06`), sem afetar outras análises (cenário T08).

---

## 4. Contrato JSON de `analise.rejeitados`

Segue exatamente as secções 5.2 e 5.3 do documento M3:

```json
{
  "errorId": "ERR-001",
  "schemaVersion": "1.0",
  "timestamp": "2026-11-25T12:01:02Z",
  "analysisId": "ANA-001",
  "messageId": "MSG-005",
  "componentId": "COMP06",
  "code": "PRAZO_EXPIRADO",
  "reason": "Prazo global ultrapassado antes da persistência.",
  "deadlineAt": "2026-11-25T12:01:00Z",
  "source": {
    "topic": "analise.resultados-classificados",
    "partition": 0,
    "offset": 42
  },
  "originalPayload": "{...conteúdo exato da mensagem recebida...}"
}
```

- **Payload original (`originalPayload`):** incluído opcionalmente (`@JsonInclude(NON_NULL)`) em todos os ramos de rejeição (envelope danificado, sequência inválida, contrato inválido, prazo expirado e falha técnica), preservando a representação recebida sem truncagem (tópicos `analise.estado` e `analise.rejeitados` configurados com `KAFKA_EVENTO_MAX_BYTES = 64 MiB` e compressão `gzip`).

- **Chave Kafka:** `analysisId` quando legível; `errorId` quando o envelope estiver danificado.
- **Publicador recuperável:** `PublicadorRejeitados` lê `ocorrencias_pendentes` com `estado_publicacao = 'PENDENTE'`, publica em `analise.rejeitados` (`synchronous=true`) e só marca `PUBLICADA` após confirmação. Em runtime, `RotaPublicacaoRejeitados.criarParaKafkaComTimer(brokers, repo)` ativa automaticamente a rota periódica `timer:outbox-rejeitados` (`ROUTE_ID_TIMER`) para retomar e publicar pendentes no arranque e em cada ciclo.
- **Confirmação manual em `COMP06`:** `RotaPersistenciaComp06` usa `autoCommitEnable=false&allowManualCommit=true&breakOnFirstError=true`, exigindo conclusão prévia de B4 (`A persistir` / `ultima_sequencia >= 5`). Se receber `FORA_DE_ORDEM_AGUARDAR` (T06), lança exceção sem confirmar o offset Kafka para permitir reentrega controlada; nos restantes casos só confirma o offset após commit da transação em PostgreSQL.
- **Consumidor de diagnóstico:** `ConsumidorDiagnosticoRejeitados` grava em `diagnostico_rejeitados` com idempotência por `errorId`.
