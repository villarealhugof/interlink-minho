# Matriz de Evidência M3: princípios do Reactive Manifesto e recombinação (Secção 7)

> **Data da medição:** 18/12/2026, entre as 14:33 e as 16:26 (UTC), sobre a revisão `61f9f2f`.  
> **Máquina:** Intel Core Ultra 5 225U (14 processadores lógicos), 31,5 GiB de RAM, Windows 11 Enterprise 10.0.26300. Docker Desktop (Engine 29.10.1, Compose 5.8.1, WSL2) com 14 CPU e 15,4 GiB atribuídos, valores lidos com `docker info`.  
> **Stack:** Java 21, Apache Camel 4.10.2, Apache Kafka 3.9.1 (KRaft, 1 broker, 7 tópicos `analise.*` com 3 partições cada), PostgreSQL 17 (HikariCP 6.2.1). `b3` com 3 réplicas no grupo `interlink-comp04-b3`, exceto nas medições com 1 réplica.  
> **Caso de teste:** `186 → 16`, `2026-06-15`, `08:00:00–09:00:00`, `maxTransbordos=1` (74 alternativas por análise).  
> **Ferramenta:** `ensaio.py` (Python 3.12, só biblioteca padrão, corre em `python:3.12-alpine` e envia pedidos HTTP a `http://host.docker.internal:8080`). Grava um CSV por pedido, um CSV por análise, os resultados finais e um resumo com p50, p95, máximo e erros. O script e os ficheiros brutos não estão no repositório: seguem no zip da entrega, nas pastas `ensaios/`, `anexoG/` e `anexoH/` (Anexos G e H do relatório).

Esta versão substitui a de 16/12/2026. Dois valores dessa versão não se confirmaram e deixaram de ser usados: a rajada 23,5% mais curta com 3 réplicas (uma execução de cada configuração) e os 48 862 ms com uma réplica parada antes da submissão (sem logs).

---

## 1. Matriz de evidência medida

| Princípio | RNF / Propriedade | Teste executado | Resultado medido | Estado |
|---|---|---|---|---|
| Responsividade | RNF08: p95 GET < 1000 ms durante 15 min, carga 1× | TL-02: `EnsaioRnfTest.cargaSustentada` em `compose.rnf.yaml` (40 consultas/min e 10 análises/min durante 904 s) | 600 GET e 150 análises; **p95 GET = 13,14 ms**; teste passou | Cumprido |
| Orientação a mensagens | RNF12: p95 POST < 1000 ms com ID devolvido | TL-02; rajadas de 24 e 96 análises simultâneas (TL-03, TL-11) | **p95 POST = 136,37 ms** na carga do M2. Em rajada: 836–1 926 ms com 24 (5 de 6 execuções acima de 1000 ms) e 1 899–2 667 ms com 96 | Cumprido na carga do M2; falha em rajada |
| Correlação ponta a ponta | RNF12: mesmo `analysisId` em COMP01–COMP06 | TL-07: análise `51c7b8ea…` seguida nos logs | 6 serviços, sempre na partição 1, 1 764 ms do POST ao estado final (Secção 2) | Cumprido |
| Elasticidade | RNF09: 1 vs N réplicas, fila estável | TL-03 (rajadas de 24, 3 repetições por configuração) e TL-11 (rajadas de 96, 2 repetições), ordem alternada | Com 3 réplicas, um consumidor por partição. Lag máximo de 1 mensagem em todas as execuções. **Sem ganho de débito:** 9,05 vs 5,89 análises/s (24) e 12,54 vs 12,35 (96) (Secção 3) | Parcialmente demonstrado |
| Resiliência (1 réplica parada durante o processamento) | RNF10: sem perdas; 100% das consultas independentes respondem | TL-04a e TL-04b: rajada de 40 análises e `docker stop interlink-minho-b3-2` a meio, com consultas independentes a 40/min | 40/40 e 40/40 concluídas; 160/160 consultas com HTTP 200, p95 47 e 55 ms; partições reatribuídas 1 a 2 s depois da paragem (Secção 4.1) | Cumprido |
| Resiliência (B3 parado acima do prazo) | RNF10: falha rastreável, 0 perdas silenciosas | TL-05: `docker compose stop b3`, 3 análises, retoma 80 s depois (prazo de 60 s) | 3/3 `Expirada`; 3 `PRAZO_EXPIRADO` em `analise.rejeitados` (Secção 4.2) | Cumprido |
| Erros vão para rejeitados | Guião 6.4 | TL-09: 2 mensagens danificadas publicadas em `analise.alternativas-candidatas` | 2/2 em `analise.rejeitados` com `code`, `reason`, `componentId`, `timestamp`, origem e `originalPayload` (Secção 4.3) | Cumprido |
| Idempotência | Catálogo de mensagens | TL-10: republicar uma MSG03 já processada | `DUPLICADA_IGNORAR`; 0 mensagens novas na saída e nos rejeitados (Secção 4.4) | Cumprido |
| Pipes and Filters (Propriedade 5) | Inserir um filtro sem alterar os restantes | TL-08: base e variante com auditoria, 3 análises cada | Resultados iguais; `b4` ausente do diff de configuração (Secção 5) | Cumprido |
| Testes por filtro | Guião 7 | TL-01: regressão em `compose.test.yaml` | 182 testes, 181 aprovados, 0 falhas, 0 erros, 1 ignorado (`EnsaioRnfTest#cargaSustentada`, que corre em TL-02) | Cumprido |

---

## 2. Correlação de ponta a ponta (Secção 6.6)

Análise `51c7b8ea-4a07-44d5-bbec-f2f1d3599d09`, submetida às 16:15:53 com o sistema aquecido. Comando: `docker compose logs web b1 b2 b3 b4 persistencia | Select-String 51c7b8ea-4a07-44d5-bbec-f2f1d3599d09` (excerto, sem o nome da thread e da classe):

```text
web-1          | 16:15:53.585 [COMP01] replica=205c5ed31e53 analysisId=51c7b8ea… messageId=200fc92c… oferta=TUB-2026-v1 evento=MSG01_PUBLICADA
b1-1           | 16:15:53.642 [COMP02] replica=4099abd92248 analysisId=51c7b8ea… messageId=200fc92c… particao=1 duracaoMs=54 evento=MSG02_PUBLICADA
b2-1           | 16:15:53.697 [COMP03] replica=6a75bee147c5 analysisId=51c7b8ea… messageId=d88d88a7… particao=1 duracaoMs=56 evento=MSG03_PUBLICADA
persistencia-1 | 16:15:54.193 [COMP06] replica=5ab1f48a7942 analysisId=51c7b8ea… messageId=839947fa… decisao=FORA_DE_ORDEM_AGUARDAR particao=1 offset=116 duracaoMs=31
b4-1           | 16:15:54.200 [COMP05] replica=db70da418e29 analysisId=51c7b8ea… messageId=92d2f72a… particao=1 duracaoMs=75 evento=MSG05_PUBLICADA
b3-3           | 16:15:54.247 [COMP04] replica=1ef3400fc10c analysisId=51c7b8ea… messageId=5f7d0b80… particao=1 duracaoMs=525 evento=MSG04_PUBLICADA
persistencia-1 | 16:15:54.309 [COMP06] replica=5ab1f48a7942 analysisId=51c7b8ea… messageId=839947fa… decisao=CONCLUIDA_PERSISTIDA particao=1 offset=116 duracaoMs=13
```

B3 escreve a linha `MSG04_PUBLICADA` depois de confirmar a publicação e de registar a conclusão da etapa, por isso aparece depois da linha de B4. COMP06 recebeu a MSG05 antes do evento de progresso de B3, respondeu `FORA_DE_ORDEM_AGUARDAR` sem confirmar o offset e concluiu 116 ms depois, na reentrega do mesmo offset. As linhas `[COMP06-ESTADO]` de cada etapa estão no ficheiro completo (`anexoG/t4_rastreio.txt`).

---

## 3. Partições e elasticidade (Secções 6.3 e 7)

### Partições

`docker exec interlink-minho-kafka-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --describe` mostra os 7 tópicos `analise.*` com `PartitionCount: 3` (saída completa em `anexoG/topicos.txt`).

### Procedimento

Antes de cada rajada: `docker compose up -d --scale b3=N --no-recreate` e 30 s de espera. Depois: `ensaio.py rajada --n 24` (ou `--n 96 --prazo 120`). Durante a rajada, `kafka-consumer-groups.sh --describe --group interlink-comp04-b3` uma vez por segundo. Aquecimento prévio: rajada de 4 análises às 14:54.

### Resultados

| Execução | Réplicas | Duração | Débito | p95 POST | p95 até ao estado final | Concluídas |
|---|---:|---:|---:|---:|---:|---:|
| b3x1_r1 | 1 | 3 308 ms | 7,26 /s | 1 334 ms | 3 063 ms | 24/24 |
| b3x3_r1 | 3 | 4 430 ms | 5,42 /s | 1 394 ms | 4 284 ms | 24/24 |
| b3x3_r2 | 3 | 5 884 ms | 4,08 /s | 1 926 ms | 5 753 ms | 24/24 |
| b3x1_r2 | 1 | 2 940 ms | 8,16 /s | 1 389 ms | 2 546 ms | 24/24 |
| b3x1_r3 | 1 | 2 045 ms | 11,73 /s | 836 ms | 2 018 ms | 24/24 |
| b3x3_r3 | 3 | 2 942 ms | 8,16 /s | 1 129 ms | 2 841 ms | 24/24 |
| carga96_b3x1_r1 | 1 | 8 139 ms | 11,80 /s | 2 667 ms | 7 841 ms | 96/96 |
| carga96_b3x3_r1 | 3 | 8 444 ms | 11,37 /s | 2 508 ms | 8 192 ms | 96/96 |
| carga96_b3x3_r2 | 3 | 7 207 ms | 13,32 /s | 2 009 ms | 6 860 ms | 96/96 |
| carga96_b3x1_r2 | 1 | 7 232 ms | 13,27 /s | 1 899 ms | 6 829 ms | 96/96 |

Médias: com 24 análises, 2 764 ms e 9,05 análises/s com 1 réplica, 4 419 ms e 5,89 análises/s com 3. Com 96, 7 686 ms e 12,54/s com 1 réplica, 7 826 ms e 12,35/s com 3.

Repartição: com 3 réplicas, cada partição de `analise.alternativas-candidatas` teve um consumidor diferente em todas as execuções (3 a 14 mensagens por partição com 24 análises, 29 a 37 com 96). Com 1 réplica, um único consumidor ficou com as 3 partições.

Leitura: o lag máximo de B3 foi 1 mensagem por partição em todas as execuções, também com 1 réplica. B3 não acumula fila, por isso mais réplicas de B3 não aumentam o débito. A variação entre execuções da mesma configuração (2 045 a 3 308 ms com 1 réplica) é maior do que a diferença entre configurações. A aceitação do POST teve p50 entre 0,8 e 2,4 s nas rajadas, o que indica que o tempo é gasto antes de B3. Para demonstrar ganho seria preciso medir a duração por etapa em rajada e escalar o componente que limita. A carga 2× durante 15 minutos pedida no M2 não foi executada.

---

## 4. Resiliência e tratamento de erros

### 4.1. Paragem de 1 réplica durante o processamento (TL-04)

```powershell
$j = Start-Job { param($p) docker run --rm -v "$p\ensaios:/out" python:3.12-alpine python /out/ensaio.py resiliencia --n 40 --segundos 120 --por-minuto 40 --tag resiliencia_paragem } -ArgumentList $p
Start-Sleep 4      # 8 em TL-04b
docker stop interlink-minho-b3-2
Receive-Job $j -Wait
docker start interlink-minho-b3-2
```

| Execução | Início da rajada | Paragem de `b3-2` | Concluídas | Consultas independentes | Reatribuição |
|---|---|---|---|---|---|
| TL-04a (`resiliencia_paragem`) | 15:41:23,2 | ordem às 15:41:22,6, parada às 15:41:24,0 | 40/40 | 80/80 HTTP 200, p95 47 ms | 15:41:25 para `b3-1` e `b3-3` |
| TL-04b (`resiliencia_8s`) | 15:57:41,0 | ordem às 15:57:43,6 (2,66 s após o início), parada às 15:57:44,7 | 40/40, 20 depois da paragem | 80/80 HTTP 200, p95 55 ms, máx. 180 ms | 15:57:46,7 |

Uma tentativa anterior, às 15:07, com 8 s de espera, não conta: a rajada durou 4,0 s e a paragem caiu 0,6 s depois de a rajada acabar.

Anomalia: em TL-04a, 4 das 168 consultas de acompanhamento demoraram entre 69,2 e 69,8 s. Os logs de COMP06 mostram essas 4 análises persistidas às 15:41:25,6–25,7, cerca de 2,4 s depois do início da rajada. O atraso está na resposta HTTP e não no pipeline. As consultas independentes não foram afetadas. A causa não foi investigada.

### 4.2. Paragem total de `b3` acima do prazo (TL-05)

- 16:12:29: `docker compose stop b3`; 3 análises submetidas: `56888878-59a0-4b4c-a724-ee58ef430e87`, `4f673c9d-1b87-461e-8dbe-0f922bf1000d`, `1ca6373e-9bcc-45de-81fc-489ef8ee2bbc`.
- Durante a paragem as 3 ficaram `Em processamento`, retidas em `analise.alternativas-candidatas`; `web`, `b1` e `b2` continuaram a responder.
- 16:13:56: `docker compose start b3` (80 s depois da submissão; prazo de 60 s).
- 16:14:32: B3 consumiu as 3 mensagens e registou `PRAZO_EXPIRADO`; 16:14:33: o publicador da outbox enviou `ERR-f55f4f40…`, `ERR-8787a55a…` e `ERR-ee2df25a…` para `analise.rejeitados`, com `componentId` COMP04, `reason` "Prazo global ultrapassado em COMP04" e `deadlineAt`.
- Resultado: 3/3 `Expirada`, 0 resultados gravados, 0 perdas silenciosas.
- A anomalia de 4.1 repetiu-se em 3 consultas de acompanhamento (68,2 a 69,7 s), iniciadas 7 a 8 s depois do fim do prazo.

### 4.3. Canal de rejeitados com mensagens danificadas (TL-09)

Às 16:10:45 publicaram-se em `analise.alternativas-candidatas`, com `kafka-console-producer.sh`, uma mensagem com JSON ilegível (`{isto nao e json`) e outra sem `analysisId`, `messageId` e `deadlineAt`. B3 registou `ENVELOPE_DANIFICADO` nas duas (16:10:48,8). O publicador da outbox enviou-as para `analise.rejeitados` às 16:10:50,0 e o diagnóstico registou-as às 16:10:50,3. Uma das ocorrências:

```json
{"errorId":"ERR-b4bffe85-ae4e-31af-bf2a-ad0ba9461f71","schemaVersion":"1.0","timestamp":"2026-12-18T16:10:48.882295158Z","analysisId":null,"messageId":null,"componentId":"COMP04","code":"CONTRATO_INVALIDO","reason":"Envelope MSG03 inválido em COMP04/B3: analysisId, messageId e deadlineAt são obrigatórios.","deadlineAt":null,"source":{"topic":"analise.alternativas-candidatas","partition":0,"offset":131},"originalPayload":"{\"schemaVersion\":\"1.0\",\"payload\":{}}"}
```

### 4.4. Mensagem repetida (TL-10)

Às 16:11:51 voltou a publicar-se, com a mesma chave, a MSG03 `db5a4b33-0815-4be6-8c72-c75986aab3c8` da análise `f5b03bc3-cab6-473f-942c-63bd44c79443` (offset 116 da partição 1, 32 290 bytes), já processada. A réplica `b3-3` registou `evento=DUPLICADA_IGNORAR`. Os offsets de `analise.transbordos-avaliados` e de `analise.rejeitados` ficaram iguais, e a análise manteve o estado `Concluída` com 1 resultado.

---

## 5. Recombinação do pipeline (Propriedade 5)

O filtro autónomo [`RotaAuditoriaRecombinacao.java`](../../src/main/java/pt/interlink/auditoria/RotaAuditoriaRecombinacao.java) (`command: ["auditoria"]`) entra entre B3 e B4 através de [`compose.auditoria.yaml`](../../compose.auditoria.yaml), que cria o tópico `analise.transbordos-para-auditoria` (3 partições) e muda o `TOPICO_SAIDA` de `b3`. O serviço `b4` não muda.

```yaml
# Excerto de compose.auditoria.yaml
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

### Experiência em Docker (TL-08, 15:43–15:46)

1. Com a base a correr: `ensaio.py rajada --n 3 --tag recomb_base`. 3/3 `Concluída`, rajada de 2 557 ms.
2. `docker compose -f compose.yaml -f compose.auditoria.yaml up -d --build`.
3. `ensaio.py rajada --n 3 --tag recomb_auditoria`. 3/3 `Concluída`, rajada de 3 707 ms. O serviço `auditoria` registou 3 eventos `REENCAMINHADA`.
4. Comparação dos resultados persistidos: as 6 análises têm 74 alternativas e o mesmo conteúdo. Retirando identificadores e instantes, só difere `retencaoAte`, calculado a partir da hora de persistência.
5. Regresso à base: `docker compose -f compose.yaml -f compose.auditoria.yaml stop auditoria` e `docker compose up -d --remove-orphans`.

Diferença de configuração (`docker compose config` da base e da variante, comparadas com `git diff --no-index`): serviços novos `auditoria` e `topico-auditoria`; em `b3` mudam só `TOPICO_SAIDA` e a dependência de `topico-auditoria`; `b4` não aparece.

Sobre o diff de código: a auditoria entrou no commit `61f9f2f` com a parametrização dos tópicos por variáveis de ambiente (`ConfiguracaoPipeline`). Por isso `git diff 780ec71 61f9f2f` mostra 105 linhas alteradas em `RotaAvaliacaoB3` e em `RotaClassificacaoB4`, que pertencem a essa parametrização. A parte da auditoria em `Pipeline.java` são 7 linhas (um `import` e o `case "auditoria"`).

A diferença de 1 150 ms entre as duas rajadas vem de uma execução de 3 análises por versão e não mede o custo do salto extra.

### Testes automáticos

- `EntregaAuditoriaTest` (3/3, Kafka 3.9.1 real em `compose.test.yaml`): fluxo `B3 → auditoria → B4` por `analise.teste-auditoria-entrada` e `analise.teste-auditoria-saida`, commit só depois de publicar e recusa do ciclo `a → a`.
- `RotaAuditoriaRecombinacaoTest` (8/8, em memória): 1 teste de recombinação; os outros 7 são de regressão de B1, B4, COMP06 e rejeitados.
- `ControloFiltroKafkaTest` (4/4, PostgreSQL 17 real): isolamento por tabela privada `consumos_b1`–`consumos_b4`, projeção não regressiva em COMP06 e commit manual perante falha no canal `analise.estado`.

---

## 6. Ensaio sustentado e regressão

- Ensaio sustentado (TL-02): [`EnsaioRnfTest.java`](../../src/test/java/pt/interlink/web/EnsaioRnfTest.java) + [`compose.rnf.yaml`](../../compose.rnf.yaml), com o sistema principal parado. Saída: `RNF modo=Kafka consultas=600 analises=150 p95GetMs=13.14 p95PostMs=136.37 p95ConclusaoObservadaMs=3830.79`; 904,3 s; BUILD SUCCESS às 14:52:31. O teste só imprime o p95.
- Regressão (TL-01): `docker compose -f compose.test.yaml --profile runner run --rm testes`; 182 testes, 181 aprovados, 0 falhas, 0 erros, 1 ignorado; BUILD SUCCESS às 14:35:24, em 2 min 21 s.
