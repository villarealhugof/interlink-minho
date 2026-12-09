# Evidências de Integração — InterLink Minho (M3)

> Coordenação: Bernardo (`COMP06` — Tarefa 30)  
> Guião de referência: [`docs/integracao.md`](../integracao.md) e Secção 4.8 de `docs/referencias/InterLink_Minho_M3_Desafios_1_a_5.docx`

## Metadados da Execução Atual (Fase de Integração `COMP06` + `B3`/`B4` + `Realtime`)

- **Data / Hora (UTC):** `2026-12-09`
- **Branch / Base de código:** `feat/persistencia-comp06` (base `main` no commit `9781ded`)
- **Versão do contrato (`schemaVersion`):** `1.0`
- **Versão da oferta (`ofertaVersion`):** `TUB-2026-v1` (`dados/map/`, `exemplos/186-16/`)
- **Versão dos critérios (`criteriosVersion`):** `1.0` (`dados/criterios.json`, `CRITERIOS-1.0`)
- **Captura Realtime (Incremento 2):** `dados/realtime/trip_updates (2).pb` (`header.timestamp = 2026-10-19T16:27:08Z`, `17:27:08` WEST, `REPRODUCAO_CAPTURA_REAL_2026-10-19`)
- **Infraestrutura verificada:** Docker Compose (`postgres:17` em `localhost:5432`, `apache/kafka:3.9.1` em `localhost:9092` com os 6 tópicos `analise.*`)
- **Resultado da suite Maven (`mvn test`, JDK 21):** **86 testes executados, 0 falhas, 0 erros, 0 ignorados**

---

## Incremento 1 — Cenários `T01–T08` e Recuperação (`docs/integracao.md`)

| Cenário | Descrição | Resultado Esperado | Resultado Observado | Estado |
|---|---|---|---|---|
| **T01 (parcial B3→B4→COMP06 via Kafka + Postgres)** | Fluxo `MSG03 → RotaAvaliacaoB3 → analise.transbordos-avaliados → RotaClassificacaoB4 → analise.resultados-classificados → RotaPersistenciaComp06 → PostgreSQL` | Estado `Concluída`, 1 resultado em `resultados_analise`, direta às `08:28:12`, via `275` às `08:46:00` (`900 s`, `VIAVEL`, `esperaProlongada=false`) | Confirmado em `IntegracaoPostgresKafkaTest.fluxoRealCamelKafkaB3B4Comp06Postgres` e `ContratoEstadoPipelineTest.fluxoNominalPercorreEstadosOficiais` | **Passou (B3→B4→COMP06)** · *Aguarda B1/B2 para ponta-a-ponta completo* |
| **T02** | Reentrega de `MSG02` (mesmo `messageId`) em `B2` | Reconhecida como duplicada sem efeitos adicionais | Validado no contrato comum (`ContratoEstadoPipelineTest.t02ReentregaMsg02IgnoradaPorIdempotencia`) | **Passou (contrato)** · *Revalidar após entrega de B2* |
| **T03** | Reentrega de `MSG05` após conclusão (mesmo depois de `deadlineAt`) | 1 único resultado em `resultados_analise`; estado `Concluída` preservado; 0 rejeições | Confirmado em PostgreSQL 17 (`IntegracaoPostgresKafkaTest.postgresNominalDuplicacaoEIsolamento`) e em `PersistenciaComp06Test` | **Passou** |
| **T04** | Atraso dentro do prazo global (`agora <= deadlineAt`) | Análise prossegue normalmente | Confirmado em `ContratoEstadoPipelineTest.t04AtrasoDentroPrazoET05ExpiracaoEmFiltroIntermedio` | **Passou (contrato)** · *Revalidar ponta-a-ponta após B1/B2* |
| **T05** | Prazo global ultrapassado com análise em `A persistir` | Estado `Expirada`, `0` resultados em `resultados_analise`, ocorrência `PRAZO_EXPIRADO` pendente em `ocorrencias_pendentes` e publicada em `analise.rejeitados` | Confirmado em PostgreSQL 17 + Kafka 3.9.1 (`IntegracaoPostgresKafkaTest.postgresEKafkaExpiracaoRecuperacaoEDiagnostico`) e `PersistenciaComp06Test` | **Passou** |
| **Recuperação (Outbox)** | Interrupção após gravar expiração e antes de publicar; reinício da aplicação e reentrega no consumidor de diagnóstico | Ocorrência pendente acaba publicada em `analise.rejeitados` (chave `analysisId`) e `diagnostico_rejeitados` mantém 1 único registo por `errorId` | Confirmado em PostgreSQL 17 + Kafka 3.9.1 (`IntegracaoPostgresKafkaTest.postgresEKafkaExpiracaoRecuperacaoEDiagnostico`) e `RejeitadosOutboxEDiagnosticoTest` | **Passou** |
| **T06** | Mensagem fora de ordem / sequência inválida | Aguarda dependência dentro do prazo (`FORA_DE_ORDEM_AGUARDAR`); sequência impossível vai para `analise.rejeitados` | Confirmado em `ContratoEstadoPipelineTest.t06MensagemForaDeOrdemESequenciaInvalida` | **Passou (contrato)** · *Revalidar ponta-a-ponta após B1/B2* |
| **T07** | Análises simultâneas independentes | Processamento isolado por `analysisId` | Confirmado em `ContratoEstadoPipelineTest.t07ET08IsolamentoEntreAnalisesEFalhaPreservaAnteriores` e bloqueio `SELECT ... FOR UPDATE` por `analysis_id` no PostgreSQL | **Passou (contrato)** · *Revalidar ponta-a-ponta após B1/B2* |
| **T08** | Falha definitiva numa nova análise | Nova análise fica `Falhada`; resultados anteriores permanecem intactos | Confirmado em PostgreSQL 17 (`IntegracaoPostgresKafkaTest.postgresNominalDuplicacaoEIsolamento`) | **Passou** |

---

## Incremento 2 — Reavaliação com GTFS Realtime (`2026-10-19`, `RT01–RT03`)

| Cenário | Par de Viagens / Condição | Resultado Esperado | Resultado Observado em PostgreSQL 17 | Estado |
|---|---|---|---|---|
| **RT01** | `19_79 → 87_534` na paragem `275` (`17:29:18`/`17:37:50` planeado vs `17:30:09`/`17:40:13` previsto na captura `2026-10-19T16:27:08Z`) | Guarda horários planeados e previstos, intervalos (`+512 s` e `+604 s`), ambas classificações (`VIAVEL`/`VIAVEL`) sob `criteriosVersion=1.0`, instante da captura e `dadosOperacionaisSuficientes=true` | Persistido em `resultados_realtime` e reproduzido campo a campo com igualdade exata (`IntegracaoPostgresKafkaTest.postgresPersistenciaRealtimeIncremento2` e `PersistenciaRealtimeComp06Test`) | **Passou** |
| **RT02** | `19_79 → 87_534` sem previsão de partida (`null`) e `24_172 → 87_534` com correspondência ambígua | Preserva classificação planeada (`VIAVEL`), mantém `horaPartidaPrevista=null`, `tempoPrevistoSeg=null`, `classificacaoPrevista=null`, `dadosOperacionaisSuficientes=false` e motivos explícitos | Persistido em `resultados_realtime` e reproduzido sem mascarar horários planeados como previsão (`IntegracaoPostgresKafkaTest` e `PersistenciaRealtimeComp06Test`) | **Passou** |
| **RT03** | `85_27 → 90_260` na paragem `275` (`17:35:42`/`17:39:09` planeado `+207 s` vs `18:00:26`/`17:46:33` previsto `-833 s`) | Guarda intervalo negativo (`-833`), classifica como `INVIAVEL` explicando perda de ligação e preserva comparação completa | Persistido em `resultados_realtime` com `tempo_previsto_seg = -833`, `classificacao_prevista = 'INVIAVEL'` e reprodutibilidade integral confirmada | **Passou** |

---

## Próximos Passos para Fechar a Demonstração Integrada de Grupo (Tarefa 30)

1. **Pedro (B1 / COMP02 + COMP07):** entregar `COMP02` e validar a cobertura de calendário de `2026-10-19`.
2. **Miguel (B2 / COMP03):** entregar `COMP03` e confirmar o par de outubro entregue a B3/B4.
3. **Simão, Pedro, Miguel e Hugo:** ligar o contrato comum (`ContratoEstadoPipeline`, documentado em [`docs/contrato-persistencia.md`](../contrato-persistencia.md)) nas respetivas rotas.
4. **Grupo (coordenação Bernardo):** repetir `T01–T08` e `RT01–RT03` a partir de ambiente Docker limpo (`docker compose down -v && docker compose up -d`) e atualizar esta tabela com os `analysisId` finais da demonstração ponta-a-ponta.
