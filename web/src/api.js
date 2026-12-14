async function pedidoJson(url, options = {}) {
  const headers = {
    Accept: 'application/json',
    ...(options.body ? { 'Content-Type': 'application/json' } : {}),
    ...(options.headers || {})
  };

  const resp = await fetch(url, { ...options, headers });
  const texto = await resp.text();
  let dados = null;
  if (texto) {
    try {
      dados = JSON.parse(texto);
    } catch {
      dados = { erro: texto };
    }
  }

  if (!resp.ok) {
    const msg = (dados && dados.erro) ? dados.erro : `Erro HTTP ${resp.status}`;
    throw new Error(msg);
  }
  return dados;
}

export const api = {
  obterEstado() {
    return pedidoJson('/api/estado');
  },
  listarParagens(q = '', limit = 500) {
    const params = new URLSearchParams();
    if (q) params.set('q', q);
    params.set('limit', String(limit));
    return pedidoJson(`/api/paragens?${params.toString()}`);
  },
  listarAnalises() {
    return pedidoJson('/api/analises');
  },
  obterDetalheAnalise(analysisId) {
    return pedidoJson(`/api/analises/${encodeURIComponent(analysisId)}`);
  },
  submeterAnalise(payload) {
    return pedidoJson('/api/analises', {
      method: 'POST',
      body: JSON.stringify(payload)
    });
  },
  obterRealtime() {
    return pedidoJson('/api/realtime');
  },
  reavaliarRealtime(cenario = 'TODOS') {
    return pedidoJson('/api/realtime/reavaliar', {
      method: 'POST',
      body: JSON.stringify({ cenario })
    });
  },
  obterDiagnostico() {
    return pedidoJson('/api/diagnostico');
  },
  simularT03(analysisId = '') {
    return pedidoJson('/api/diagnostico/simular-t03', {
      method: 'POST',
      body: JSON.stringify(analysisId ? { analysisId } : {})
    });
  },
  simularT05() {
    return pedidoJson('/api/diagnostico/simular-t05', {
      method: 'POST',
      body: JSON.stringify({})
    });
  },
  simularEnvelopeDanificado() {
    return pedidoJson('/api/diagnostico/simular-danificado', {
      method: 'POST',
      body: JSON.stringify({})
    });
  }
};

export function formatarDuracaoSeg(seg) {
  if (seg === null || seg === undefined || Number.isNaN(Number(seg))) return '—';
  const n = Number(seg);
  const sinal = n < 0 ? '-' : '';
  const abs = Math.abs(n);
  const min = Math.floor(abs / 60);
  const rem = abs % 60;
  if (min === 0) return `${sinal}${rem} s`;
  return `${sinal}${min} min ${String(rem).padStart(2, '0')} s (${n > 0 ? '+' : ''}${n} s)`;
}

export function formatarDataHoraCurta(iso) {
  if (!iso) return '—';
  try {
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return iso;
    return d.toLocaleString('pt-PT', {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit'
    });
  } catch {
    return iso;
  }
}

export function classeEstadoAnalise(estado) {
  switch (estado) {
    case 'Concluída':
    case 'CONCLUIDA':
      return 'badge-viable';
    case 'Expirada':
    case 'EXPIRADA':
    case 'Falhada':
    case 'FALHADA':
      return 'badge-danger';
    case 'A persistir':
    case 'A_PERSISTIR':
    case 'Em processamento':
    case 'EM_PROCESSAMENTO':
      return 'badge-primary';
    default:
      return 'badge-warning';
  }
}

export function classeClassificacao(classificacao, esperaProlongada = false) {
  if (classificacao === 'INVIAVEL') return 'badge-danger';
  if (classificacao === 'NAO_AVALIAVEL') return 'badge-warning';
  if (classificacao === 'VIAVEL' && esperaProlongada) return 'badge-warning';
  if (classificacao === 'VIAVEL') return 'badge-viable';
  return 'badge-neutral';
}
