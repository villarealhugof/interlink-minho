import { jsPDF } from 'jspdf';
import autoTable from 'jspdf-autotable';

function descarregarFicheiro(nome, conteudo, tipoMime) {
  const blob = new Blob([conteudo], { type: tipoMime });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = nome;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function escaparCsv(valor) {
  const txt = valor == null ? '' : String(valor);
  if (/[;"\r\n,]/.test(txt)) {
    return `"${txt.replaceAll('"', '""')}"`;
  }
  return txt;
}

function montarCsv(linhas) {
  // Prefixo BOM UTF-8 e separador ';' para abertura imediata em Excel PT sem quebrar acentos
  return '\uFEFF' + linhas.map(cols => cols.map(escaparCsv).join(';')).join('\r\n');
}

function dataPt(iso) {
  if (!iso) return '—';
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? String(iso) : d.toLocaleString('pt-PT', { timeZone: 'Europe/Lisbon' });
}

function slugSeguro(texto) {
  return String(texto || 'relatorio').replace(/[^a-zA-Z0-9_-]+/g, '-').slice(0, 48);
}

/**
 * Exporta o resultado completo de uma análise em CSV (incluindo explicação da oferta,
 * critérios, alternativas, transbordos e justificações).
 */
export function exportarAnaliseCsv(detalhe, estadoSistema) {
  const r = detalhe?.resultado;
  if (!r) return;
  const p = r.pedido || {};
  const exp = r.explicacaoOferta || {};
  const crit = estadoSistema?.criterios || {};

  const linhas = [
    ['InterLink Minho — Relatório de Análise de Transbordos'],
    ['Gerado em', dataPt(new Date().toISOString())],
    ['Identificador da análise', r.analysisId],
    ['Origem', `${p.origemNome || p.origemId} (${p.origemId || ''})`],
    ['Destino', `${p.destinoNome || p.destinoId} (${p.destinoId || ''})`],
    ['Data / Janela', `${p.dataAnalise || ''} · ${p.horaInicio || ''} – ${p.horaFim || ''}`],
    ['Versão da oferta', r.ofertaVersion],
    ['Proveniência', exp.proveniencia || '—'],
    ['Explicação da seleção', exp.resumo || '—'],
    ['Critérios', `v${r.criteriosVersion} (mínimo ${crit.tempoMinimoSeg ?? 120} s; espera prolongada ${r.limiarEsperaProlongadaSeg ?? 1200} s; velocidade pedonal ${crit.velocidadePedonalMps ?? 1.2} m/s)`],
    ['Estado da fonte GTFS', estadoSistema?.gtfs ? `${estadoSistema.gtfs.fonte || ''} (${estadoSistema.gtfs.inicio} a ${estadoSistema.gtfs.fim})` : '—'],
    [],
    [
      'Alternativa', 'Tipo', 'Segmentos / Linhas', 'Partida', 'Chegada',
      'Transbordo', 'Paragem chegada', 'Paragem partida', 'Classificação',
      'Espera prolongada', 'Tempo disponível (s)', 'Tempo pedonal (s)', 'Tempo mínimo (s)', 'Justificação'
    ]
  ];

  for (const alt of r.alternativas || []) {
    const segs = alt.segmentos || [];
    const resumoSegs = segs.map(s => `${s.linhaNomeCurto || s.tripId} (${s.horaPartida}→${s.horaChegada})`).join(' | ');
    const partida = segs[0]?.horaPartida || '';
    const chegada = segs[segs.length - 1]?.horaChegada || '';
    const trs = alt.transbordos || [];

    if (trs.length === 0) {
      linhas.push([
        alt.alternativaId, 'Direta', resumoSegs, partida, chegada,
        '—', '—', '—', 'VIAVEL', 'Não', '', '0', '', 'Ligação direta sem transbordo.'
      ]);
    } else {
      for (const tr of trs) {
        linhas.push([
          alt.alternativaId,
          `${trs.length} transbordo(s)`,
          resumoSegs,
          partida,
          chegada,
          tr.transbordoId || '',
          `${tr.paragemChegadaNome || tr.paragemChegadaId} (${tr.paragemChegadaId})`,
          `${tr.paragemPartidaNome || tr.paragemPartidaId} (${tr.paragemPartidaId})`,
          tr.classificacao || '',
          tr.esperaProlongada ? 'Sim' : 'Não',
          tr.tempoDisponivelSeg ?? '',
          tr.tempoPedonalSeg ?? '',
          tr.tempoMinimoSeg ?? '',
          tr.justificacao || ''
        ]);
      }
    }
  }

  descarregarFicheiro(
    `interlink-analise-${slugSeguro(r.analysisId)}.csv`,
    montarCsv(linhas),
    'text/csv;charset=utf-8'
  );
}

/**
 * Exporta o relatório técnico/académico completo da análise em PDF (jsPDF + autoTable).
 */
export function exportarAnalisePdf(detalhe, estadoSistema) {
  const r = detalhe?.resultado;
  if (!r) return;
  const p = r.pedido || {};
  const exp = r.explicacaoOferta || {};
  const crit = estadoSistema?.criterios || {};

  const doc = new jsPDF({ orientation: 'portrait', unit: 'mm', format: 'a4' });
  doc.setFontSize(15);
  doc.setTextColor(15, 61, 110);
  doc.text('InterLink Minho · Pentágono Urbano', 14, 16);
  doc.setFontSize(11);
  doc.setTextColor(55, 65, 81);
  doc.text('Relatório de Análise de Transbordos (Protótipo M3)', 14, 22);
  doc.setFontSize(8.5);
  doc.setTextColor(107, 114, 128);
  doc.text(`Gerado em ${dataPt(new Date().toISOString())} · Análise ${r.analysisId}`, 14, 27);

  autoTable(doc, {
    startY: 32,
    head: [['Parâmetro', 'Valor']],
    body: [
      ['Percurso', `${p.origemNome || p.origemId} (${p.origemId}) → ${p.destinoNome || p.destinoId} (${p.destinoId})`],
      ['Data e janela horária', `${p.dataAnalise || '—'} · ${p.horaInicio || '—'} – ${p.horaFim || '—'} (máx. ${p.maxTransbordos ?? '—'} transbordo(s))`],
      ['Oferta selecionada', `${r.ofertaVersion} · ${exp.proveniencia || '—'}`],
      ['Explicação da seleção', exp.resumo || '—'],
      ['Critérios aplicados', `v${r.criteriosVersion} · tempo mínimo ${crit.tempoMinimoSeg ?? 120} s · espera prolongada ${r.limiarEsperaProlongadaSeg ?? 1200} s · velocidade pedonal ${crit.velocidadePedonalMps ?? 1.2} m/s`],
      ['Estado da fonte GTFS', estadoSistema?.gtfs ? `${estadoSistema.gtfs.fonte || '—'} · calendário ${estadoSistema.gtfs.inicio} a ${estadoSistema.gtfs.fim}` : '—'],
      ['Persistido em', dataPt(r.persistidoEm)]
    ],
    theme: 'grid',
    headStyles: { fillColor: [15, 94, 168], fontSize: 9 },
    bodyStyles: { fontSize: 8.2, cellPadding: 2.2 },
    columnStyles: { 0: { cellWidth: 46, fontStyle: 'bold' } }
  });

  if (Array.isArray(exp.criteriosAvaliados) && exp.criteriosAvaliados.length > 0) {
    autoTable(doc, {
      startY: doc.lastAutoTable.finalY + 5,
      head: [['Critérios de seleção da oferta GTFS']],
      body: exp.criteriosAvaliados.map(c => [c]),
      theme: 'striped',
      headStyles: { fillColor: [30, 58, 138], fontSize: 8.8 },
      bodyStyles: { fontSize: 8 }
    });
  }

  const linhasAlts = [];
  for (const alt of r.alternativas || []) {
    const segs = alt.segmentos || [];
    const percurso = segs.map(s => `${s.linhaNomeCurto || s.tripId} (${s.horaPartida}–${s.horaChegada})`).join('\n');
    const trs = alt.transbordos || [];
    if (trs.length === 0) {
      linhasAlts.push([alt.alternativaId, percurso, 'Direta', 'VIÁVEL', 'Ligação direta sem transbordo.']);
    } else {
      for (const tr of trs) {
        const tempos = `${tr.tempoDisponivelSeg ?? '—'} s disp. / ${tr.tempoMinimoSeg ?? '—'} s mín.` +
          (tr.tempoPedonalSeg ? ` (${tr.tempoPedonalSeg} s a pé)` : '');
        const cls = tr.classificacao + (tr.esperaProlongada ? ' (espera prolongada)' : '');
        linhasAlts.push([
          alt.alternativaId,
          percurso,
          `${tr.paragemChegadaNome || tr.paragemChegadaId} → ${tr.paragemPartidaNome || tr.paragemPartidaId}\n${tempos}`,
          cls,
          tr.justificacao || '—'
        ]);
      }
    }
  }

  autoTable(doc, {
    startY: doc.lastAutoTable.finalY + 6,
    head: [['Alt.', 'Segmentos', 'Transbordo e tempos', 'Classificação', 'Justificação']],
    body: linhasAlts.length ? linhasAlts : [['—', 'Sem alternativas compatíveis.', '', '', '']],
    theme: 'grid',
    headStyles: { fillColor: [15, 94, 168], fontSize: 8.5 },
    bodyStyles: { fontSize: 7.5, cellPadding: 2 },
    columnStyles: {
      0: { cellWidth: 16 },
      1: { cellWidth: 42 },
      2: { cellWidth: 40 },
      3: { cellWidth: 25 }
    }
  });

  doc.save(`interlink-analise-${slugSeguro(r.analysisId)}.pdf`);
}

/**
 * Exporta o relatório de gestão de dados, estado das fontes, alertas, comparações
 * entre versões e evidências de atualização em CSV.
 */
export function exportarGestaoCsv(dados, estadoSistema) {
  if (!dados) return;
  const linhas = [
    ['InterLink Minho — Relatório de Gestão e Qualidade dos Dados'],
    ['Gerado em', dataPt(new Date().toISOString())],
    [],
    ['ESTADO DAS FONTES'],
    ['Fonte GTFS ativa', dados.gtfs?.fonte || '—'],
    ['Versão ativa', dados.ativa?.versao || '—'],
    ['Calendário ativo', `${dados.ativa?.inicio || ''} a ${dados.ativa?.fim || ''}`],
    ['Última verificação com sucesso', dataPt(dados.gtfs?.verificacao)],
    ['GTFS Realtime (Trip Updates)', estadoSistema?.realtime?.estado || dados.realtime?.estado || '—'],
    ['Captura Realtime', dataPt(estadoSistema?.realtime?.captura || dados.realtime?.captura)],
    []
  ];

  linhas.push(['ALERTAS DE QUALIDADE DOS DADOS']);
  linhas.push(['Gravidade', 'Código', 'Título', 'Descrição', 'Detalhe']);
  for (const a of dados.alertasQualidade || []) {
    linhas.push([a.gravidade, a.codigo, a.titulo, a.descricao, a.detalhe || '']);
  }
  linhas.push([]);

  if (dados.comparacao?.ficheiros?.length) {
    linhas.push(['COMPARAÇÃO DE FICHEIROS GTFS (REFERÊNCIA → ATIVA)']);
    linhas.push(['Ficheiro', 'Estado', 'Referência', 'Ativa', 'Adicionados', 'Removidos', 'Alterados', 'SHA-256 Ativa']);
    for (const f of dados.comparacao.ficheiros) {
      linhas.push([f.nome, f.estado, f.antes, f.depois, f.adicionados ?? 0, f.eliminados ?? 0, f.alterados ?? 0, f.hashDepois || '']);
    }
    linhas.push([]);
  }

  linhas.push(['EVIDÊNCIAS DE ATUALIZAÇÃO (HISTÓRICO)']);
  linhas.push(['Data (Lisboa)', 'Resultado', 'Versão', 'Fonte', 'Recurso', 'Motivo']);
  for (const h of dados.historico || []) {
    linhas.push([dataPt(h.instante), h.resultado, h.versao, h.fonte || '', h.recurso || '', h.motivo || '']);
  }

  descarregarFicheiro(
    `interlink-gestao-dados-${slugSeguro(dados.ativa?.versao)}.csv`,
    montarCsv(linhas),
    'text/csv;charset=utf-8'
  );
}

/**
 * Exporta o relatório de gestão de dados, alertas, comparação entre versões e
 * evidências de atualização em PDF.
 */
export function exportarGestaoPdf(dados, estadoSistema) {
  if (!dados) return;
  const rt = estadoSistema?.realtime || dados.realtime || {};

  const doc = new jsPDF({ orientation: 'portrait', unit: 'mm', format: 'a4' });
  doc.setFontSize(15);
  doc.setTextColor(15, 61, 110);
  doc.text('InterLink Minho · Pentágono Urbano', 14, 16);
  doc.setFontSize(11);
  doc.setTextColor(55, 65, 81);
  doc.text('Relatório de Fontes, Qualidade dos Dados e Evidências de Atualização', 14, 22);
  doc.setFontSize(8.5);
  doc.setTextColor(107, 114, 128);
  doc.text(`Gerado em ${dataPt(new Date().toISOString())}`, 14, 27);

  const fontesResumo = dados.gtfs?.fontes
    ? Object.entries(dados.gtfs.fontes).map(([k, v]) => `${k}: ${v}`).join('\n')
    : '—';

  autoTable(doc, {
    startY: 32,
    head: [['Estado das fontes e versão ativa', 'Detalhe']],
    body: [
      ['Versão ativa', `${dados.ativa?.versao || '—'} (${dados.gtfs?.fonte || '—'})`],
      ['Calendário ativo', `${dados.ativa?.inicio || '—'} a ${dados.ativa?.fim || '—'} · ${dados.gtfs?.cobreHoje ? 'Cobre hoje' : 'Sem cobertura hoje'}`],
      ['Dimensão da oferta', `${dados.ativa?.paragens ?? 0} paragens · ${dados.ativa?.linhas ?? 0} linhas · ${dados.ativa?.viagens ?? 0} viagens · ${dados.ativa?.horarios ?? 0} horários`],
      ['Fontes consultadas', fontesResumo],
      ['Última verificação GTFS', `${dataPt(dados.gtfs?.verificacao)} (tentativa: ${dataPt(dados.gtfs?.tentativa)})`],
      ['GTFS Realtime (Trip Updates)', `${rt.estado || '—'} · captura ${dataPt(rt.captura)} · limite ${rt.limiteSeg ?? 90} s`]
    ],
    theme: 'grid',
    headStyles: { fillColor: [15, 94, 168], fontSize: 9 },
    bodyStyles: { fontSize: 8.2, cellPadding: 2.2 },
    columnStyles: { 0: { cellWidth: 50, fontStyle: 'bold' } }
  });

  const alertas = dados.alertasQualidade || [];
  autoTable(doc, {
    startY: doc.lastAutoTable.finalY + 6,
    head: [['Gravidade', 'Alerta de qualidade', 'Descrição e detalhe']],
    body: alertas.length
      ? alertas.map(a => [a.gravidade, a.titulo, `${a.descricao}${a.detalhe ? '\n' + a.detalhe : ''}`])
      : [['OK', 'Sem alertas ativos', 'Todos os indicadores de qualidade encontram-se regulares.']],
    theme: 'grid',
    headStyles: { fillColor: [180, 83, 9], fontSize: 8.8 },
    bodyStyles: { fontSize: 8 },
    columnStyles: { 0: { cellWidth: 24, fontStyle: 'bold' }, 1: { cellWidth: 45 } }
  });

  if (dados.comparacao?.ficheiros?.length) {
    autoTable(doc, {
      startY: doc.lastAutoTable.finalY + 6,
      head: [['Ficheiro GTFS', 'Estado', 'Ref.', 'Ativa', '+Adic.', '-Rem.', '~Alt.']],
      body: dados.comparacao.ficheiros.map(f => [
        f.nome, f.estado, f.antes ?? 0, f.depois ?? 0,
        f.adicionados ?? 0, f.eliminados ?? 0, f.alterados ?? 0
      ]),
      theme: 'striped',
      headStyles: { fillColor: [15, 94, 168], fontSize: 8.5 },
      bodyStyles: { fontSize: 7.8 }
    });
  }

  const historico = (dados.historico || []).slice(0, 20);
  autoTable(doc, {
    startY: doc.lastAutoTable.finalY + 6,
    head: [['Data (Lisboa)', 'Resultado', 'Versão', 'Fonte / Recurso / Motivo']],
    body: historico.length
      ? historico.map(h => [
          dataPt(h.instante),
          h.resultado,
          String(h.versao || '').slice(0, 20),
          [h.fonte, h.recurso, h.motivo].filter(Boolean).join(' · ') || '—'
        ])
      : [['—', 'Sem registos', '—', 'Ainda não foram registadas verificações.']],
    theme: 'grid',
    headStyles: { fillColor: [30, 58, 138], fontSize: 8.5 },
    bodyStyles: { fontSize: 7.6 }
  });

  doc.save(`interlink-gestao-dados-${slugSeguro(dados.ativa?.versao)}.pdf`);
}
