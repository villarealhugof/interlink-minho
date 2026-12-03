# Oferta, critérios e capturas do piloto

## Incremento 1 — Oferta GTFS Schedule e critérios (15/06/2026)

A oferta estática TUB encontra-se extraída em `dados/map/` (`agency.txt`, `calendar.txt`, `calendar_dates.txt`, `routes.txt`, `stops.txt`, `stop_times.txt`, `trips.txt`, `shapes.txt`, `fare_attributes.txt`, `fare_rules.txt`). O ficheiro compactado `tub_2026.zip` não está guardado em separado.

- **Fuso horário:** `Europe/Lisbon` (`agency.txt`).
- **Validade atual de `dados/map/calendar.txt`:** `20260511` a `20261012` (cobre o caso de `2026-06-15`, incluindo o serviço `1` e as viagens `14_1` e `96_5`).
- O responsável por COMP07/B1 regista fornecedor, origem, data de obtenção, versão (`TUB-2026-v1`), condições de redistribuição e prepara a amostra/fonte de teste com calendários e exceções explícitos.
- O responsável por COMP08/COMP09 regista a versão dos critérios (`1.0`: 120 s de mínimo e 1200 s de limiar de espera prolongada) e a informação pedonal verificável entre paragens.

## Incremento 2 — Capturas GTFS Realtime (19/10/2026)

As capturas reais encontradas no repositório estão em:
- `dados/realtime/trip_updates (2).pb` — GTFS-RT v2.0, `header.timestamp` `2026-10-19T16:27:08Z` (`17:27:08` WEST), 70 atualizações de viagem (`start_date=20261019`), 12 ocorrências na paragem `275`.
- `dados/realtime/vehicle_positions (2).pb` — GTFS-RT v2.0, `header.timestamp` `2026-10-19T16:27:21Z` (`17:27:21` WEST), 73 posições de veículos (complemento opcional).

**Nota de compatibilidade:** o `calendar.txt` atual em `dados/map/` termina em `20261012` (sete dias antes de `2026-10-19`) e `calendar_dates.txt` só tem exceções até `2019`. Embora 67 de 70 `trip_id` e 770 de 771 `stop_id` da captura existam em `dados/map/`, é necessário obter a versão do feed estático válida para `2026-10-19` (ou documentar explicitamente a extensão/amostra de teste usada na reprodução). A demonstração principal reproduz a captura local offline; uma futura ligação ao vivo exigirá o endereço de um feed atualizado.
