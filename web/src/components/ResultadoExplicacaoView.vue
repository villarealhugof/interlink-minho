<script setup>
import { ref, computed, watch, onMounted } from 'vue';
import { api, classeClassificacao, formatarDuracaoSeg, formatarDataHoraCurta } from '../api.js';

const props = defineProps({
  selectedAnalysisId: { type: String, default: '' }
});

const emit = defineEmits(['selecionar-analise', 'ir-nova-analise']);

const analisesConcluidas = ref([]);
const idAtivo = ref('');
const detalhe = ref(null);
const carregando = ref(false);
const erro = ref('');
const mostrarMsg05 = ref(false);

function segundosDeHora(hms) {
  if (!hms) return 0;
  const partes = String(hms).split(':').map(Number);
  return (partes[0] || 0) * 3600 + (partes[1] || 0) * 60 + (partes[2] || 0);
}

function duracaoTotalAlternativa(alt) {
  const segs = alt?.segmentos || [];
  if (segs.length === 0) return null;
  const ini = segundosDeHora(segs[0].horaPartida);
  const fim = segundosDeHora(segs[segs.length - 1].horaChegada);
  return fim >= ini ? fim - ini : null;
}

function resumoAlternativa(alt) {
  const trs = alt?.transbordos || [];
  if (trs.length === 0) {
    return {
      label: 'LIGAÇÃO DIRETA · VIAVEL',
      badgeClass: 'badge-viable',
      cardClass: 'viable'
    };
  }
  if (trs.some(t => t.classificacao === 'INVIAVEL')) {
    return {
      label: 'INVIAVEL',
      badgeClass: 'badge-danger-solid',
      cardClass: 'danger'
    };
  }
  if (trs.some(t => t.classificacao === 'NAO_AVALIAVEL')) {
    return {
      label: 'NAO_AVALIAVEL (LACUNA DE DADOS)',
      badgeClass: 'badge-warning-solid',
      cardClass: 'warning'
    };
  }
  if (trs.some(t => t.esperaProlongada)) {
    return {
      label: 'VIAVEL · ESPERA PROLONGADA',
      badgeClass: 'badge-warning-solid',
      cardClass: 'warning'
    };
  }
  return {
    label: 'VIAVEL',
    badgeClass: 'badge-viable',
    cardClass: 'viable'
  };
}

function larguraBarraTransbordo(tr) {
  const disp = Math.max(0, Number(tr.tempoDisponivelSeg || 0));
  const teto = Math.max(1500, Number(tr.limiarEsperaProlongadaSeg || 1200) * 1.25, disp);
  return `${Math.min(100, Math.round((disp / teto) * 100))}%`;
}

function corBarraTransbordo(tr) {
  if (tr.classificacao === 'INVIAVEL') return 'var(--c-danger)';
  if (tr.classificacao === 'NAO_AVALIAVEL' || tr.esperaProlongada) return 'var(--c-warning)';
  return 'var(--c-viable)';
}

const fontesConsolidadas = computed(() => {
  const r = detalhe.value?.resultado;
  if (!r) return [];
  const set = new Set();
  if (r.ofertaVersion) set.add(r.ofertaVersion);
  if (r.criteriosVersion) set.add(`CRITERIOS-${r.criteriosVersion}`);
  for (const alt of r.alternativas || []) {
    for (const tr of alt.transbordos || []) {
      for (const f of tr.fontes || []) set.add(f);
    }
  }
  return Array.from(set);
});

const metricasResultado = computed(() => {
  const alts = detalhe.value?.resultado?.alternativas || [];
  let diretas = 0;
  let comTransbordo = 0;
  let trViaveis = 0;
  let trInviaveisOuLacuna = 0;

  for (const a of alts) {
    const trs = a.transbordos || [];
    if (trs.length === 0) diretas++;
    else comTransbordo++;
    for (const t of trs) {
      if (t.classificacao === 'VIAVEL') trViaveis++;
      else trInviaveisOuLacuna++;
    }
  }
  return { total: alts.length, diretas, comTransbordo, trViaveis, trInviaveisOuLacuna };
});

async function carregarListaEDetalhe() {
  carregando.value = true;
  erro.value = '';
  try {
    const listaResp = await api.listarAnalises();
    const concluidas = (listaResp.analises || []).filter(a => a.estadoCodigo === 'CONCLUIDA');
    analisesConcluidas.value = concluidas;

    let alvo = props.selectedAnalysisId || idAtivo.value;
    if (!alvo && concluidas.length > 0) {
      alvo = concluidas[0].analysisId;
    }

    if (alvo) {
      idAtivo.value = alvo;
      emit('selecionar-analise', alvo);
      detalhe.value = await api.obterDetalheAnalise(alvo);
    } else {
      detalhe.value = null;
    }
  } catch (e) {
    erro.value = e.message || 'Erro ao carregar resultado da análise.';
  } finally {
    carregando.value = false;
  }
}

async function aoMudarSelecao() {
  if (!idAtivo.value) return;
  carregando.value = true;
  erro.value = '';
  try {
    emit('selecionar-analise', idAtivo.value);
    detalhe.value = await api.obterDetalheAnalise(idAtivo.value);
  } catch (e) {
    erro.value = e.message || 'Não foi possível obter o resultado selecionado.';
  } finally {
    carregando.value = false;
  }
}

watch(
  () => props.selectedAnalysisId,
  novoId => {
    if (novoId && novoId !== idAtivo.value) {
      idAtivo.value = novoId;
      aoMudarSelecao();
    }
  }
);

onMounted(carregarListaEDetalhe);
</script>

<template>
  <div style="display: flex; flex-direction: column; gap: 20px">
    <!-- Barra Seletora de Análise Concluída -->
    <section class="card" style="padding: 15px 20px">
      <div style="display: flex; align-items: center; justify-content: space-between; gap: 14px; flex-wrap: wrap">
        <div style="display: flex; align-items: center; gap: 12px; flex: 1 1 420px">
          <label for="seletor-analise" style="font-weight: 700; font-size: 13px; white-space: nowrap">
            Análise Persistida (COMP06):
          </label>
          <select
            v-if="analisesConcluidas.length > 0"
            id="seletor-analise"
            v-model="idAtivo"
            class="form-control mono"
            style="max-width: 560px"
            @change="aoMudarSelecao"
          >
            <option v-for="a in analisesConcluidas" :key="a.analysisId" :value="a.analysisId">
              {{ a.analysisId }} · {{ a.pedido?.origemId }} ({{ a.pedido?.origemNome || 'Origem' }}) →
              {{ a.pedido?.destinoId }} ({{ a.pedido?.destinoNome || 'Destino' }}) · {{ a.pedido?.dataAnalise }}
            </option>
          </select>
          <span v-else style="color: var(--c-muted); font-size: 13px">
            Ainda não existem análises no estado Concluída.
          </span>
        </div>

        <div style="display: flex; gap: 8px">
          <button type="button" class="btn btn-outline btn-sm" @click="carregarListaEDetalhe">
            ↻ Recarregar
          </button>
          <button type="button" class="btn btn-primary btn-sm" @click="emit('ir-nova-analise')">
            + Submeter Nova Análise
          </button>
        </div>
      </div>
    </section>

    <div v-if="erro" class="alert-banner error">{{ erro }}</div>

    <!-- Estado vazio -->
    <section
      v-if="!carregando && !detalhe?.resultado"
      class="card"
      style="text-align: center; padding: 44px 24px"
    >
      <h2 class="card-title" style="font-size: 18px">Nenhum resultado concluído selecionado</h2>
      <p style="color: var(--c-muted); max-width: 520px; margin: 8px auto 18px">
        Submeta primeiro o caso de referência <strong>186 → 16</strong> no separador
        <em>Nova Análise</em> para visualizar as alternativas diretas e com transbordo, tempos disponíveis e justificações.
      </p>
      <button type="button" class="btn btn-primary" @click="emit('ir-nova-analise')">
        Ir para Nova Análise (186 → 16) →
      </button>
    </section>

    <template v-if="detalhe?.resultado">
      <!-- Selo Obrigatório de Oferta Planeada (RB06) e Proveniência (RB07) -->
      <section class="seal-banner">
        <div style="max-width: 680px">
          <div class="seal-tag">
            <span>●</span>
            <span>Selo RB06 · Oferta Estática Planeada (GTFS Schedule)</span>
          </div>
          <h2 style="color: #FFFFFF; font-size: 18px">
            {{ detalhe.resultado.pedido?.origemNome || detalhe.resultado.pedido?.origemId }}
            <span class="mono" style="opacity: 0.82">(#{{ detalhe.resultado.pedido?.origemId }})</span>
            →
            {{ detalhe.resultado.pedido?.destinoNome || detalhe.resultado.pedido?.destinoId }}
            <span class="mono" style="opacity: 0.82">(#{{ detalhe.resultado.pedido?.destinoId }})</span>
          </h2>
          <p style="font-size: 12.5px; opacity: 0.9; margin-top: 5px">
            Resultado calculado exclusivamente sobre horários teóricos planeados da rede TUB para
            <strong>{{ detalhe.resultado.pedido?.dataAnalise }}</strong>
            ({{ detalhe.resultado.pedido?.horaInicio }}–{{ detalhe.resultado.pedido?.horaFim }}, até
            {{ detalhe.resultado.pedido?.maxTransbordos }} transbordo(s)). Não incorpora telemetria nem previsões em tempo real.
          </p>
        </div>

        <div class="seal-meta-pills">
          <div class="seal-pill">
            <span>ofertaVersion</span>
            <strong>{{ detalhe.resultado.ofertaVersion }}</strong>
          </div>
          <div class="seal-pill">
            <span>criteriosVersion</span>
            <strong>{{ detalhe.resultado.criteriosVersion }}</strong>
          </div>
          <div class="seal-pill">
            <span>Fontes (RB07)</span>
            <strong>{{ fontesConsolidadas.join(' · ') }}</strong>
          </div>
          <div class="seal-pill">
            <span>Persistido em</span>
            <strong>{{ formatarDataHoraCurta(detalhe.resultado.persistidoEm) }}</strong>
          </div>
        </div>
      </section>

      <!-- KPIs Resumo da Análise -->
      <div class="kpi-grid">
        <div class="kpi-card">
          <div class="kpi-label">Alternativas Encontradas</div>
          <div class="kpi-value">{{ metricasResultado.total }}</div>
          <div class="kpi-sub">Total candidato (COMP03/B2)</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">Ligações Diretas</div>
          <div class="kpi-value" style="color: var(--c-primary)">{{ metricasResultado.diretas }}</div>
          <div class="kpi-sub">0 transbordos necessários</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">Ligações c/ Transbordo</div>
          <div class="kpi-value">{{ metricasResultado.comTransbordo }}</div>
          <div class="kpi-sub">Avaliadas por B3 e B4</div>
        </div>
        <div class="kpi-card">
          <div class="kpi-label">Transbordos Viáveis</div>
          <div class="kpi-value" style="color: var(--c-viable)">{{ metricasResultado.trViaveis }}</div>
          <div class="kpi-sub">Cumprem tempo mínimo + pedonal</div>
        </div>
      </div>

      <!-- Lista de Cartões de Itinerário (Inspiração WeFly Flight Planner) -->
      <section style="display: flex; flex-direction: column; gap: 16px">
        <div
          v-if="(detalhe.resultado.alternativas || []).length === 0"
          class="card"
          style="text-align: center; padding: 28px"
        >
          <strong>Sem alternativas planeadas na janela horária indicada.</strong>
          <p style="color: var(--c-muted); margin-top: 4px">
            O pipeline concluiu normalmente sem encontrar viagens ativas compatíveis entre a origem e o destino.
          </p>
        </div>

        <article
          v-for="alt in detalhe.resultado.alternativas"
          :key="alt.alternativaId"
          class="itinerary-card"
          :class="resumoAlternativa(alt).cardClass"
        >
          <!-- Cabeçalho do Itinerário -->
          <div style="display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap">
            <div style="display: flex; align-items: center; gap: 10px; flex-wrap: wrap">
              <span class="badge badge-neutral mono" style="font-size: 12.5px">
                {{ alt.alternativaId }}
              </span>
              <span class="badge badge-primary">
                {{
                  (alt.transbordos || []).length === 0
                    ? 'Direta · 0 transbordos'
                    : `${alt.transbordos.length} transbordo(s)`
                }}
              </span>
              <span v-if="duracaoTotalAlternativa(alt) !== null" style="font-size: 12.5px; color: var(--c-muted)">
                Duração total de viagem:
                <strong style="color: var(--c-heading)">{{ formatarDuracaoSeg(duracaoTotalAlternativa(alt)) }}</strong>
              </span>
            </div>

            <span class="badge" :class="resumoAlternativa(alt).badgeClass">
              {{ resumoAlternativa(alt).label }}
            </span>
          </div>

          <!-- Linha Cronológica de Segmentos + Nó de Transbordo -->
          <div class="timeline-flow">
            <template v-for="(seg, idx) in alt.segmentos" :key="`${alt.alternativaId}-seg-${idx}`">
              <div class="segment-box">
                <div class="segment-top">
                  <span class="line-pill">
                    {{
                      seg.linhaNomeCurto
                        ? `Linha ${seg.linhaNomeCurto}`
                        : `Viagem ${seg.tripId}`
                    }}
                  </span>
                  <span class="mono" style="font-size: 11.5px; color: var(--c-muted)">
                    trip_id: {{ seg.tripId }}
                  </span>
                </div>
                <div v-if="seg.linhaNomeLongo" style="font-size: 11.5px; color: var(--c-muted); margin-top: -6px">
                  {{ seg.linhaNomeLongo }}
                </div>

                <div class="segment-stops">
                  <div>
                    <div class="stop-time">{{ seg.horaPartida }}</div>
                    <div class="stop-name">{{ seg.origemNome || `Paragem ${seg.origemId}` }}</div>
                    <div class="stop-id">stop_id #{{ seg.origemId }}</div>
                  </div>

                  <div style="text-align: center; color: var(--c-primary); font-weight: 800; font-size: 16px">
                    ───▸
                  </div>

                  <div style="text-align: right">
                    <div class="stop-time">{{ seg.horaChegada }}</div>
                    <div class="stop-name">{{ seg.destinoNome || `Paragem ${seg.destinoId}` }}</div>
                    <div class="stop-id">stop_id #{{ seg.destinoId }}</div>
                  </div>
                </div>
              </div>

              <!-- Conector visual de transbordo entre o segmento idx e idx+1 -->
              <div
                v-if="alt.transbordos && alt.transbordos[idx]"
                class="transfer-connector"
              >
                <span style="font-size: 10.5px; font-weight: 800; text-transform: uppercase; color: var(--c-primary)">
                  Transbordo {{ alt.transbordos[idx].transbordoId }}
                </span>
                <strong style="font-size: 13px; color: var(--c-heading)">
                  {{ alt.transbordos[idx].paragemChegadaNome || `Paragem #${alt.transbordos[idx].paragemChegadaId}` }}
                </strong>
                <span class="mono" style="font-size: 11px; color: var(--c-muted)">
                  <template v-if="alt.transbordos[idx].paragemChegadaId === alt.transbordos[idx].paragemPartidaId">
                    Mesma paragem (#{{ alt.transbordos[idx].paragemChegadaId }})
                  </template>
                  <template v-else>
                    #{{ alt.transbordos[idx].paragemChegadaId }} → #{{ alt.transbordos[idx].paragemPartidaId }}
                  </template>
                </span>
                <span
                  class="badge"
                  :class="classeClassificacao(alt.transbordos[idx].classificacao, alt.transbordos[idx].esperaProlongada)"
                  style="margin-top: 4px"
                >
                  Espera: {{ alt.transbordos[idx].tempoDisponivelSeg }} s
                </span>
              </div>
            </template>
          </div>

          <!-- Decomposição Técnica Detalhada dos Transbordos (B3 + B4) -->
          <div
            v-for="tr in alt.transbordos"
            :key="tr.transbordoId"
            class="transfer-decomp"
          >
            <div style="display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap">
              <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap">
                <strong style="font-size: 13.5px; color: var(--c-heading)">
                  Decomposição do Transbordo {{ tr.transbordoId }}
                </strong>
                <span class="mono" style="font-size: 12px; color: var(--c-muted)">
                  ({{ tr.tripChegadaId }} {{ tr.horaChegada }} → {{ tr.tripPartidaId }} {{ tr.horaPartida }})
                </span>
              </div>

              <div style="display: flex; gap: 6px; flex-wrap: wrap">
                <span class="badge" :class="classeClassificacao(tr.classificacao, false)">
                  Classificação: {{ tr.classificacao }}
                </span>
                <span
                  class="badge"
                  :class="tr.esperaProlongada ? 'badge-warning-solid' : 'badge-neutral'"
                >
                  Espera prolongada (RB04): {{ tr.esperaProlongada ? 'SIM (> 1200 s)' : 'NÃO' }}
                </span>
              </div>
            </div>

            <!-- Grelha de Métricas Temporais -->
            <div class="kpi-grid" style="grid-template-columns: repeat(auto-fit, minmax(160px, 1fr))">
              <div style="background: var(--c-surface); border: 1px solid var(--c-border); border-radius: 9px; padding: 10px 12px">
                <div style="font-size: 11px; color: var(--c-muted)">Tempo Disponível</div>
                <div class="mono" style="font-size: 15px; font-weight: 800; color: var(--c-heading); margin-top: 2px">
                  {{ formatarDuracaoSeg(tr.tempoDisponivelSeg) }}
                </div>
              </div>

              <div style="background: var(--c-surface); border: 1px solid var(--c-border); border-radius: 9px; padding: 10px 12px">
                <div style="font-size: 11px; color: var(--c-muted)">Tempo Mínimo Base (RB02)</div>
                <div class="mono" style="font-size: 15px; font-weight: 800; color: var(--c-heading); margin-top: 2px">
                  {{ tr.tempoMinimoSeg }} s
                </div>
              </div>

              <div style="background: var(--c-surface); border: 1px solid var(--c-border); border-radius: 9px; padding: 10px 12px">
                <div style="font-size: 11px; color: var(--c-muted)">Deslocação Pedonal (RB03)</div>
                <div class="mono" style="font-size: 15px; font-weight: 800; color: var(--c-heading); margin-top: 2px">
                  {{ tr.tempoPedonalSeg !== null && tr.tempoPedonalSeg !== undefined ? `${tr.tempoPedonalSeg} s` : 'Não verificável' }}
                </div>
              </div>

              <div style="background: var(--c-surface); border: 1px solid var(--c-border); border-radius: 9px; padding: 10px 12px">
                <div style="font-size: 11px; color: var(--c-muted)">Percurso Verificável</div>
                <div style="font-size: 13.5px; font-weight: 700; margin-top: 3px" :style="{ color: tr.percursoVerificavel ? 'var(--c-viable)' : 'var(--c-warning-text)' }">
                  {{ tr.percursoVerificavel ? '✓ Sim (COMP08)' : '⚠ Não (Lacuna)' }}
                </div>
              </div>
            </div>

            <!-- Barra Visual Proporcional -->
            <div>
              <div style="display: flex; justify-content: space-between; font-size: 11px; color: var(--c-muted); margin-bottom: 4px">
                <span>Mínimo exigido: {{ (tr.tempoMinimoSeg || 0) + (tr.tempoPedonalSeg || 0) }} s</span>
                <span>Disponível: {{ tr.tempoDisponivelSeg }} s</span>
                <span>Limiar espera prolongada: {{ tr.limiarEsperaProlongadaSeg || 1200 }} s</span>
              </div>
              <div class="time-gauge">
                <div
                  class="time-gauge-fill"
                  :style="{
                    width: larguraBarraTransbordo(tr),
                    backgroundColor: corBarraTransbordo(tr)
                  }"
                ></div>
              </div>
            </div>

            <!-- Justificação Oficial B4 -->
            <div class="justificacao-box">
              <strong style="font-size: 11.5px; text-transform: uppercase; color: var(--c-primary); display: block; margin-bottom: 2px">
                Justificação Auditável (COMP05/B4):
              </strong>
              {{ tr.justificacao }}
            </div>

            <!-- Lacunas de Dados, Regras e Fontes -->
            <div style="display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; font-size: 12px">
              <div style="display: flex; align-items: center; gap: 6px; flex-wrap: wrap">
                <strong style="color: var(--c-muted)">Lacunas de dados:</strong>
                <span v-if="!tr.lacunasDados || tr.lacunasDados.length === 0" class="badge badge-viable">
                  ✓ Nenhuma lacuna identificada
                </span>
                <span
                  v-for="(lac, lIdx) in tr.lacunasDados"
                  :key="lIdx"
                  class="badge badge-warning-solid mono"
                >
                  ⚠ {{ lac }}
                </span>
              </div>

              <div style="display: flex; align-items: center; gap: 6px; flex-wrap: wrap">
                <strong style="color: var(--c-muted)">Regras:</strong>
                <span v-for="reg in tr.regrasAplicadas" :key="reg" class="badge badge-primary mono">
                  {{ reg }}
                </span>
                <strong style="color: var(--c-muted); margin-left: 6px">Fontes:</strong>
                <span v-for="f in tr.fontes" :key="f" class="badge badge-neutral mono">
                  {{ f }}
                </span>
              </div>
            </div>
          </div>
        </article>
      </section>

      <!-- Inspetor Técnico do Envelope MSG05 Persistido -->
      <section class="card">
        <div style="display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap">
          <div>
            <h3 class="card-title">Envelope Completo Persistido (<code>MSG05</code>)</h3>
            <p class="card-subtitle">
              Registo integral armazenado na coluna <code>msg05_json</code> em PostgreSQL para auditoria
            </p>
          </div>
          <button type="button" class="btn btn-outline btn-sm" @click="mostrarMsg05 = !mostrarMsg05">
            {{ mostrarMsg05 ? '▾ Ocultar JSON MSG05' : '▸ Mostrar JSON MSG05' }}
          </button>
        </div>
        <pre v-if="mostrarMsg05" class="json-viewer" style="margin-top: 14px">{{ JSON.stringify(detalhe.resultado.msg05Completa, null, 2) }}</pre>
      </section>
    </template>
  </div>
</template>
