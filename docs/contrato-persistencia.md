# Contrato Comum de Persistência, Estados, Idempotência e Rejeitados

> Responsável: Bernardo (`COMP06` — Tarefas 26 a 29)  
> Esquema SQL: `src/main/resources/db/schema.sql`  
> Pacotes Java: `pt.interlink.persistencia` e `pt.interlink.rejeitados`

Este documento descreve o esquema PostgreSQL e a interface Java comum (`ContratoEstadoPipeline`) disponibilizados aos responsáveis por `COMP01` e pelos filtros `B1–B4` (`COMP02` a `COMP05`), sem alterar código dos restantes componentes.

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
| `analises` | `PK (analysis_id)` | Estado global (`Pendente`, `Em processamento`, `A persistir`, `Concluída`, `Falhada`, `Expirada`), última etapa concluída, versões e `deadline_at`. | Execução + 30 dias após estado terminal |
| `consumos_mensagens` | `PK (component_id, message_id)` e `UNIQUE (analysis_id, component_id)` | Idempotência por componente e `messageId`, evitando efeitos duplicados por análise/etapa (T02/T03). | Execução + 30 dias após fecho |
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

Antes de executar a lógica do filtro:

```java
OrigemMensagem origem = new OrigemMensagem(topicoEntrada, particao, offset);
ResultadoValidacaoEtapa validacao = repo.verificarEntradaEtapa(
        EtapaPipeline.COMP04_B3, // ou COMP02_B1, COMP03_B2, COMP05_B4
        envelopeEntrada,
        origem,
        Instant.now()
);

if (!validacao.deveProcessar()) {
    // DUPLICADA_IGNORAR / TERMINAL_IGNORAR -> confirmar offset sem repetir efeitos (T02)
    // FORA_DE_ORDEM_AGUARDAR -> aguardar dependência até deadlineAt (T06)
    // EXPIRADA_REJEITAR -> análise marcada como Expirada + PRAZO_EXPIRADO já em ocorrencias_pendentes
    // SEQUENCIA_INVALIDA_REJEITAR -> ocorrência SEQUENCIA_INVALIDA já em ocorrencias_pendentes
    return;
}

// ... executar transformação do filtro e publicar mensagem seguinte ...

repo.registarConclusaoEtapa(
        EtapaPipeline.COMP04_B3,
        envelopeEntrada.analysisId(),
        envelopeEntrada.messageId(),
        Instant.now()
);
```

- `B1`, `B2` e `B3` atualizam o estado para `Em processamento`.
- `B4` (`COMP05`) atualiza o estado para `A persistir`, preparando a entrega da `MSG05` a `COMP06`.

### 3.3. Tratamento de Expiração e Falha Definitiva (`analise.rejeitados`)

- **Prazo ultrapassado (`agora > deadlineAt`):** o próprio `verificarEntradaEtapa` (em B1–B4) ou `processarMsg05Transacional` (em COMP06) atualiza a análise para `Expirada` e grava a ocorrência `PRAZO_EXPIRADO` em `ocorrencias_pendentes` **na mesma transação**.
- **Envelope danificado:** chamar `repo.registarEnvelopeDanificado(componentId, motivo, origem, Instant.now())` — guarda ocorrência com `analysisId = null`, `messageId = null`, `deadlineAt = null` e `chaveKafka = errorId`.
- **Falha definitiva:** chamar `repo.registarFalhaDefinitiva(...)` com `marcarAnaliseFalhada = true` apenas quando a ocorrência impede definitivamente a continuação daquela análise (sem afetar outras análises — cenário T08).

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
  }
}
```

- **Chave Kafka:** `analysisId` quando legível; `errorId` quando o envelope estiver danificado.
- **Publicador recuperável:** `PublicadorRejeitados` lê `ocorrencias_pendentes` com `estado_publicacao = 'PENDENTE'`, publica em `analise.rejeitados` (`synchronous=true`) e só marca `PUBLICADA` após confirmação. Em runtime, `RotaPublicacaoRejeitados.criarParaKafkaComTimer(brokers, repo)` ativa automaticamente a rota periódica `timer:outbox-rejeitados` (`ROUTE_ID_TIMER`) para retomar e publicar pendentes no arranque e em cada ciclo.
- **Confirmação manual em `COMP06`:** `RotaPersistenciaComp06` usa `autoCommitEnable=false&allowManualCommit=true&breakOnFirstError=true`, exigindo conclusão prévia de B4 (`A persistir` / `ultima_sequencia >= 5`). Se receber `FORA_DE_ORDEM_AGUARDAR` (T06), lança exceção sem confirmar o offset Kafka para permitir reentrega controlada; nos restantes casos só confirma o offset após commit da transação em PostgreSQL.
- **Consumidor de diagnóstico:** `ConsumidorDiagnosticoRejeitados` grava em `diagnostico_rejeitados` com idempotência por `errorId`.
