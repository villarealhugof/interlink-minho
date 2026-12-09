# Oferta, critérios e capturas do piloto

## Incremento 1 — Oferta GTFS Schedule e critérios (15/06/2026)

A oferta estática TUB encontra-se extraída em `dados/map/` (`agency.txt`, `calendar.txt`, `calendar_dates.txt`, `routes.txt`, `stops.txt`, `stop_times.txt`, `trips.txt`, `shapes.txt`, `fare_attributes.txt`, `fare_rules.txt`). O ficheiro compactado `tub_2026.zip` não está guardado em separado.

- **Fuso horário:** `Europe/Lisbon` (`agency.txt`).
- **Validade atual de `dados/map/calendar.txt`:** `20260511` a `20261012` (cobre o caso de `2026-06-15`, incluindo o serviço `1` e as viagens `14_1` e `96_5`).
- O responsável por COMP07/B1 regista fornecedor, origem, data de obtenção, versão (`TUB-2026-v1`), condições de redistribuição e prepara a amostra/fonte de teste com calendários e exceções explícitos.
- O responsável por COMP08/COMP09 (Hugo) preparou os ficheiros versionados de suporte:
  - `dados/criterios.json` (`COMP09` / `DCriteriosVersionados`): versão `1.0` (`CRITERIOS-1.0`) com `tempoMinimoSeg = 120` (2 minutos de margem mínima de transbordo), `limiarEsperaProlongadaSeg = 1200` (20 minutos para ativar `esperaProlongada=true` segundo a RB04) e `velocidadePedonalMps = 1.2` (~4,3 km/h, alinhado com `RF08` do M1). Valores exemplificativos do protótipo M3, não são regras oficiais da TUB.
  - `dados/geografia_pedonal.json` (`COMP08` / `DGeografia`): assume `tempoPedonalSeg = 0` e `percursoVerificavel = true` quando a chegada e a partida ocorrem na mesma paragem (`paragemChegadaId == paragemPartidaId`, ex.: `275 → 275`). Para paragens diferentes, contém 22 percursos pedonais reais à volta da paragem `275` (Carmo / Mercado) até 500 m reais pelas ruas, pré-calculados a partir das coordenadas de `dados/map/stops.txt` com `scripts/calcular_pedonal_osm.py` (OpenStreetMap `routing.openstreetmap.de/routed-foot`, velocidade média conservadora de `1,2 m/s` ≈ `4,3 km/h`). Se um par de paragens diferentes não existir no ficheiro, B3 assinala a lacuna `PERCURSO_PEDONAL_DESCONHECIDO` e B4 devolve `NAO_AVALIAVEL` com justificação (sem estimar em linha reta).

## Incremento 2 — Capturas GTFS Realtime (19/10/2026)

As capturas reais encontradas no repositório estão em:
- `dados/realtime/trip_updates (2).pb` — GTFS-RT v2.0, `header.timestamp` `2026-10-19T16:27:08Z` (`17:27:08` WEST), 70 atualizações de viagem (`start_date=20261019`), 12 ocorrências na paragem `275`.
- `dados/realtime/vehicle_positions (2).pb` — GTFS-RT v2.0, `header.timestamp` `2026-10-19T16:27:21Z` (`17:27:21` WEST), 73 posições de veículos (complemento opcional).

**Nota de compatibilidade:** o `calendar.txt` atual em `dados/map/` termina em `20261012` (sete dias antes de `2026-10-19`) e `calendar_dates.txt` só tem exceções até `2019`. Embora 67 de 70 `trip_id` e 770 de 771 `stop_id` da captura existam em `dados/map/`, é necessário obter a versão do feed estático válida para `2026-10-19` (ou documentar explicitamente a extensão/amostra de teste usada na reprodução). A demonstração principal reproduz a captura local offline; uma futura ligação ao vivo exigirá o endereço de um feed atualizado.


## Amostra de teste COMP07/B1

**Proveniência da oferta (`dados/map/`):**
- **Fornecedor:** Transportes Urbanos de Braga (TUB), https://www.tub.pt.
- **Versão:** `TUB-2026-v1`.

**Verificação:** `scripts/verificar_gtfs.py` confirma os ficheiros e colunas usados por B1 e a presença das viagens `14_1` e `96_5` (evidência: `docs/evidencias/b1/01_verificar_gtfs.txt`).

**Serviços ativos em 2026-06-15 (segunda-feira):** `1, 7, 9, 10` (2068 viagens), calculados por `scripts/servicos_por_data.py` (evidência: `docs/evidencias/b1/02_servicos_2026-06-15.txt`).

**Amostra `dados/amostra.json`:** extrato direto de `dados/map/`, gerado por `scripts/preparar_amostra.py` (evidência: `docs/evidencias/b1/03_preparar_amostra.txt`). Não contém valores inventados. Inclui:
- `14_1` e `96_5`: serviço `1` (dias úteis), devem ser selecionadas em `2026-06-15`;
- `96_169`: serviço `2` (sábados), serviço inativo em `2026-06-15`, deve ser excluída.

**Nota sobre exceções:** os dados reais não têm exceções (`calendar_dates.txt`) em 2026; as 18 exceções do serviço `1` incluídas na amostra são de 2012 a 2019 e não afetam `2026-06-15`. Por isso, o caso "inativo ou excecionado" da tarefa é coberto por um serviço inativo real (`96_169`), sem criar exceções fictícias.

## Cobertura de calendário para 2026-10-19 (tarefa 11)

- **Problema:** `dados/map/calendar.txt` termina em `20261012`; a captura `dados/realtime/trip_updates (2).pb` é de `2026-10-19` (segunda-feira). Não existe no projeto outra versão da oferta. Com `dados/map/`, nenhum serviço está ativo nessa data.
- **Solução:** amostra de teste explicitamente documentada, `dados/amostra_2026-10-19.json`, gerada por `scripts/preparar_amostra_outubro.py` (evidência: `docs/evidencias/b1/08_preparar_amostra_outubro.txt`). `dados/map/` e o código de B1 não são alterados.
- **Origem:** extrato de `dados/map/` (TUB-2026-v1), apenas com as 59 viagens compatíveis com a captura (tarefa 12, `docs/evidencias/b1/06_correspondencia_realtime.txt`). Ficam de fora as 3 viagens ausentes (`5_433`, `5_465`, `5_497`) e as 8 com divergência de sequência.
- **Extensão de teste:** as linhas de `calendar.txt` dos serviços `1` e `9` são copiadas sem alteração; acrescenta-se uma exceção por serviço em `calendar_dates` (`service_id=1` e `service_id=9`, `date=20261019`, `exception_type=1`), identificadas no campo `extensaoTeste` da amostra.
- **Pressuposto:** a oferta válida até `2026-10-12` mantinha-se em `2026-10-19` para estas viagens. Fundamento: as 59 viagens têm todas as paragens previstas com o mesmo `stop_id` na mesma `stop_sequence` e pertencem a serviços de dias úteis (`1` e `9`), coerentes com uma segunda-feira.
- **Versão da oferta:** `TUB-2026-v1-amostra-20261019` (distinta de `TUB-2026-v1`; B1 rejeita pedidos com outra versão).
- **Data de serviço:** `2026-10-19`.
- **Instante da captura:** `2026-10-19T16:27:08Z` (`header.timestamp`).
