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
  compararZip(ficheiro) {
    return pedidoJson('/api/gtfs/comparar', {
      method: 'POST', headers: { 'Content-Type': 'application/zip' }, body: ficheiro
    });
  },
  gestaoGtfs(comparar = '') {
    return pedidoJson('/api/gtfs?comparar=' + encodeURIComponent(comparar));
  },
  atualidadeAnalise(id) {
    return pedidoJson('/api/gtfs/avaliacao?id=' + encodeURIComponent(id));
  },
  reavaliarOferta(id) {
    return pedidoJson('/api/gtfs/reavaliar', { method: 'POST', body: JSON.stringify({ id }) });
  },
  verificarGtfs() {
    return pedidoJson('/api/gtfs/verificar', { method: 'POST' });
  },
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
  obterMapaAnalise(analysisId, alternativaId = '') {
    const params = alternativaId ? `?alternativa=${encodeURIComponent(alternativaId)}` : '';
    return pedidoJson(`/api/analises/${encodeURIComponent(analysisId)}/mapa${params}`);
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

/** Normaliza texto removendo diacríticos para pesquisa tolerante a acentos. */
export function normalizarTextoPesquisa(texto) {
  return String(texto || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .trim();
}

/** Converte hora GTFS (suporta >= 24:00:00) para segundos desde 00:00:00. */
export function segundosDeHoraGtfs(hms) {
  if (!hms) return null;
  const partes = String(hms).trim().split(':').map(Number);
  if (partes.length < 2 || partes.some(Number.isNaN)) return null;
  const h = partes[0];
  const m = partes[1];
  const s = partes[2] || 0;
  return h * 3600 + m * 60 + s;
}

/** Formata duração legível preservando segundos quando diferentes de zero (ex.: "3 min 12 s", "21 min", "-13 min 53 s"). */
export function formatarDuracaoHumana(seg, { incluirSegundosExatos = false } = {}) {
  if (seg === null || seg === undefined || Number.isNaN(Number(seg))) return 'Indisponível';
  const n = Number(seg);
  const sinal = n < 0 ? '-' : '';
  const abs = Math.abs(n);
  const horas = Math.floor(abs / 3600);
  const min = Math.floor((abs % 3600) / 60);
  const rem = abs % 60;

  let texto = '';
  if (horas > 0) {
    texto = `${sinal}${horas} h`;
    if (min > 0) texto += ` ${min} min`;
    if (rem > 0) texto += ` ${rem} s`;
  } else if (min > 0) {
    texto = rem > 0 ? `${sinal}${min} min ${rem} s` : `${sinal}${min} min`;
  } else {
    texto = `${sinal}${rem} s`;
  }

  if (incluirSegundosExatos && (horas > 0 || min > 0)) {
    return `${texto} (${n} s)`;
  }
  return texto;
}

/** Formata duração com segundos explícitos (compatível com chamadas existentes). */
export function formatarDuracaoSeg(seg) {
  return formatarDuracaoHumana(seg, { incluirSegundosExatos: true });
}

/** Formata data YYYY-MM-DD em DD/MM/YYYY. */
export function formatarDataPt(isoDate) {
  if (!isoDate) return '—';
  const m = String(isoDate).match(/^(\d{4})-(\d{2})-(\d{2})$/);
  if (!m) return String(isoDate);
  return `${m[3]}/${m[2]}/${m[1]}`;
}

/** Formata janela horária curta (remove :00 finais apenas quando ambos terminam em :00). */
export function formatarJanelaHoraria(inicio, fim) {
  if (!inicio && !fim) return '—';
  const limpar = h => {
    const s = String(h || '');
    return s.endsWith(':00') && s.length === 8 ? s.slice(0, 5) : s;
  };
  return `${limpar(inicio)} às ${limpar(fim)}`;
}

/** Formata timestamp ISO em formato português tabular. */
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

/** Devolve a variante semântica de StatusBadge para estados de análise. */
export function varianteEstadoAnalise(estado) {
  switch (estado) {
    case 'Concluída':
    case 'CONCLUIDA':
      return 'viable';
    case 'Expirada':
    case 'EXPIRADA':
    case 'Falhada':
    case 'FALHADA':
      return 'danger';
    case 'A persistir':
    case 'A_PERSISTIR':
    case 'Em processamento':
    case 'EM_PROCESSAMENTO':
      return 'primary';
    default:
      return 'warning';
  }
}

/** Devolve a variante semântica de StatusBadge para classificações de transbordo. */
export function varianteClassificacao(classificacao, esperaProlongada = false) {
  if (classificacao === 'INVIAVEL') return 'danger';
  if (classificacao === 'NAO_AVALIAVEL') return 'warning';
  if (classificacao === 'VIAVEL' && esperaProlongada) return 'warning';
  if (classificacao === 'VIAVEL') return 'viable';
  return 'neutral';
}

/** Devolve etiqueta legível em português para uma classificação técnica. */
export function rotuloClassificacao(classificacao, esperaProlongada = false) {
  if (classificacao === 'VIAVEL') {
    return esperaProlongada ? 'Viável (espera prolongada)' : 'Viável';
  }
  if (classificacao === 'INVIAVEL') return 'Inviável';
  if (classificacao === 'NAO_AVALIAVEL') return 'Não avaliável';
  return 'Indisponível';
}

/** Mantidos por retrocompatibilidade caso sejam importados externamente. */
export function classeEstadoAnalise(estado) {
  return `status-${varianteEstadoAnalise(estado)}`;
}

export function classeClassificacao(classificacao, esperaProlongada = false) {
  return `status-${varianteClassificacao(classificacao, esperaProlongada)}`;
}
