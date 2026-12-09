"""Gera dados/amostra_2026-10-19.json, amostra de teste para a captura de outubro (tarefa 11).

Problema: dados/map/calendar.txt termina em 20261012 e a captura GTFS Realtime
dados/realtime/trip_updates (2).pb e de 2026-10-19 (segunda-feira). Nao existe
outra versao da oferta no projeto.

Solucao (amostra de teste explicitamente documentada, prevista na tarefa 11):
  - dados/map/ nao e alterado;
  - a amostra contem apenas as viagens compativeis com a captura (mesmo criterio
    de scripts/correspondencia_realtime.py, tarefa 12);
  - as linhas de calendar.txt e calendar_dates.txt desses servicos sao copiadas
    sem alteracao;
  - a extensao a 2026-10-19 e feita com uma excecao explicita por servico
    (exception_type=1, "servico acrescentado nesta data"), identificada no campo
    "extensaoTeste";
  - a amostra usa uma ofertaVersion propria: TUB-2026-v1-amostra-20261019.

Requer: py -3 -m pip install gtfs-realtime-bindings
Uso (na raiz do repositorio):  python3 scripts/preparar_amostra_outubro.py
"""
import csv
import json
from datetime import datetime, timezone
from pathlib import Path

from google.transit import gtfs_realtime_pb2

RAIZ = Path(__file__).resolve().parent.parent
PASTA = RAIZ / "dados" / "map"
CAPTURA = RAIZ / "dados" / "realtime" / "trip_updates (2).pb"
SAIDA = RAIZ / "dados" / "amostra_2026-10-19.json"

DATA_SERVICO = "20261019"
OFERTA_VERSION = "TUB-2026-v1-amostra-20261019"


def ler(nome):
    with open(PASTA / nome, newline="", encoding="utf-8-sig") as f:
        return list(csv.DictReader(f))


def chave_trip(trip_id):
    return tuple(int(p) if p.isdigit() else p for p in trip_id.split("_"))


def main():
    feed = gtfs_realtime_pb2.FeedMessage()
    feed.ParseFromString(CAPTURA.read_bytes())
    instante = datetime.fromtimestamp(feed.header.timestamp, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    todas_trips = {r["trip_id"]: r for r in ler("trips.txt")}
    todos_stop_times = ler("stop_times.txt")
    sequencias = {}
    for r in todos_stop_times:
        sequencias.setdefault(r["trip_id"], {})[int(r["stop_sequence"])] = r["stop_id"]

    # Viagens compativeis: trip_id existe e todas as paragens previstas coincidem (tarefa 12)
    compativeis = []
    for entidade in feed.entity:
        tu = entidade.trip_update
        trip_id = tu.trip.trip_id
        if trip_id not in todas_trips:
            continue
        estaticas = sequencias.get(trip_id, {})
        if all(estaticas.get(u.stop_sequence) == u.stop_id for u in tu.stop_time_update):
            compativeis.append(trip_id)
    compativeis.sort(key=chave_trip)

    trips = [todas_trips[t] for t in compativeis]
    servicos = sorted({r["service_id"] for r in trips}, key=int)
    calendar = [r for r in ler("calendar.txt") if r["service_id"] in servicos]
    calendar_dates = [r for r in ler("calendar_dates.txt") if r["service_id"] in servicos]
    acrescentadas = [{"service_id": s, "date": DATA_SERVICO, "exception_type": "1"} for s in servicos]
    calendar_dates += acrescentadas

    conjunto = set(compativeis)
    stop_times = [r for r in todos_stop_times if r["trip_id"] in conjunto]
    stop_times.sort(key=lambda r: (chave_trip(r["trip_id"]), int(r["stop_sequence"])))

    amostra = {
        "ofertaVersion": OFERTA_VERSION,
        "fonte": "dados/map/ (GTFS Schedule TUB, TUB-2026-v1)",
        "dataServico": "2026-10-19",
        "instanteCaptura": instante,
        "captura": "dados/realtime/trip_updates (2).pb",
        "geradoPor": "scripts/preparar_amostra_outubro.py",
        "extensaoTeste": {
            "motivo": "calendar.txt termina em 20261012; a captura e de 20261019; nao existe outra versao da oferta no projeto.",
            "excecoesAcrescentadas": acrescentadas,
        },
        "calendar": calendar,
        "calendar_dates": calendar_dates,
        "trips": trips,
        "stop_times": stop_times,
    }
    SAIDA.write_text(json.dumps(amostra, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(f"Gerado: {SAIDA.relative_to(RAIZ)}")
    print(f"  ofertaVersion:  {OFERTA_VERSION}")
    print(f"  instanteCaptura: {instante}")
    print(f"  trips:          {len(trips)} viagens compativeis")
    print(f"  calendar:       {len(calendar)} linhas (servicos {', '.join(servicos)}, sem alteracao)")
    print(f"  calendar_dates: {len(calendar_dates)} linhas, das quais {len(acrescentadas)} acrescentadas:")
    for e in acrescentadas:
        print(f"    service_id={e['service_id']} date={e['date']} exception_type={e['exception_type']}")
    print(f"  stop_times:     {len(stop_times)} linhas")


if __name__ == "__main__":
    main()