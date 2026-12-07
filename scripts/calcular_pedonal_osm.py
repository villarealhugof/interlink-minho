"""Calcula tempos pedonais reais entre paragens da TUB via OpenStreetMap (OSRM foot).

Lê as coordenadas oficiais de dados/map/stops.txt, identifica as paragens vizinhas
dentro de um raio configurável em torno das paragens-alvo (por omissão: 275 — Carmo/Mercado),
consulta a distância real pelas ruas/passeios no OSRM e calcula o tempo a pé através da
velocidade média pedonal (por omissão: 1,2 m/s ≈ 4,3 km/h).

Grava o resultado em dados/geografia_pedonal.json para que o filtro COMP04/B3 corra
100% offline e de forma reproduzível. Nunca estima percursos por linha reta quando o
mapa não devolve rota válida.
"""
import argparse
import csv
import datetime
import json
import math
import time
import urllib.error
import urllib.request
from pathlib import Path

# Velocidade média pedonal conservadora em planeamento de transportes públicos (m/s)
VELOCIDADE_MEDIA_PADRAO_MPS = 1.2

# URL público do serviço OSRM dedicado a percursos a pé (routed-foot) sobre dados OpenStreetMap
OSRM_FOOT_URL = "https://routing.openstreetmap.de/routed-foot/route/v1/foot/{lon1},{lat1};{lon2},{lat2}?overview=false"


def distancia_haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """Calcula a distância em linha reta (metros) apenas para pré-filtrar paragens vizinhas."""
    raio_terra_m = 6371000.0
    phi1, phi2 = math.radians(lat1), math.radians(lat2)
    dphi = math.radians(lat2 - lat1)
    dlambda = math.radians(lon2 - lon1)
    a = math.sin(dphi / 2) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(dlambda / 2) ** 2
    return 2 * raio_terra_m * math.atan2(math.sqrt(a), math.sqrt(1 - a))


def carregar_paragens(caminho_stops: Path) -> dict[str, dict]:
    """Carrega stop_id, stop_name, stop_lat e stop_lon a partir de dados/map/stops.txt."""
    paragens: dict[str, dict] = {}
    with caminho_stops.open(encoding="utf-8-sig", newline="") as f:
        for linha in csv.DictReader(f):
            stop_id = linha["stop_id"].strip()
            lat_txt = linha.get("stop_lat", "").strip()
            lon_txt = linha.get("stop_lon", "").strip()
            if not stop_id or not lat_txt or not lon_txt:
                continue
            paragens[stop_id] = {
                "stop_id": stop_id,
                "stop_name": linha.get("stop_name", "").strip(),
                "lat": float(lat_txt),
                "lon": float(lon_txt),
            }
    return paragens


def consultar_distancia_osm_m(origem: dict, destino: dict, timeout_s: float = 10.0) -> float | None:
    """Consulta a distância pedonal real (em metros) pelas ruas do OpenStreetMap via OSRM.

    Devolve None se o serviço não encontrar rota válida (sem recorrer a linha reta).
    """
    url = OSRM_FOOT_URL.format(
        lon1=origem["lon"],
        lat1=origem["lat"],
        lon2=destino["lon"],
        lat2=destino["lat"],
    )
    req = urllib.request.Request(url, headers={"User-Agent": "InterLink-Minho-M3/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=timeout_s) as resp:
            dados = json.loads(resp.read().decode("utf-8"))
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as exc:
        print(f"  [AVISO] Falha OSRM {origem['stop_id']} -> {destino['stop_id']}: {exc}")
        return None

    if dados.get("code") != "Ok" or not dados.get("routes"):
        return None
    return float(dados["routes"][0]["distance"])


def main() -> None:
    parser = argparse.ArgumentParser(
        description="Pré-calcula percursos pedonais reais (OSM/OSRM) para dados/geografia_pedonal.json."
    )
    parser.add_argument(
        "--paragens",
        nargs="+",
        default=["275"],
        help="Lista de stop_id âncora para procurar paragens vizinhas (por omissão: 275).",
    )
    parser.add_argument(
        "--raio-m",
        type=float,
        default=300.0,
        help="Raio máximo de pré-seleção de paragens vizinhas em metros (por omissão: 300 m).",
    )
    parser.add_argument(
        "--velocidade-mps",
        type=float,
        default=VELOCIDADE_MEDIA_PADRAO_MPS,
        help="Velocidade média pedonal em m/s (por omissão: 1.2 m/s ≈ 4,3 km/h).",
    )
    parser.add_argument(
        "--max-distancia-real-m",
        type=float,
        default=500.0,
        help="Distância máxima real pelas ruas em metros para aceitar um transbordo pedonal (por omissão: 500 m).",
    )
    args = parser.parse_args()

    raiz = Path(__file__).resolve().parents[1]
    caminho_stops = raiz / "dados" / "map" / "stops.txt"
    caminho_saida = raiz / "dados" / "geografia_pedonal.json"

    paragens = carregar_paragens(caminho_stops)
    pares_a_calcular: list[tuple[dict, dict]] = []
    vistos: set[tuple[str, str]] = set()

    for ancora_id in args.paragens:
        if ancora_id not in paragens:
            raise SystemExit(f"Paragem âncora '{ancora_id}' não encontrada em {caminho_stops}.")
        ancora = paragens[ancora_id]
        vizinhas = [
            p for p in paragens.values()
            if p["stop_id"] != ancora_id
            and distancia_haversine_m(ancora["lat"], ancora["lon"], p["lat"], p["lon"]) <= args.raio_m
        ]
        vizinhas.sort(key=lambda p: distancia_haversine_m(ancora["lat"], ancora["lon"], p["lat"], p["lon"]))
        print(f"Paragem âncora {ancora_id} ({ancora['stop_name']}): {len(vizinhas)} paragens vizinhas num raio de {args.raio_m:.0f} m.")

        for v in vizinhas:
            for o, d in ((ancora, v), (v, ancora)):
                chave = (o["stop_id"], d["stop_id"])
                if chave not in vistos:
                    vistos.add(chave)
                    pares_a_calcular.append((o, d))

    agora_utc = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")
    percursos: list[dict] = []

    for origem, destino in pares_a_calcular:
        distancia_m = consultar_distancia_osm_m(origem, destino)
        if distancia_m is None:
            continue
        if distancia_m > args.max_distancia_real_m:
            print(
                f"  [IGNORADO > {args.max_distancia_real_m:.0f} m] "
                f"{origem['stop_id']} ({origem['stop_name']}) -> {destino['stop_id']} ({destino['stop_name']}): "
                f"{distancia_m:.1f} m"
            )
            time.sleep(0.25)
            continue
        tempo_pedonal_seg = math.ceil(distancia_m / args.velocidade_mps)
        percursos.append(
            {
                "paragemOrigemId": origem["stop_id"],
                "paragemOrigemNome": origem["stop_name"],
                "paragemDestinoId": destino["stop_id"],
                "paragemDestinoNome": destino["stop_name"],
                "distanciaMetros": round(distancia_m, 1),
                "velocidadeMediaMps": args.velocidade_mps,
                "tempoPedonalSeg": tempo_pedonal_seg,
                "verificavel": True,
                "fonte": "OSM-OSRM-foot",
                "calculadoEm": agora_utc,
            }
        )
        print(
            f"  {origem['stop_id']} ({origem['stop_name']}) -> {destino['stop_id']} ({destino['stop_name']}): "
            f"{distancia_m:.1f} m -> {tempo_pedonal_seg} s"
        )
        # Pequena pausa para respeitar o serviço público OSRM
        time.sleep(0.25)

    documento = {
        "descricao": "Informação geográfica e percursos pedonais verificáveis entre paragens (COMP08 / DGeografia).",
        "fonteId": "OSM-OSRM-foot",
        "mesmaParagemTempoPedonalSeg": 0,
        "velocidadeMediaPadraoMps": args.velocidade_mps,
        "notas": (
            "Quando paragemChegadaId é igual a paragemPartidaId assume-se 0 s de deslocação pedonal verificável. "
            "Entre paragens diferentes, os percursos abaixo foram pré-calculados a partir das coordenadas oficiais "
            "de dados/map/stops.txt usando rotas pedonais reais do OpenStreetMap (OSRM foot) divididas pela velocidade "
            "média pedonal configurada. A ausência de registo para um par diferente sinaliza lacuna de dados (NAO_AVALIAVEL)."
        ),
        "percursos": percursos,
    }

    caminho_saida.write_text(json.dumps(documento, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"\nGravados {len(percursos)} percursos verificáveis em {caminho_saida}.")


if __name__ == "__main__":
    main()
