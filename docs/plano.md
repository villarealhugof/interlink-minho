# Plano do protótipo M3

O protótipo M3 da Pipeline B (*InterLink Minho*, Grupo 7) foi organizado em dois incrementos principais, posteriormente complementados com mecanismos de atualidade e qualidade de dados para a entrega final:

- **Incremento 1 — Horários planeados (Pipeline B, `MSG01`–`MSG05`):** valida o fluxo completo de `COMP01` a `COMP06` sobre oferta GTFS Schedule da TUB, tendo como caso de referência `186 → 16` em `2026-06-15` (viagem direta `14_1` e ligação via paragem `275` com `14_1` + `96_5`), incluindo percursos pedonais verificáveis (`COMP08`), critérios versionados (`COMP09`), idempotência, prazos e `analise.rejeitados`.
- **Incremento 2 — Reavaliação com GTFS Realtime (`RF14` e `RF15`):** reproduz localmente a captura `TripUpdates` de `2026-10-19` (`dados/realtime/trip_updates (2).pb`) para comparar tempos e classificações planeados vs. previstos (`RT01`–`RT03`), preservando a análise planeada quando faltam previsões.
- **Evolução para entrega final:** atualização automática de horários (TUB e MAP), seleção inteligente de oferta com explicação automática, monitorização de GTFS Realtime, painel de alertas de qualidade dos dados, mapa interativo de percursos (Leaflet/OpenStreetMap + `shapes.txt`), exportação de relatórios em PDF/CSV e infraestrutura Docker isolada de testes com proteção da base principal (`compose.test.yaml`).

## Divisão de responsabilidades por componente

| Componente / Área | Responsável | Âmbito principal |
|---|---|---|
| Ambiente Docker, `COMP01` e leitor GTFS-RT (`.pb`) | Simão | `compose.yaml`, `pom.xml`, `Dockerfile`, modelo comum do envelope `MSG01`–`MSG05`, submissão de pedidos e descodificação de `trip_updates (2).pb`. |
| Oferta GTFS (`COMP07`) e seleção `B1` (`COMP02`) | Pedro | Preparação da oferta `TUB-2026-v1`, calendários/exceções, seleção de serviços ativos (`MSG01 → MSG02`) e correspondência de IDs para `2026-10-19`. |
| Pesquisa de alternativas `B2` (`COMP03`) | Miguel | Pesquisa de alternativas diretas, com transbordos e percursos pedonais verificáveis (`MSG02 → MSG03`), suporte a horas GTFS ≥ 24h e pares de outubro. |
| Avaliação `B3` (`COMP04`), classificação `B4` (`COMP05`), `COMP08`/`COMP09` e Interface Web | Hugo | Critérios `1.0`, geografia pedonal OSM, avaliação/classificação planeada e Realtime (`MSG03 → MSG04 → MSG05`), interface web Vue 3, mapa interativo e exportação. |
| Persistência (`COMP06`), estados e `analise.rejeitados` | Bernardo | Esquema PostgreSQL 17, contrato transacional de estados/idempotência/expiração, outbox de rejeições, persistência Realtime e coordenação da integração. |
