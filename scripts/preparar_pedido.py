"""Emite uma MSG01 de demonstração para stdout."""
from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
from uuid import uuid4

pasta = Path(__file__).resolve().parents[1]
pedido = json.loads((pasta / 'exemplos/186-16/MSG01.json').read_text(encoding='utf-8'))
agora = datetime.now(timezone.utc).replace(microsecond=0)
pedido.update(
    analysisId=str(uuid4()),
    messageId=str(uuid4()),
    timestamp=agora.isoformat().replace('+00:00', 'Z'),
    deadlineAt=(agora + timedelta(seconds=60)).isoformat().replace('+00:00', 'Z'),
)
print(json.dumps(pedido, indent=2, ensure_ascii=False))
