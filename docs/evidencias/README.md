# Evidências de Integração — InterLink Minho (M3)

> Coordenação: Bernardo (`COMP06` — Tarefa 33)  
> Referência: Secção 4.8 de `docs/referencias/InterLink_Minho_M3_Desafios_1_a_5.docx` e [`docs/plano.md`](../plano.md)

## Metadados da Execução Atual (Ambiente Docker Isolado `compose.test.yaml` — `2026-12-16`)

- **Data / Hora (UTC):** `2026-12-16`
- **Branch / Base de código:** `main` (sobre `780ec71`, com desacoplamento `ControloFiltroKafka`, `analise.estado`, `consumos_b1`–`consumos_b4` e `compose.auditoria.yaml`)
- **Versão do contrato (`schemaVersion`):** `1.0`
- **Versão da oferta (`ofertaVersion`):** `TUB-2026-v1` (`dados/amostra.json`, `exemplos/186-16/`) e `TUB-2026-v1-amostra-20261019` (`dados/amostra_2026-10-19.json`)
- **Versão dos critérios (`criteriosVersion`):** `1.0` (`dados/criterios.json`, `CRITERIOS-1.0`)
- **Captura Realtime (Incremento 2):** `dados/realtime/trip_updates (2).pb` (`header.timestamp = 2026-10-19T16:27:08Z`, `17:27:08` WEST, `REPRODUCAO_CAPTURA_REAL_2026-10-19`)
- **Infraestrutura verificada:** `compose.test.yaml` isolado (`postgres:17` `interlink_test` em `localhost:5433`, `apache/kafka:3.9.1` em `localhost:9094` com os 7 tópicos `analise.*` × 3 partições + 2 tópicos de auditoria; produção em `compose.yaml` intocada via `ProtecaoBaseDados`)
- **Resultado da regressão Maven (`compose.test.yaml`, JDK 21):** **182 testes executados (181 ativos a passar, 0 falhas, 0 erros, 1 ignorado — `EnsaioRnfTest#cargaSustentada`, executável via `compose.rnf.yaml`)**

---

## Incremento 1 — Cenários `T01–T08` e Recuperação

| Cenário | Descrição | Resultado Esperado | Resultado Observado | Estado |
|---|---|---|---|---|
| **T01** | Fluxo completo `COMP01 → B1 → B2 → B3 → B4 → COMP06` sobre Kafka 3.9.1 e PostgreSQL 17 | Estado `Concluída` (`ultima_sequencia = 5`), 1 resultado em `resultados_analise`, direta às `08:28:12`, via `275` às `08:46:00` (`900 s`, `VIAVEL`, `esperaProlongada=false`) | Confirmado em `IntegracaoPipelineCompletaB3B4Test` (memória + Kafka/Postgres) e `IntegracaoPostgresKafkaTest` | **Passou** |
| **T02** | Reentrega de `MSG02` (mesmo `messageId`) em `B2` | Reconhecida como duplicada sem efeitos adicionais nem republicação | Confirmado em `RotaPesquisaB2Test` e `ContratoEstadoPipelineTest` | **Passou** |
| **T03** | Reentrega de `MSG05` após conclusão (mesmo depois de `deadlineAt`) | 1 único resultado em `resultados_analise`; estado `Concluída` preservado; 0 rejeições | Confirmado em PostgreSQL 17 (`IntegracaoPostgresKafkaTest`) e `PersistenciaComp06Test` | **Passou** |
| **T04** | Atraso dentro do prazo global (`agora <= deadlineAt`) | Análise prossegue normalmente | Confirmado em `ContratoEstadoPipelineTest` | **Passou** |
| **T05** | Prazo global ultrapassado com análise em `A persistir` | Estado `Expirada`, `0` resultados em `resultados_analise`, ocorrência `PRAZO_EXPIRADO` pendente em `ocorrencias_pendentes` e publicada em `analise.rejeitados` | Confirmado em PostgreSQL 17 + Kafka 3.9.1 (`IntegracaoPostgresKafkaTest`) e `PersistenciaComp06Test` | **Passou** |
| **Recuperação (Outbox `timer:`)** | Interrupção após gravar expiração e antes de publicar; reinício da aplicação com `RotaPublicacaoRejeitados.criarParaKafkaComTimer(...)` e reentrega no consumidor de diagnóstico | Ocorrência pendente acaba publicada automaticamente em `analise.rejeitados` (chave `analysisId`, ou `errorId` se envelope danificado) e `diagnostico_rejeitados` mantém 1 único registo por `errorId` | Confirmado em PostgreSQL 17 + Kafka 3.9.1 (`IntegracaoPostgresKafkaTest`) e `RejeitadosOutboxEDiagnosticoTest` (incluindo falha transitória) | **Passou** |
| **T06** | Mensagem fora de ordem / sequência inválida (incluindo `MSG05` recebida após `B3` com `seq=4` antes de `B4`) | Guarda `< 5` devolve `FORA_DE_ORDEM_AGUARDAR`; `RotaPersistenciaComp06` não faz `KafkaManualCommit` e conclui na reentrega após `B4` (`seq=5`); sequência impossível vai para `analise.rejeitados` | Confirmado em PostgreSQL 17 (`IntegracaoPostgresKafkaTest`), `PersistenciaComp06Test` (com `KafkaManualCommit` simulado) e `ContratoEstadoPipelineTest` | **Passou** |
| **T07** | Análises simultâneas independentes | Processamento isolado por `analysisId` com bloqueio `SELECT ... FOR UPDATE` no PostgreSQL | Confirmado em `ContratoEstadoPipelineTest` e `RepositorioPipelinePostgres` | **Passou** |
| **T08** | Falha definitiva numa nova análise | Nova análise fica `Falhada`; resultados anteriores permanecem intactos | Confirmado em PostgreSQL 17 (`IntegracaoPostgresKafkaTest`) e `RotasCamelB3B4Test` | **Passou** |

---

## Incremento 2 — Reavaliação com GTFS Realtime (`2026-10-19`, `RT01–RT03`)

| Cenário | Par de Viagens / Condição | Resultado Esperado | Resultado Observado em PostgreSQL 17 | Estado |
|---|---|---|---|---|
| **RT01** | `19_79 → 87_534` na paragem `275` (`17:29:18`/`17:37:50` planeado vs `17:30:09`/`17:40:13` previsto na captura `2026-10-19T16:27:08Z`) | Guarda horários planeados e previstos, intervalos (`+512 s` e `+604 s`), ambas classificações (`VIAVEL`/`VIAVEL`) sob `criteriosVersion=1.0`, instante da captura e `dadosOperacionaisSuficientes=true` | Persistido em `resultados_realtime` e reproduzido campo a campo (`IntegracaoPostgresKafkaTest` e `PersistenciaRealtimeComp06Test`) | **Passou** |
| **RT02** | `19_79 → 87_534` sem previsão de partida (`null`) e `24_172 → 87_534` com correspondência ambígua | Preserva classificação planeada (`VIAVEL`), mantém `horaPartidaPrevista=null`, `tempoPrevistoSeg=null`, `classificacaoPrevista=null`, `dadosOperacionaisSuficientes=false` e motivos explícitos | Persistido em `resultados_realtime` e reproduzido sem mascarar planeado como previsão (`IntegracaoPostgresKafkaTest` e `PersistenciaRealtimeComp06Test`) | **Passou** |
| **RT03** | `85_27 → 90_260` na paragem `275` (par de outubro de B2 `12 → 15`: `+207 s` planeado vs **`-833 s`** previsto) | Guarda intervalo negativo (`-833`), classifica como `INVIAVEL` explicando perda de ligação e preserva comparação completa | Persistido em `resultados_realtime` com `tempo_previsto_seg = -833`, `classificacao_prevista = 'INVIAVEL'` e reprodutibilidade integral (`IntegracaoPostgresKafkaTest` e `IntegracaoPipelineCompletaB3B4Test`) | **Passou** |

---

## Evidências por Componente e Próximo Passo de Grupo (Tarefa 33)

- `B1` (Pedro): [`docs/evidencias/b1/`](b1/)
- `B2` (Miguel): [`docs/evidencias/b2/README.md`](b2/README.md)
- `B3/B4` (Hugo): [`docs/evidencias/b3-b4/README.md`](b3-b4/README.md)
- **Matriz de Evidência M3 (Reactive Manifesto + Recombinação):** [`docs/evidencias/matriz-evidencia-m3.md`](matriz-evidencia-m3.md)
