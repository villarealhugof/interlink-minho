# Matriz de Evidência M3 — Princípios do Reactive Manifesto e Recombinação (Secção 7)

> **Data da medição:** `2026-12-16`  
> **Ambiente:** Docker Compose (`compose.yaml`) — Java 21, Apache Camel 4.10.2, Apache Kafka 3.9.1 (KRaft, 7 tópicos `analise.*` com 3 partições cada, incluindo `analise.estado`), PostgreSQL 17 (HikariCP 6.2.1, tabelas privadas `consumos_b1`–`consumos_b4` por filtro e dono único `COMP06` no estado global/resultados), `b3` escalado para 3 réplicas (`interlink-comp04-b3`).  
> **Caso de teste:** `186 → 16`, `2026-06-15`, `08:00:00–09:00:00`, `maxTransbordos=1` (74 alternativas por análise, incluindo 28 com transbordo pedonal).

---

## 1. Matriz de Evidência Medida

| Princípio | RNF / Propriedade | Teste executado | Resultado medido | Evidência |
|---|---|---|---|---|
| **Responsividade** | Prazo global `PRAZO_SEGUNDOS = 60 s` por análise | Submissão nominal e rajada de 24 análises sobre `COMP01 → B1 → B2 → B3 (×3) → B4 → COMP06` | Processamento interno por etapa: **424 ms** (`B1 170 ms` + `B2 92 ms` + `B3 67 ms` + `B4 57 ms` + `COMP06 38 ms`). Rajada de 24 análises: **p50 = 2,95 s**, **p95 = 4,43 s**, **máx. = 4,74 s** (`24/24 Concluída`, cumpre `< 60 s`). | Trace de correlação na Secção 2; logs `docker compose logs` |
| **Elasticidade** | Distribuição horizontal de carga entre réplicas no mesmo *consumer group* com `>= 3` partições | Rajada idêntica de **24 análises** com **1 réplica** vs. **3 réplicas** de `b3` no grupo `interlink-comp04-b3` sobre `analise.alternativas-candidatas` (`3 partições`) | **1 réplica:** `24/24 Concluída` em **7 698 ms** (`3,12 análises/s`).<br>**3 réplicas:** `24/24 Concluída` em **5 887 ms** (`4,08 análises/s`, **−23,5% no tempo total**). Distribuição equilibrada entre as 3 réplicas e 3 partições: `06aff29732f8 (p0)=15`, `7c823b56aad8 (p1)=15`, `17d5945c16d4 (p2)=14`. | Output de `kafka-topics.sh --describe` e contagem por réplica/partição na Secção 3 |
| **Resiliência (falha parcial)** | Continuidade sem perda de mensagens perante queda de uma réplica | Paragem abrupta de 1 réplica (`docker stop interlink-minho-b3-2`) seguida da submissão de 6 análises simultâneas | Rebalanceamento automático do grupo Kafka para as 2 réplicas sobreviventes (`b3-1` e `b3-3`); **6/6 `Concluída` em 48,9 s** (dentro do prazo global de 60 s), **0 mensagens perdidas**. | Comando e resultado na Secção 4.1 |
| **Resiliência (paragem total > SLA)** | Isolamento a montante e rejeição explícita sem perda silenciosa após expiração | Paragem total de todas as réplicas de `b3` (`docker compose stop b3`), submissão de 3 análises e retoma após > 60 s | Durante a paragem, `COMP01`, `B1` e `B2` prosseguiram sem erro e colocaram as 3 mensagens em fila no Kafka (`Em processamento`, `seq=3`). Após retoma fora do prazo (`> 60 s`), **3/3 transitaram para `EXPIRADA`** com emissão de `PRAZO_EXPIRADO` em `analise.rejeitados` (0 perda silenciosa; SLA respeitado). | Resultado e IDs na Secção 4.2 |
| **Orientação a Mensagens** | Desacoplamento assíncrono via tópicos Kafka com ordenação por chave `analysisId` e autonomia total de persistência entre filtros | Rastreamento completo por `analysisId`/`messageId` através dos 6 serviços independentes, projeção de estado via `analise.estado` e isolamento de `consumos_b1`–`consumos_b4` | Todas as etapas de `78b94d49-7bbf-4fd3-9d9f-6cef69260a6c` circularam na **mesma partição (`particao=0`)** com `analysisId`, `messageId` e `replica` em todos os serviços (incluindo `[COMP06]` e `[COMP06-ESTADO]`). Autonomia validada em `ControloFiltroKafkaTest` (`4/4` a verde). | Excerto real de logs na Secção 2; `ControloFiltroKafkaTest` |
| **Pipes and Filters (Propriedade 5)** | Recombinação do pipeline: inserir um novo filtro sem alterar os restantes | Inserção do filtro autónomo `RotaAuditoriaRecombinacao` (`command: ["auditoria"]`) entre `B3` e `B4` via `compose.auditoria.yaml` (criação de `analise.transbordos-para-auditoria`, 3 partições) | **0 linhas alteradas** em `RotaAvaliacaoB3`, `RotaClassificacaoB4` ou nos restantes filtros. Validado sobre **Kafka real com 2 tópicos** em `EntregaAuditoriaTest` (`3/3`) e em memória em `RotaAuditoriaRecombinacaoTest` (`8/8`). | `compose.auditoria.yaml` e testes na Secção 5 |

---

## 2. Evidência de Correlação de Ponta a Ponta (Secção 6.6)

Trace real obtido sobre a arquitetura desacoplada (`analise.estado` + `consumos_b1`–`consumos_b4`) via `docker compose logs web b1 b2 b3 b4 persistencia | Select-String 78b94d49-7bbf-4fd3-9d9f-6cef69260a6c` (concluída em `2 918 ms`, 74 alternativas):

```text
web-1          | [COMP01] replica=eb9f435e828f analysisId=78b94d49-7bbf-4fd3-9d9f-6cef69260a6c messageId=ac80e69f-11c1-4ffc-a115-1865dc81bbe9 oferta=TUB-2026-v1 evento=MSG01_PUBLICADA
b1-1           | [COMP02] replica=bda1e56d6437 analysisId=78b94d49-7bbf-4fd3-9d9f-6cef69260a6c messageId=ac80e69f-11c1-4ffc-a115-1865dc81bbe9 particao=0 duracaoMs=420 evento=MSG02_PUBLICADA
b2-1           | [COMP03] replica=7b28a44dbb8f analysisId=78b94d49-7bbf-4fd3-9d9f-6cef69260a6c messageId=e4f54fe2-c871-4917-8e90-c8ae2a79d9fd particao=0 duracaoMs=805 evento=MSG03_PUBLICADA
b3-2           | [COMP04] replica=88369d667a20 analysisId=78b94d49-7bbf-4fd3-9d9f-6cef69260a6c messageId=3394a8d2-efa1-4334-a1e1-b13a156d0d96 particao=0 duracaoMs=723 evento=MSG04_PUBLICADA
b4-1           | [COMP05] replica=36a3445ac981 analysisId=78b94d49-7bbf-4fd3-9d9f-6cef69260a6c messageId=8bae71f8-7c1c-4b27-a723-ea345011515a particao=0 duracaoMs=694 evento=MSG05_PUBLICADA
persistencia-1 | [COMP06-ESTADO] replica=8de96eef2671 analysisId=78b94d49-7bbf-4fd3-9d9f-6cef69260a6c messageId=ac80e69f-11c1-4ffc-a115-1865dc81bbe9 etapa=COMP02 tipo=PROGRESSO
persistencia-1 | [COMP06-ESTADO] replica=8de96eef2671 analysisId=78b94d49-7bbf-4fd3-9d9f-6cef69260a6c messageId=e4f54fe2-c871-4917-8e90-c8ae2a79d9fd etapa=COMP03 tipo=PROGRESSO
persistencia-1 | [COMP06-ESTADO] replica=8de96eef2671 analysisId=78b94d49-7bbf-4fd3-9d9f-6cef69260a6c messageId=3394a8d2-efa1-4334-a1e1-b13a156d0d96 etapa=COMP04 tipo=PROGRESSO
persistencia-1 | [COMP06-ESTADO] replica=8de96eef2671 analysisId=78b94d49-7bbf-4fd3-9d9f-6cef69260a6c messageId=8bae71f8-7c1c-4b27-a723-ea345011515a etapa=COMP05 tipo=PROGRESSO
persistencia-1 | [COMP06] replica=8de96eef2671 analysisId=78b94d49-7bbf-4fd3-9d9f-6cef69260a6c messageId=5e1fdde3-ca42-4309-8948-7178523a90e4 decisao=CONCLUIDA_PERSISTIDA particao=0 offset=56 duracaoMs=68
```

*(Nota: os `424 ms` da Secção 1 correspondem à soma de processamento interno das etapas em estado aquecido; o trace individual acima (`2 918 ms` ponta a ponta) foi capturado imediatamente após o arranque a frio dos contentores e inclui warm-up JVM/Kafka, transporte entre tópicos, projeção assíncrona em `analise.estado` e polling HTTP.)*

---

## 3. Evidência de Partições Kafka e Elasticidade (Secção 6.3 e 7)

### Verificação das partições do tópico

```bash
docker exec interlink-minho-kafka-1 /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server kafka:29092 --describe --topic analise.alternativas-candidatas
```

```text
Topic: analise.alternativas-candidatas  PartitionCount: 3  ReplicationFactor: 1  Configs: max.message.bytes=10485760
  Partition: 0  Leader: 1  Replicas: 1  Isr: 1
  Partition: 1  Leader: 1  Replicas: 1  Isr: 1
  Partition: 2  Leader: 1  Replicas: 1  Isr: 1
```

### Comparação de carga (24 análises em rajada)

| Configuração `b3` | Concluídas | Tempo total | Throughput | p50 | p95 | Máx. |
|---|---:|---:|---:|---:|---:|---:|
| **1 réplica** (`docker compose up -d --scale b3=1 --no-recreate`) | 24 / 24 | **7 698 ms** | 3,12 / s | 2 763 ms | 3 675 ms | 4 264 ms |
| **3 réplicas** (`docker compose up -d --scale b3=3 --no-recreate`) | 24 / 24 | **5 887 ms** | **4,08 / s** | 2 954 ms | 4 431 ms | 4 735 ms |

Distribuição observada nos logs de `b3` com 3 réplicas (44 mensagens acumuladas entre aquecimento e rajadas):
- Réplica `06aff29732f8` (`particao=0`): **15 mensagens**
- Réplica `7c823b56aad8` (`particao=1`): **15 mensagens**
- Réplica `17d5945c16d4` (`particao=2`): **14 mensagens**

*(Nota técnica: com `b1` e `b2` ainda a 1 réplica, o tempo individual `p95` reflete também a fila a montante em `b1`/`b2`; o escoamento total da rajada melhora 23,5% ao escalar `b3` para 3 réplicas.)*

---

## 4. Evidência de Resiliência

### 4.1. Queda de 1 réplica (`b3-2`) com failover automático

```bash
docker stop interlink-minho-b3-2
# Submeter 6 análises via POST http://localhost:8080/api/analises
# Aguardar conclusão e religar:
docker start interlink-minho-b3-2
```

- **Resultado medido:** `6/6 CONCLUIDA` em **48 862 ms** (incluindo detecção do consumidor caído e rebalanceamento de partições para `b3-1` e `b3-3`), **0 falhas**, **0 mensagens perdidas**.

### 4.2. Paragem total de `b3` durante > 60 s (comportamento de expiração)

- **Análises submetidas com `b3` parado:** `6067f1e3-d7e1-4ead-86ce-13eba2a0b3b8`, `5b0283ca-71a5-4f76-bf08-44248cf8a14f`, `234f95f0-a402-4363-bdd5-f1a42b321b8f`.
- **Estado durante a paragem:** todas avançaram até `Em processamento (seq=3)` e ficaram retidas em `analise.alternativas-candidatas` sem afetar `web`, `b1` nem `b2`.
- **Estado após retoma fora do prazo (`> 60 s`):** todas transitaram para `EXPIRADA` com emissão de `PRAZO_EXPIRADO` em `analise.rejeitados` (nenhuma mensagem perdida em silêncio e nenhum resultado obsoleto gravado).

---

## 5. Evidência de Recombinação do Pipeline (Propriedade 5)

O filtro autónomo [`RotaAuditoriaRecombinacao.java`](../../src/main/java/pt/interlink/auditoria/RotaAuditoriaRecombinacao.java) (`command: ["auditoria"]`) liga-se entre quaisquer dois tópicos apenas por composição declarativa em [`compose.auditoria.yaml`](../../compose.auditoria.yaml) — criando o tópico `analise.transbordos-para-auditoria` (3 partições, compatível com `KAFKA_AUTO_CREATE_TOPICS_ENABLE: "false"`), redirecionando `b3` e mantendo `b4` intacto (com os seus offsets originais):

```bash
docker compose -f compose.yaml -f compose.auditoria.yaml up -d --build
```

```yaml
# Excerto de compose.auditoria.yaml (0 linhas alteradas em B1–B4 ou COMP06):
services:
  topico-auditoria:
    image: apache/kafka:3.9.1
    command: ["--bootstrap-server", "kafka:29092", "--create", "--if-not-exists",
              "--partitions", "3", "--replication-factor", "1",
              "--config", "max.message.bytes=${KAFKA_MAX_REQUEST_BYTES:-10485760}",
              "--topic", "analise.transbordos-para-auditoria"]
  b3:
    depends_on:
      topico-auditoria:
        condition: service_completed_successfully
    environment:
      TOPICO_SAIDA: analise.transbordos-para-auditoria
  auditoria:
    image: interlink-pipeline:local
    command: ["auditoria"]
    environment:
      BROKERS: kafka:29092
      TOPICO_ENTRADA: analise.transbordos-para-auditoria
      TOPICO_SAIDA: analise.transbordos-avaliados
      GROUP_ID: interlink-auditoria-recombinacao
```

- **Testes automatizados de recombinação e autonomia:**
  - `EntregaAuditoriaTest` (**3/3 a verde** sobre Kafka 3.9.1 real em `compose.test.yaml`: fluxo `B3 → auditoria → B4` através de dois tópicos distintos `analise.teste-auditoria-entrada` e `analise.teste-auditoria-saida`, commit manual apenas pós-publicação e proteção contra ciclo `a → a`).
  - `RotaAuditoriaRecombinacaoTest` (**8/8 a verde**: recombinação em memória, validação de contratos em B1/B4/COMP06, `originalPayload` integral sem truncagem e proteção contra *poison pill* em `analise.rejeitados`).
  - `ControloFiltroKafkaTest` (**4/4 a verde**, incluindo PostgreSQL 17 real: isolamento por tabela privada `consumos_b1`–`consumos_b4`, projeção não-regressiva em `COMP06` e commit manual perante falha no canal `analise.estado`).
- **Ensaio sustentado RNF (opcional, 15 min):** [`EnsaioRnfTest.java`](../../src/test/java/pt/interlink/web/EnsaioRnfTest.java) + [`compose.rnf.yaml`](../../compose.rnf.yaml) (`40` consultas/min + `10` análises simultâneas/min, verificando `p95 GET < 1 s`, `p95 POST < 1 s` e preservação perante `T05`).
- **Regressão completa em Docker (`compose.test.yaml`, PostgreSQL 17 + Kafka 3.9.1 reais):** **182 testes executados (181 a passar, 0 falhas, 0 erros, 1 ignorado — `EnsaioRnfTest#cargaSustentada`, `BUILD SUCCESS`)**.
