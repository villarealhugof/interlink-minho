# InterLink Minho · Protótipo M3

Sistema de apoio à decisão para a análise de ligações e transbordos de transporte público no Minho (*Pentágono Urbano*, Grupo 7 — ACSI 2026/2027).

## Arquitetura e funcionalidades

- **Pipeline B (Java 21 · Apache Camel 4.10 · Apache Kafka 3.9 · PostgreSQL 17):** cadeia de filtros `COMP01 → B1 → B2 → B3 → B4 → COMP06` sobre mensagens `MSG01`–`MSG05`, com contrato transacional de estado, idempotência, tolerância a atrasos/expirações (`analise.rejeitados`), percursos pedonais verificáveis (`COMP08`) e critérios de viabilidade (`COMP09`).
- **Atualidade e gestão de dados:** aquisição automática de horários GTFS Schedule (TUB e MAP) com seleção inteligente e explicação automática da oferta escolhida, monitorização de GTFS Realtime (`Trip Updates`), validação/comparação dos 10 ficheiros do perfil TUB e painel de alertas de qualidade dos dados.
- **Interface Web (Vue 3 · Vite · Leaflet/OpenStreetMap):** submissão de análises, mapa interativo de percursos (`shapes.txt`, paragens intermédias, percursos pedonais e ligações inviáveis), reprodução offline de `2026-10-19` (`RT01`–`RT03`), diagnóstico de rejeições e exportação de relatórios em **PDF** e **CSV**.

## Execução local (Docker)

Pré-requisitos: **Docker Desktop** (ou Docker Engine com Compose v2). Não é necessário instalar Java, Maven nem Node.js localmente.

```bash
docker compose up -d --build
```

Após o arranque, a interface web e a API HTTP ficam disponíveis em **`http://localhost:8080`**.

Para parar os serviços:

```bash
docker compose down
```

## Estrutura do repositório

| Diretório / Ficheiro | Descrição |
|---|---|
| `src/` | Implementação Java 21 / Apache Camel da Pipeline B, servidor HTTP e testes automatizados. |
| `web/` | Interface web em Vue 3 + Vite (compilada para `src/main/resources/web/`). |
| `dados/` | Oferta GTFS Schedule de referência (`dados/map/`), captura Realtime (`dados/realtime/`), critérios (`COMP09`) e geografia pedonal (`COMP08`). |
| `exemplos/186-16/` | Mensagens de referência `MSG01`–`MSG05` do cenário `186 → 16` (`2026-06-15`). |
| `docs/` | Documentação técnica ([guia de instalação](docs/guia-instalacao.md), [atualização GTFS](docs/atualizacao-gtfs.md), [plano do protótipo](docs/plano.md), [contrato de persistência](docs/contrato-persistencia.md), referências e evidências). |
| `compose.yaml` | Orquestração principal (Kafka, PostgreSQL, workers B1–B4, persistência, rejeitados e web). |
| `compose.test.yaml` | Infraestrutura Docker isolada para testes de integração (base `interlink_test`). |
