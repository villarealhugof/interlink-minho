# InterLink Minho · Protótipo M3

Sistema de apoio à decisão para a análise de ligações e transbordos de transporte público no Minho (*Pentágono Urbano*, Grupo 7 — ACSI 2026/2027).

## Versões e tecnologias

- **Java:** 21 (Eclipse Temurin 21)
- **Apache Camel:** 4.10.2 (Java DSL)
- **Apache Kafka:** 3.9.1 (KRaft · 7 tópicos `analise.*` com 3 partições cada · 3 réplicas de `b3` no grupo `interlink-comp04-b3`)
- **PostgreSQL:** 17 (com pool de ligações HikariCP 6.2.1)
- **Interface Web:** Vue 3.5 + Vite 6 + Leaflet / OpenStreetMap

## Arquitetura e funcionalidades

- **Pipeline B (`COMP01 → B1 → B2 → B3 (×3) → B4 → COMP06`):** filtros autónomos em Apache Camel Java DSL sobre Kafka (`MSG01`–`MSG05`), com tabela de idempotência privada por filtro (`consumos_b1`–`consumos_b4`), projeção de estado assíncrona via tópico `analise.estado` consumido em exclusivo por `COMP06` (`RotaEstadoComp06`), configuração externalizada por variáveis de ambiente (`TOPICO_ENTRADA`, `TOPICO_SAIDA`, `TOPICO_ESTADO`, `GROUP_ID`, `PRAZO_SEGUNDOS`, `OUTBOX_PERIODO_MS`), logs de correlação (`analysisId`, `messageId`, `replica`) e canal de rejeições (`analise.rejeitados` via Transactional Outbox).
- **Atualidade e gestão de dados:** aquisição automática de horários GTFS Schedule (TUB e MAP) com seleção inteligente e explicação automática, monitorização de GTFS Realtime (`Trip Updates`), validação dos 10 ficheiros do perfil TUB e painel de alertas de qualidade.
- **Interface Web:** submissão de análises, mapa interativo de percursos (`shapes.txt`, paragens intermédias, percursos pedonais diferenciados e ligações inviáveis), filtros de alternativas, reprodução offline de `2026-10-19` (`RT01`–`RT03`), diagnóstico de rejeições e exportação em **PDF** e **CSV**.

## Execução local (Docker)

Pré-requisitos: **Docker Desktop** (ou Docker Engine com Compose v2). Não é necessário instalar Java, Maven nem Node.js localmente.

```bash
docker compose up -d --build
```

Após o arranque, a interface web e a API HTTP ficam disponíveis em **`http://localhost:8080`**.

Para acompanhar uma mensagem de ponta a ponta nos logs (incluindo a réplica de `b3` que a processou):

```bash
docker compose logs -f web b1 b2 b3 b4 persistencia publicador-rejeitados diagnostico-rejeitados
```

Para parar os serviços:

```bash
docker compose down
```

## Gerar e submeter dados

- **Pela interface web:** abrir `http://localhost:8080`, escolher **Exemplo com transbordo (`186 → 16`)** ou qualquer par de paragens e submeter.
- **Pela linha de comandos (`COMP01`):**
  ```bash
  docker compose --profile cli run --rm pedido
  ```
- **Gerar um pedido `MSG01` válido com IDs novos e prazo de 60 s (Python 3):**
  ```bash
  python3 scripts/preparar_pedido.py
  ```

## Executar os testes

- **Testes unitários e HTTP offline (Maven + Java 21):**
  ```bash
  mvn test
  ```
- **Suite completa com PostgreSQL 17 e Kafka 3.9.1 reais (infraestrutura isolada `compose.test.yaml`, sem tocar na base principal):**
  ```bash
  docker compose -f compose.test.yaml --profile runner run --rm testes
  docker compose -f compose.test.yaml down -v
  ```
- **Recombinação do pipeline em Docker (Propriedade 5 — inserir o filtro autónomo `auditoria` entre `b3` e `b4` sem alterar `b4`):**
  ```bash
  docker compose -f compose.yaml -f compose.auditoria.yaml up -d --build
  ```
- **Ensaio sustentado RNF (15 min · `RNF08/RNF09`, `RNF10` e `RNF12`, ambiente isolado `interlink-rnf`):**
  ```bash
  docker compose -p interlink-rnf -f compose.yaml -f compose.rnf.yaml run --build --rm ensaio
  docker compose -p interlink-rnf -f compose.yaml -f compose.rnf.yaml down -v
  ```

## Estrutura do repositório

| Diretório / Ficheiro | Descrição |
|---|---|
| `src/` | Implementação Java 21 / Apache Camel da Pipeline B, servidor HTTP e testes automatizados. |
| `web/` | Interface web em Vue 3 + Vite (compilada para `src/main/resources/web/`). |
| `dados/` | Oferta GTFS Schedule de referência (`dados/map/`), captura Realtime (`dados/realtime/`), critérios (`COMP09`) e geografia pedonal (`COMP08`). |
| `exemplos/186-16/` | Mensagens de referência `MSG01`–`MSG05` do cenário `186 → 16` (`2026-06-15`). |
| `docs/` | Documentação técnica ([guia de instalação](docs/guia-instalacao.md), [atualização GTFS](docs/atualizacao-gtfs.md), [plano do protótipo](docs/plano.md), [contrato de persistência](docs/contrato-persistencia.md), referências e evidências). |
| `compose.yaml` | Orquestração principal (Kafka com 7 tópicos × 3 partições, PostgreSQL, workers `b1`–`b4` com 3 réplicas em `b3`, persistência + projeção `analise.estado`, rejeitados e web). |
| `compose.auditoria.yaml` | Sobreposição Docker para demonstrar recombinação do pipeline (`b3 → auditoria → b4`) criando `analise.transbordos-para-auditoria`. |
| `compose.rnf.yaml` | Ambiente isolado para executar o ensaio sustentado `EnsaioRnfTest#cargaSustentada`. |
| `compose.test.yaml` | Infraestrutura Docker isolada para testes de integração (base `interlink_test`). |
