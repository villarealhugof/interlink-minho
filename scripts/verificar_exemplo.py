"""Confere os exemplos do relatório sem depender do protótipo."""
import json
from pathlib import Path

pasta = Path(__file__).resolve().parents[1] / 'exemplos/186-16'
mensagens = [json.loads((pasta / f'MSG{i:02}.json').read_text(encoding='utf-8')) for i in range(1, 6)]
pedido = mensagens[0]
anterior = None
for i, msg in enumerate(mensagens, 1):
    assert msg['sequenceNumber'] == i and msg['causationId'] == anterior, f'MSG{i}: cadeia inválida'
    for campo in ('analysisId', 'deadlineAt', 'ofertaVersion', 'criteriosVersion', 'schemaVersion'):
        assert msg[campo] == pedido[campo], campo
    if i > 1:
        assert msg['payload']['pedido'] == pedido['payload']
    anterior = msg['messageId']
assert len({m['messageId'] for m in mensagens}) == 5
direta, composta = mensagens[-1]['payload']['alternativas']
assert [s['tripId'] for s in direta['segmentos']] == ['14_1'] and direta['transbordos'] == []
assert [s['tripId'] for s in composta['segmentos']] == ['14_1', '96_5']
tr = composta['transbordos'][0]
assert tr['paragemChegadaId'] == tr['paragemPartidaId'] == '275'
assert tr['tempoDisponivelSeg'] == 900 and tr['classificacao'] == 'VIAVEL'
assert tr['esperaProlongada'] is False
print('Exemplos coerentes: cinco mensagens, duas alternativas e transbordo viável de 900 s.')
