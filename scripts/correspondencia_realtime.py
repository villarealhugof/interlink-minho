"""Verifica a correspondencia entre a captura GTFS Realtime e a oferta estatica (tarefa 12).

Compara cada atualizacao de viagem de dados/realtime/trip_updates (2).pb com
dados/map/ (GTFS Schedule TUB, versao TUB-2026-v1):
  1. o trip_id existe em trips.txt?
  2. para cada paragem prevista, o par (stop_sequence, stop_id) existe em
     stop_times.txt para essa viagem?

Uma viagem e "compativel" quando o trip_id existe e todas as paragens previstas
coincidem (mesmo stop_id na mesma stop_sequence). Apenas leitura.

Requer: py -3 -m pip install gtfs-realtime-bindings
Uso (na raiz do repositorio):  python3 scripts/correspondencia_realtime.py
"""
import csv
from datetime import datetime, timezone
from pathlib import Path

from google.transit import gtfs_realtime_pb2

RAIZ = Path(__file__).resolve().parent.parent
PASTA = RAIZ / "dados" / "map"
CAPTURA = RAIZ / "dados" / "realtime" / "trip_updates (2).pb"


def ler(nome):
    with open(PASTA / nome, newline="", encoding="utf-8-sig") as f:
        return list(csv.DictReader(f))


def chave_trip(trip_id):
    """Ordena 5_433 antes de 14_1 (linha e numero como inteiros)."""
    partes = trip_id.split("_")
    return tuple(int(p) if p.isdigit() else p for p in partes)


def main():
    feed = gtfs_realtime_pb2.FeedMessage()
    feed.ParseFromString(CAPTURA.read_bytes())

    viagens = {r["trip_id"]: r for r in ler("trips.txt")}
    paragens_existentes = {r["stop_id"] for r in ler("stops.txt")}
    sequencias = {}
    for r in ler("stop_times.txt"):
        sequencias.setdefault(r["trip_id"], {})[int(r["stop_sequence"])] = r["stop_id"]

    instante = datetime.fromtimestamp(feed.header.timestamp, tz=timezone.utc)
    print(f"Captura: {CAPTURA.relative_to(RAIZ)}")
    print(f"  header.timestamp: {instante.strftime('%Y-%m-%dT%H:%M:%SZ')}")
    print(f"  atualizacoes de viagem: {len(feed.entity)}")
    print(f"Oferta estatica: {PASTA.relative_to(RAIZ)} (TUB-2026-v1)")
    print()

    ausentes, divergentes, compativeis = [], [], []
    for entidade in feed.entity:
        tu = entidade.trip_update
        trip_id = tu.trip.trip_id
        previstas = list(tu.stop_time_update)

        if trip_id not in viagens:
            desconhecidas = sorted({u.stop_id for u in previstas if u.stop_id not in paragens_existentes})
            ausentes.append((trip_id, len(previstas), desconhecidas))
            continue

        estaticas = sequencias.get(trip_id, {})
        diferencas = [(u.stop_sequence, u.stop_id, estaticas.get(u.stop_sequence))
                      for u in previstas if estaticas.get(u.stop_sequence) != u.stop_id]
        if diferencas:
            divergentes.append((trip_id, len(previstas), diferencas))
        else:
            compativeis.append(trip_id)

    print(f"Viagens ausentes da oferta estatica: {len(ausentes)}")
    for trip_id, n, desconhecidas in sorted(ausentes, key=lambda x: chave_trip(x[0])):
        extra = f"; stop_id inexistentes em stops.txt: {', '.join(desconhecidas)}" if desconhecidas else ""
        print(f"  {trip_id:<8} {n} paragens previstas{extra}")
    print()

    print(f"Viagens com divergencia de sequencia: {len(divergentes)}")
    for trip_id, n, diferencas in sorted(divergentes, key=lambda x: chave_trip(x[0])):
        seq, rt, est = diferencas[0]
        print(f"  {trip_id:<8} {len(diferencas)} de {n} paragens divergem; "
              f"1.a: stop_sequence {seq} -> captura {rt}, oferta {est if est else '(nao existe)'}")
    print()

    print(f"Viagens compativeis (lista para B2): {len(compativeis)}")
    print("  trip_id  route_id service_id")
    for trip_id in sorted(compativeis, key=chave_trip):
        v = viagens[trip_id]
        print(f"  {trip_id:<8} {v['route_id']:<8} {v['service_id']}")


if __name__ == "__main__":
    main()