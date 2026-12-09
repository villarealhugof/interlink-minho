"""Indica que servicos GTFS operam numa data.

Apenas leitura. Para a data indicada, aplica as regras GTFS:
  1. calendar.txt: o servico opera se a data estiver entre start_date e
     end_date e o dia da semana estiver a 1;
  2. calendar_dates.txt: exception_type=1 acrescenta o servico nessa data,
     exception_type=2 retira-o.

"""
import csv
import sys
from datetime import date
from pathlib import Path

PASTA = Path(__file__).resolve().parent.parent / "dados" / "map"
DIAS = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"]


def ler(nome):
    with open(PASTA / nome, newline="", encoding="utf-8-sig") as f:
        return list(csv.DictReader(f))


def main():
    if len(sys.argv) != 2:
        print("Uso: python3 scripts/servicos_por_data.py AAAA-MM-DD")
        return 2
    dia = date.fromisoformat(sys.argv[1])
    aaaammdd = dia.strftime("%Y%m%d")
    nome_dia = DIAS[dia.weekday()]

    calendario = ler("calendar.txt")
    excecoes = [r for r in ler("calendar_dates.txt") if r["date"] == aaaammdd]
    viagens_por_servico = {}
    for r in ler("trips.txt"):
        viagens_por_servico[r["service_id"]] = viagens_por_servico.get(r["service_id"], 0) + 1

    inicio = min(r["start_date"] for r in calendario)
    fim = max(r["end_date"] for r in calendario)
    print(f"Data: {dia} ({nome_dia})")
    print(f"Validade de calendar.txt: {inicio} a {fim}"
          + ("" if inicio <= aaaammdd <= fim else "  -> DATA FORA DA VALIDADE"))

    ativos = set()
    print("\nServico  dia da semana  dentro da validade  resultado        viagens")
    for r in sorted(calendario, key=lambda r: int(r["service_id"])):
        no_dia = r[nome_dia] == "1"
        na_validade = r["start_date"] <= aaaammdd <= r["end_date"]
        ativo = no_dia and na_validade
        if ativo:
            ativos.add(r["service_id"])
        print(f"  {r['service_id']:<6} {'sim' if no_dia else 'nao':<14} {'sim' if na_validade else 'nao':<18} "
              f"{'ATIVO' if ativo else 'inativo':<16} {viagens_por_servico.get(r['service_id'], 0)}")

    print(f"\nExcecoes em calendar_dates.txt para {aaaammdd}: {len(excecoes)}")
    for r in excecoes:
        if r["exception_type"] == "1":
            ativos.add(r["service_id"])
            print(f"  servico {r['service_id']}: acrescentado (exception_type=1)")
        elif r["exception_type"] == "2":
            ativos.discard(r["service_id"])
            print(f"  servico {r['service_id']}: retirado (exception_type=2)")

    total = sum(viagens_por_servico.get(s, 0) for s in ativos)
    print(f"\nServicos ativos: {', '.join(sorted(ativos, key=int)) or 'nenhum'}  ({total} viagens)")
    return 0


if __name__ == "__main__":
    sys.exit(main())