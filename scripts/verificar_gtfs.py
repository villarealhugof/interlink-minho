"""Verifica os ficheiros GTFS de dados/map/ usados por COMP07/B1 (tarefa 07).

Apenas leitura: confirma que cada ficheiro existe, tem as colunas esperadas
e indica o numero de linhas. Confirma ainda que as viagens de referencia
14_1 e 96_5 existem em trips.txt e stop_times.txt.

"""
import csv
import sys
from pathlib import Path

PASTA = Path(__file__).resolve().parent.parent / "dados" / "map"

COLUNAS_ESPERADAS = {
    "trips.txt": ["route_id", "service_id", "trip_id"],
    "stop_times.txt": ["trip_id", "arrival_time", "departure_time", "stop_id", "stop_sequence"],
    "calendar.txt": ["service_id", "monday", "tuesday", "wednesday", "thursday",
                     "friday", "saturday", "sunday", "start_date", "end_date"],
    "calendar_dates.txt": ["service_id", "date", "exception_type"],
    "stops.txt": ["stop_id", "stop_name"],
    "routes.txt": ["route_id"],
}

VIAGENS_REFERENCIA = ["14_1", "96_5"]


def ler(nome):
    with open(PASTA / nome, newline="", encoding="utf-8-sig") as f:
        return list(csv.DictReader(f))


def main():
    problemas = 0
    print("Ficheiros GTFS em", PASTA)
    for nome, colunas in COLUNAS_ESPERADAS.items():
        caminho = PASTA / nome
        if not caminho.exists():
            print(f"  [FALTA] {nome}")
            problemas += 1
            continue
        linhas = ler(nome)
        cabecalho = list(linhas[0].keys()) if linhas else []
        em_falta = [c for c in colunas if c not in cabecalho]
        estado = "OK" if not em_falta else "COLUNAS EM FALTA: " + ", ".join(em_falta)
        problemas += 1 if em_falta else 0
        print(f"  {nome:<20} {len(linhas):>7} linhas  {estado}")

    trips = {r["trip_id"]: r for r in ler("trips.txt")}
    paragens_por_viagem = {}
    for r in ler("stop_times.txt"):
        if r["trip_id"] in VIAGENS_REFERENCIA:
            paragens_por_viagem.setdefault(r["trip_id"], 0)
            paragens_por_viagem[r["trip_id"]] += 1

    print("\nViagens de referencia")
    for trip_id in VIAGENS_REFERENCIA:
        viagem = trips.get(trip_id)
        n = paragens_por_viagem.get(trip_id, 0)
        if viagem and n:
            print(f"  {trip_id:<6} route_id={viagem['route_id']} service_id={viagem['service_id']}"
                  f"  {n} paragens em stop_times.txt")
        else:
            print(f"  {trip_id:<6} NAO ENCONTRADA (trips.txt: {bool(viagem)}, stop_times.txt: {n})")
            problemas += 1

    print("\nResultado:", "sem problemas" if problemas == 0 else f"{problemas} problema(s)")
    return 1 if problemas else 0


if __name__ == "__main__":
    sys.exit(main())