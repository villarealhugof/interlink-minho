# Evidências de Implementação e Integração — COMP04/B3 e COMP05/B4

Responsável: Hugo Real — Grupo 07  
Data de validação: `2026-12-13`

## 1. Âmbito Validado (Tarefas 19 a 25)

1. **Dados de suporte versionados (`COMP08` e `COMP09` — Tarefa 19):**
   - `dados/geografia_pedonal.json`: 22 percursos pedonais reais pré-calculados via OpenStreetMap (`OSM-OSRM-foot`, velocidade média conservadora `1,2 m/s`) em torno da paragem `275` (Carmo / Mercado) e `0 s` na mesma paragem.
   - `dados/criterios.json`: versão `1.0` (`CRITERIOS-1.0`) com `tempoMinimoSeg = 120`, `limiarEsperaProlongadaSeg = 1200` e `velocidadePedonalMps = 1.2`.
2. **Filtros independentes `COMP04/B3` e `COMP05/B4` (Tarefas 20, 21 e 22):**
   - `AvaliadorTransbordosB3` (`MSG03 → MSG04`) e `ClassificadorTransbordosB4` (`MSG04 → MSG05`) validados com correspondência integral face a `exemplos/186-16/MSG04.json` e `MSG05.json` (`900 s` disponíveis, mínimo `120 s`, `VIAVEL`, `esperaProlongada = false`), lacunas pedonais (`NAO_AVALIAVEL`), `INVIAVEL`, `RB04` (`esperaProlongada = true`), percursos OSM reais entre paragens distintas (`275 → 1557`, `99 s`) e horários GTFS ≥ `24:00:00`.
3. **Rotas Apache Camel distintas e integração com `ContratoEstadoPipeline` e `COMP06` (Tarefa 23):**
   - `RotaAvaliacaoB3` (`analise.alternativas-candidatas → analise.transbordos-avaliados`, chave `analysisId`, estado `Em processamento`, `ultima_sequencia = 4`).
   - `RotaClassificacaoB4` (`analise.transbordos-avaliados → analise.resultados-classificados`, chave `analysisId`, estado `A persistir`, `ultima_sequencia = 5`).
   - Integradas com `ContratoEstadoPipeline` (idempotência `T02` sem republicar, expiração `T05` com `PRAZO_EXPIRADO` em outbox, ordem de etapas `T06`, envelopes danificados/falhas `T08` e confirmação manual de offset Kafka após publicação).
   - Receção e persistência final da `MSG05` confirmadas em `COMP06` (`RotaPersistenciaComp06` + PostgreSQL 17, estado `Concluída`).
4. **Extensão GTFS Realtime (`RF14` e `RF15`) com os pares de outubro de `B2` e persistência em `COMP06` (Tarefas 24 e 25):**
   - Ligação direta à saída `MSG03` de `PesquisadorAlternativasB2` sobre `dados/amostra_2026-10-19.json` (`TUB-2026-v1-amostra-20261019`) cruzada com `dados/realtime/trip_updates (2).pb` (`2026-10-19T16:27:08Z`, `REPRODUCAO_CAPTURA_REAL_2026-10-19`) e persistida em `PersistenciaRealtimeComp06` (`resultados_realtime`).

---

## 2. Cenários Realtime Validados (`2026-10-19`)

| Cenário | Ligação / Par de Viagens | Planeado | Previsto (`16:27:08Z`) | Classificações (`criteriosVersion=1.0`) | Confirmação `COMP06` |
|---|---|---|---|---|---|
| **RT01** (par entregue por B2: `1423 → 1829`) | `19_79 → 87_534` na paragem `275` | `17:29:18 → 17:37:50` (`+512 s`) | `17:30:09 → 17:40:13` (`+604 s`) | `VIAVEL` → `VIAVEL` (`esperaProlongada=false`) | Persistido e reproduzido integralmente |
| **RT02a** (previsão em falta) | `19_79 → 87_534` na paragem `275` (`partida=null`) | `17:29:18 → 17:37:50` (`+512 s`) | `horaPartidaPrevista=null`, `tempoPrevistoSeg=null` | Planeada `VIAVEL` preservada; prevista `null` (`PREVISAO_PARTIDA_EM_FALTA`) | Persistido sem mascarar planeado como previsão |
| **RT02b** (divergência na captura `.pb`) | `24_172 → 87_534` na paragem `275` | `17:29:24 → 17:37:50` (`+506 s`) | `tempoPrevistoSeg=null` | Planeada `VIAVEL` preservada; prevista `null` (`CORRESPONDENCIA_OFERTA_AMBIGUA`) | Persistido e reproduzido integralmente |
| **RT03a** (intervalo positivo insuficiente) | `95_32 → 40_130` na paragem `275` | `17:22:50 → 17:43:27` (`+1237 s`) | `17:37:11 → 17:38:39` (`+88 s` < `120 s`) | `VIAVEL` (`esperaProlongada=true`) → `INVIAVEL` | Validado em `ReavaliacaoRealtimeTest` |
| **RT03b** (par entregue por B2: `12 → 15`, intervalo negativo) | `85_27 → 90_260` na paragem `275` | `17:35:42 → 17:39:09` (`+207 s`) | `18:00:26 → 17:46:33` (`-833 s`) | `VIAVEL` → `INVIAVEL` (explica perda de ligação) | Persistido em PostgreSQL 17 com `-833 s` e reproduzido integralmente |

---

## 3. Suites de Testes e Ficheiros de Evidência

| Suite | Testes | Descrição |
|---|---:|---|
| `AvaliacaoEClassificacaoTest` | 7 | Regras de negócio `RB02`–`RB05`, anexos `MSG03–MSG05`, lacunas pedonais, OSM Braga (`275 → 1557`) e horários > 24 h |
| `RotasCamelB3B4Test` | 5 | Rotas Camel autónomas e integradas com `ContratoEstadoPipeline` (`T01`, `T02`, `T05`, `T06`, `T08`) |
| `ReavaliacaoRealtimeTest` | 8 | Cenários `RT01`–`RT03` unitários + integração direta `B1 → B2 → B3 → B4 → COMP06` sobre a captura `.pb` de `2026-10-19` |
| `IntegracaoPipelineCompletaB3B4Test` | 2 | Pipeline completa `COMP01 → B1 → B2 → B3 → B4 → COMP06` em memória e sobre **Apache Kafka 3.9.1 + PostgreSQL 17** |

Evidências geradas nesta pasta:
- `01_testes_b3_b4_e_realtime.txt` — execução das suites `AvaliacaoEClassificacaoTest`, `RotasCamelB3B4Test`, `ReavaliacaoRealtimeTest` e `IntegracaoPipelineCompletaB3B4Test` com Kafka 3.9.1 e PostgreSQL 17 ativos.
- `02_regressao_completa_postgres_kafka.txt` — regressão global no marco intermédio de `B3`/`B4` (129 testes ativos, 0 falhas). Para a regressão global final do projeto (**182 testes**, 181 a passar, 0 falhas, 0 erros, 1 ignorado), ver [`docs/evidencias/matriz-evidencia-m3.md`](../matriz-evidencia-m3.md).
