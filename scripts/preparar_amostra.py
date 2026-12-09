"""Gera dados/amostra.json para os testes de COMP07/B1 (tarefa 07).

A amostra e um extrato direto de dados/map/ (GTFS Schedule TUB), sem valores
inventados: mantem os nomes de ficheiros e colunas GTFS e copia apenas as
linhas das viagens selecionadas e dos respetivos servicos.

Viagens incluidas:
  14_1   servico 1 (dias uteis)  -> deve ser selecionada em 2026-06-15
  96_5   servico 1 (dias uteis)  -> deve ser selecionada em 2026-06-15
  96_169 servico 2 (sabados)     -> servico inativo em 2026-06-15

Uso (na raiz do repositorio):  python3 scripts/preparar_amostra.py
"""
import csv
import json
from pathlib import Path

RAIZ = Path(__file__).resolve().parent.parent
PASTA = RAIZ / "dados" / "map"
SAIDA = RAIZ / "dados" / "amostra.json"

VIAGENS = ["14_1", "96_5", "96_169"]


def ler(nome):
    with open(PASTA / nome, newline="", encoding="utf-8-sig") as f:
        return list(csv.DictReader(f))


def main():
    trips = [r for r in ler("trips.txt") if r["trip_id"] in VIAGENS]
    servicos = {r["service_id"] for r in trips}
    calendar = [r for r in ler("calendar.txt") if r["service_id"] in servicos]
    calendar_dates = [r for r in ler("calendar_dates.txt") if r["service_id"] in servicos]
    stop_times = [r for r in ler("stop_times.txt") if r["trip_id"] in VIAGENS]
    stop_times.sort(key=lambda r: (VIAGENS.index(r["trip_id"]), int(r["stop_sequence"])))

    amostra = {
        "ofertaVersion": "TUB-2026-v1",
        "fonte": "dados/map/ (GTFS Schedule TUB)",
        "dataServico": "2026-06-15",
        "geradoPor": "scripts/preparar_amostra.py",
        "calendar": calendar,
        "calendar_dates": calendar_dates,
        "trips": trips,
        "stop_times": stop_times,
    }
    SAIDA.write_text(json.dumps(amostra, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(f"Gerado: {SAIDA.relative_to(RAIZ)}")
    print(f"  calendar:       {len(calendar)} linhas (servicos {', '.join(sorted(servicos, key=int))})")
    print(f"  calendar_dates: {len(calendar_dates)} linhas")
    print(f"  trips:          {len(trips)} linhas ({', '.join(r['trip_id'] for r in trips)})")
    for trip_id in VIAGENS:
        n = sum(1 for r in stop_times if r["trip_id"] == trip_id)
        print(f"  stop_times {trip_id:<7} {n} paragens")


if __name__ == "__main__":
    main()