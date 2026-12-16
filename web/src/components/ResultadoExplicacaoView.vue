<script setup>
import { ref, computed, watch, onMounted } from 'vue';
import { ChevronDown, TriangleAlert } from 'lucide-vue-next';
import {
  api,
  segundosDeHoraGtfs,
  formatarDuracaoHumana,
  formatarDataPt,
  formatarJanelaHoraria,
  formatarDataHoraCurta,
  varianteClassificacao,
  rotuloClassificacao
} from '../api.js';
import StatusBadge from './ui/StatusBadge.vue';
import TechnicalDetails from './ui/TechnicalDetails.vue';

const props = defineProps({
  selectedAnalysisId: { type: String, default: '' }
});

const emit = defineEmits(['selecionar-analise', 'ir-nova-analise']);

const LIMITE_PAGINA_ALTERNATIVAS = 50;

const analisesConcluidas = ref([]);
const idAtivo = ref('');
const detalhe = ref(null);
const carregando = ref(false);
const erro = ref('');
const alternativosAbertos = ref(new Set());
const limiteAlternativasVisiveis = ref(LIMITE_PAGINA_ALTERNATIVAS);

const todasAlternativas = computed(() => detalhe.value?.resultado?.alternativas || []);
const alternativasVisiveis = computed(() =>
  todasAlternativas.value.slice(0, limiteAlternativasVisiveis.value)
);
const alternativasRestantes = computed(() =>
  Math.max(0, todasAlternativas.value.length - alternativasVisiveis.value.length)
);

function mostrarMaisAlternativas() {
  limiteAlternativasVisiveis.value = Math.min(
    todasAlternativas.value.length,
    limiteAlternativasVisiveis.value + LIMITE_PAGINA_ALTERNATIVAS
  );
}

function mostrarTodasAlternativas() {
  limiteAlternativasVisiveis.value = todasAlternativas.value.length;
}

function duracaoAlternativaSeg(alt) {
  const segs = alt?.segmentos || [];
  if (segs.length === 0) return null;
  const ini = segundosDeHoraGtfs(segs[0].horaPartida);
  const fim = segundosDeHoraGtfs(segs[segs.length - 1].horaChegada);
  if (ini === null || fim === null || fim < ini) return null;
  return fim - ini;
}

function duracaoSegmentoSeg(seg) {
  const ini = segundosDeHoraGtfs(seg?.horaPartida);
  const fim = segundosDeHoraGtfs(seg?.horaChegada);
  if (ini === null || fim === null || fim < ini) return null;
  return fim - ini;
}

function tituloAlternativa(alt) {
  const segs = alt?.segmentos || [];
  const trs = alt?.transbordos || [];
  if (trs.length === 0) {
    const s = segs[0];
    if (!s) return 'Ligação direta';
    return s.linhaNomeCurto ? `Direto · Linha ${s.linhaNomeCurto}` : 'Direto';
  }
  const nomesTransbordo = trs.map(t => t.paragemChegadaNome || `Paragem ${t.paragemChegadaId}`);
  return `Via ${nomesTransbordo.join(' e ')}`;
}

function subtituloAlternativa(alt) {
  const segs = alt?.segmentos || [];
  if (segs.length === 0) return '';
  if (segs.length === 1) {
    const s = segs[0];
    return `Viagem ${s.tripId}`;
  }
  const viagens = segs.map(s => (s.linhaNomeCurto ? `Linha ${s.linhaNomeCurto} (${s.tripId})` : s.tripId));
  return `Viagens ${viagens.join(' e ')}`;
}

function avaliacaoAlternativa(alt) {
  const trs = alt?.transbordos || [];
  if (trs.length === 0) {
    return {
      label: 'Sem transbordo',
      variant: 'neutral',
      icon: 'dot'
    };
  }
  if (trs.some(t => t.classificacao === 'INVIAVEL')) {
    return {
      label: 'Inviável',
      variant: 'danger',
      icon: 'alert'
    };
  }
  if (trs.some(t => t.classificacao === 'NAO_AVALIAVEL')) {
    return {
      label: 'Não avaliável',
      variant: 'warning',
      icon: 'alert'
    };
  }
  if (trs.some(t => t.esperaProlongada)) {
    return {
      label: 'Viável (espera prolongada)',
      variant: 'warning',
      icon: 'alert'
    };
  }
  if (trs.every(t => t.classificacao === 'VIAVEL')) {
    return {
      label: 'Viável',
      variant: 'viable',
      icon: 'check'
    };
  }
  return {
    label: 'Indisponível',
    variant: 'neutral',
    icon: 'dot'
  };
}

function textoMudancas(alt) {
  const n = (alt?.transbordos || []).length;
  if (n === 0) return 'Direto';
  if (n === 1) return '1 transbordo';
  return `${n} transbordos`;
}

function formatarMinutosFactual(seg) {
  if (seg === null || seg === undefined || Number.isNaN(Number(seg))) return null;
  const n = Number(seg);
  const abs = Math.abs(n);
  if (abs >= 60 && abs % 60 === 0) {
    const m = abs / 60;
    return `${n < 0 ? '-' : ''}${m} ${m === 1 ? 'minuto' : 'minutos'}`;
  }
  return formatarDuracaoHumana(n);
}

/** Constrói uma frase factual apenas quando sustentada integralmente pelos dados recebidos do backend. */
function fraseDecisaoTransbordo(tr) {
  if (!tr) return '';
  const disp = tr.tempoDisponivelSeg;
  const minBase = tr.tempoMinimoSeg;
  const ped = tr.tempoPedonalSeg;
  const verif = tr.percursoVerificavel;

  if (tr.classificacao === 'NAO_AVALIAVEL' || verif === false) {
    return 'Não foi possível verificar integralmente este transbordo devido a lacunas nos dados de percurso.';
  }

  const dispTxt = formatarMinutosFactual(disp);
  const minTxt = formatarMinutosFactual(minBase);
  if (!dispTxt || !minTxt) {
    return tr.justificacao || '';
  }

  const partePedonal =
    ped === 0
      ? ' e não é necessário caminhar.'
      : ped !== null && ped !== undefined
        ? `, acrescendo ${formatarMinutosFactual(ped)} de deslocação pedonal.`
        : '.';

  if (tr.classificacao === 'VIAVEL') {
    const base = `Há ${dispTxt} para mudar de autocarro. O mínimo é de ${minTxt}${partePedonal}`;
    if (tr.esperaProlongada && tr.limiarEsperaProlongadaSeg) {
      return `${base} A espera ultrapassa o limiar de ${formatarMinutosFactual(tr.limiarEsperaProlongadaSeg)}.`;
    }
    return base;
  }

  if (tr.classificacao === 'INVIAVEL') {
    return `O intervalo disponível de ${dispTxt} é inferior ao mínimo de ${minTxt}${partePedonal}`;
  }

  return tr.justificacao || '';
}

function classeCalloutTransbordo(tr) {
  if (tr.classificacao === 'INVIAVEL') return 'is-danger';
  if (tr.classificacao === 'NAO_AVALIAVEL' || tr.esperaProlongada) return 'is-warning';
  return '';
}

function labelOpcaoAnalise(a) {
  const p = a.pedido || {};
  const orig = p.origemNome || `Paragem ${p.origemId}`;
  const dest = p.destinoNome || `Paragem ${p.destinoId}`;
  return `${orig} para ${dest} · ${formatarDataPt(p.dataAnalise)}, ${formatarJanelaHoraria(p.horaInicio, p.horaFim)}`;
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

function selecionarAberturaInicial(alternativas) {
  const conjunto = new Set();
  if (!alternativas || alternativas.length === 0) {
    alternativosAbertos.value = conjunto;
    return;
  }
  const primeiraComTransbordo = alternativas.find(a => (a.transbordos || []).length > 0);
  if (primeiraComTransbordo) {
    conjunto.add(primeiraComTransbordo.alternativaId);
  } else {
    conjunto.add(alternativas[0].alternativaId);
  }
  alternativosAbertos.value = conjunto;
}

function alternarAlternativa(altId) {
  const novo = new Set(alternativosAbertos.value);
  if (novo.has(altId)) novo.delete(altId);
  else novo.add(altId);
  alternativosAbertos.value = novo;
}

async function carregarDetalhe(analysisId) {
  if (!analysisId) {
    detalhe.value = null;
    return;
  }
  carregando.value = true;
  erro.value = '';
  try {
    const resp = await api.obterDetalheAnalise(analysisId);
    detalhe.value = resp;
    limiteAlternativasVisiveis.value = LIMITE_PAGINA_ALTERNATIVAS;
    selecionarAberturaInicial(resp.resultado?.alternativas || []);
  } catch (e) {
    erro.value = e.message || 'Não foi possível carregar o resultado selecionado.';
  } finally {
    carregando.value = false;
  }
}

async function carregarListaEDetalhe() {
  carregando.value = true;
  erro.value = '';
  try {
    const listaResp = await api.listarAnalises();
    const concluidas = (listaResp.analises || []).filter(a => a.estadoCodigo === 'CONCLUIDA');
    analisesConcluidas.value = concluidas;

    let alvo = props.selectedAnalysisId || idAtivo.value;
    if (alvo && !concluidas.some(a => a.analysisId === alvo)) {
      alvo = concluidas.length > 0 ? concluidas[0].analysisId : '';
    }
    if (!alvo && concluidas.length > 0) {
      alvo = concluidas[0].analysisId;
    }

    if (alvo) {
      idAtivo.value = alvo;
      emit('selecionar-analise', alvo);
      await carregarDetalhe(alvo);
    } else {
      detalhe.value = null;
      carregando.value = false;
    }
  } catch (e) {
    erro.value = e.message || 'Não foi possível obter a lista de resultados.';
    carregando.value = false;
  }
}

async function aoMudarSelecao() {
  emit('selecionar-analise', idAtivo.value);
  await carregarDetalhe(idAtivo.value);
}

watch(
  () => props.selectedAnalysisId,
  novoId => {
    if (novoId && novoId !== idAtivo.value) {
      idAtivo.value = novoId;
      carregarDetalhe(novoId);
    }
  }
);

onMounted(carregarListaEDetalhe);
</script>

<template>
  <div class="stack-lg">
    <!-- Barra superior de seleção da análise e contexto da oferta planeada -->
    <section class="panel panel-compact">
      <div class="results-toolbar">
        <div class="results-selector-group">
          <label for="seletor-analise" class="field-label nowrap">Análise</label>
          <select
            v-if="analisesConcluidas.length > 0"
            id="seletor-analise"
            v-model="idAtivo"
            class="field-select field-select-sm"
            @change="aoMudarSelecao"
          >
            <option v-for="a in analisesConcluidas" :key="a.analysisId" :value="a.analysisId">
              {{ labelOpcaoAnalise(a) }}
            </option>
          </select>
          <span v-else class="section-sub mt-0">
            Nenhuma análise concluída disponível.
          </span>
        </div>

        <div class="inline-wrap">
          <StatusBadge v-if="detalhe?.resultado" variant="primary" label="Oferta planeada" icon="dot" />
          <button type="button" class="btn btn-secondary btn-sm" @click="emit('ir-nova-analise')">
            Nova análise
          </button>
        </div>
      </div>

      <TechnicalDetails
        v-if="detalhe?.resultado"
        label="Origem e versões da decisão"
        open-label="Ocultar origem e versões"
        class="drawer-tech-panel"
      >
        <div class="stack-md">
          <p class="section-sub mt-0">
            Resultados calculados exclusivamente sobre horários teóricos planeados (GTFS Schedule, regra RB06), sem incorporação de telemetria em tempo real.
          </p>
          <dl class="meta-dl">
            <div>
              <dt>Versão da oferta</dt>
              <dd class="mono">{{ detalhe.resultado.ofertaVersion }}</dd>
            </div>
            <div>
              <dt>Versão dos critérios</dt>
              <dd class="mono">{{ detalhe.resultado.criteriosVersion }}</dd>
            </div>
            <div>
              <dt>Fontes (RB07)</dt>
              <dd class="mono">{{ fontesConsolidadas.join(', ') }}</dd>
            </div>
            <div>
              <dt>Identificador da análise</dt>
              <dd class="mono">{{ detalhe.resultado.analysisId }}</dd>
            </div>
            <div>
              <dt>Persistido em</dt>
              <dd class="tnum">{{ formatarDataHoraCurta(detalhe.resultado.persistidoEm) }}</dd>
            </div>
            <div>
              <dt>Versão das mensagens</dt>
              <dd class="mono">{{ detalhe.resultado.schemaVersion }}</dd>
            </div>
          </dl>
        </div>
      </TechnicalDetails>
    </section>

    <div v-if="erro" class="notice notice-danger" role="alert">
      <div class="notice-body">
        <TriangleAlert :size="18" :stroke-width="1.8" class="notice-icon" aria-hidden="true" />
        <span>{{ erro }}</span>
      </div>
    </div>

    <div v-if="carregando" class="panel">
      <p class="section-sub">A carregar alternativas da análise…</p>
    </div>

    <!-- Estado vazio -->
    <section v-else-if="!detalhe?.resultado" class="panel empty-state">
      <h2 class="empty-state-title">Ainda não existem resultados para consultar</h2>
      <p class="empty-state-text">
        Defina um percurso em Nova análise para comparar ligações diretas e com transbordo e verificar a viabilidade de cada mudança de autocarro.
      </p>
      <button type="button" class="btn btn-primary" @click="emit('ir-nova-analise')">
        Definir percurso
      </button>
    </section>

    <!-- Alternativas em destaque primeiro -->
    <template v-else>
      <section class="stack-md" aria-labelledby="titulo-alternativas">
        <div class="panel-header mb-0">
          <div>
            <h2 id="titulo-alternativas">
              {{ detalhe.resultado.pedido?.origemNome || `Paragem ${detalhe.resultado.pedido?.origemId}` }}
              para
              {{ detalhe.resultado.pedido?.destinoNome || `Paragem ${detalhe.resultado.pedido?.destinoId}` }}
            </h2>
            <p class="section-sub tnum">
              {{ formatarDataPt(detalhe.resultado.pedido?.dataAnalise) }},
              {{ formatarJanelaHoraria(detalhe.resultado.pedido?.horaInicio, detalhe.resultado.pedido?.horaFim) }} ·
              {{ todasAlternativas.length }} alternativa(s)<template v-if="alternativasRestantes > 0"> (a mostrar {{ alternativasVisiveis.length }})</template>
            </p>
          </div>
        </div>

        <div
          v-if="todasAlternativas.length === 0"
          class="panel empty-state"
        >
          <div class="empty-state-title">Sem alternativas encontradas</div>
          <p class="empty-state-text">
            A análise concluiu sem encontrar viagens planeadas compatíveis na janela horária selecionada.
          </p>
        </div>

        <div v-else class="alt-list">
          <div class="alt-list-head" aria-hidden="true">
            <span>Percurso</span>
            <span>Partida</span>
            <span>Chegada</span>
            <span>Duração</span>
            <span>Mudanças</span>
            <span>Avaliação</span>
            <span></span>
          </div>

          <article
            v-for="alt in alternativasVisiveis"
            :key="alt.alternativaId"
            class="alt-item"
          >
            <button
              type="button"
              class="alt-row-btn"
              :aria-expanded="alternativosAbertos.has(alt.alternativaId)"
              :aria-controls="`detalhe-${alt.alternativaId}`"
              @click="alternarAlternativa(alt.alternativaId)"
            >
              <div>
                <div class="alt-route-title">{{ tituloAlternativa(alt) }}</div>
                <div class="alt-route-sub">{{ subtituloAlternativa(alt) }}</div>
              </div>

              <span class="alt-time alt-desktop-cell">
                {{ alt.segmentos?.[0]?.horaPartida || '—' }}
              </span>
              <span class="alt-time alt-desktop-cell">
                {{ alt.segmentos?.[alt.segmentos.length - 1]?.horaChegada || '—' }}
              </span>
              <span class="alt-duration alt-desktop-cell">
                {{ formatarDuracaoHumana(duracaoAlternativaSeg(alt)) }}
              </span>
              <span class="alt-changes alt-desktop-cell">
                {{ textoMudancas(alt) }}
              </span>
              <span class="alt-desktop-cell">
                <StatusBadge
                  :variant="avaliacaoAlternativa(alt).variant"
                  :label="avaliacaoAlternativa(alt).label"
                  :icon="avaliacaoAlternativa(alt).icon"
                />
              </span>
              <span class="alt-desktop-cell justify-end">
                <ChevronDown
                  :size="18"
                  :stroke-width="1.75"
                  class="tech-details-chevron"
                  :class="{ open: alternativosAbertos.has(alt.alternativaId) }"
                  aria-hidden="true"
                />
              </span>

              <!-- Resumo compacto em telemóvel (< 768 px) -->
              <div class="alt-mobile-meta">
                <span class="alt-time">
                  {{ alt.segmentos?.[0]?.horaPartida || '—' }} – {{ alt.segmentos?.[alt.segmentos.length - 1]?.horaChegada || '—' }}
                </span>
                <span class="alt-duration">{{ formatarDuracaoHumana(duracaoAlternativaSeg(alt)) }}</span>
                <StatusBadge
                  :variant="avaliacaoAlternativa(alt).variant"
                  :label="avaliacaoAlternativa(alt).label"
                  :icon="avaliacaoAlternativa(alt).icon"
                />
              </div>
            </button>

            <!-- Detalhe expansível com linha vertical do percurso (WeFly adaptado a transportes) -->
            <div
              v-if="alternativosAbertos.has(alt.alternativaId)"
              :id="`detalhe-${alt.alternativaId}`"
              class="alt-detail"
            >
              <div class="route-timeline">
                <template v-for="(seg, idx) in alt.segmentos" :key="`${alt.alternativaId}-seg-${idx}`">
                  <!-- Nó de partida do segmento -->
                  <div class="tl-row">
                    <div class="tl-time">{{ seg.horaPartida }}</div>
                    <div class="tl-track" aria-hidden="true">
                      <span class="tl-dot" :class="{ 'is-transfer': idx > 0 }"></span>
                      <span class="tl-line"></span>
                    </div>
                    <div class="tl-body">
                      <div>
                        <span class="tl-stop-name">{{ seg.origemNome || `Paragem ${seg.origemId}` }}</span>
                        <span class="tl-stop-code mono">Paragem {{ seg.origemId }}</span>
                      </div>
                      <div class="tl-leg-meta">
                        <span v-if="seg.linhaNomeCurto" class="tl-leg-line">
                          Linha {{ seg.linhaNomeCurto }}{{ seg.linhaNomeLongo ? ` · ${seg.linhaNomeLongo}` : '' }}
                        </span>
                        <span class="mono">Viagem {{ seg.tripId }}</span>
                        <span v-if="duracaoSegmentoSeg(seg) !== null" class="tnum">
                          · {{ formatarDuracaoHumana(duracaoSegmentoSeg(seg)) }}
                        </span>
                      </div>
                    </div>
                  </div>

                  <!-- Se existe transbordo após este segmento -->
                  <div v-if="alt.transbordos && alt.transbordos[idx]" class="tl-row">
                    <div>
                      <div class="tl-time">{{ alt.transbordos[idx].horaChegada }}</div>
                      <div class="tl-time-sub">{{ alt.transbordos[idx].horaPartida }}</div>
                    </div>
                    <div class="tl-track" aria-hidden="true">
                      <span class="tl-dot is-transfer"></span>
                      <span class="tl-line is-transfer"></span>
                    </div>
                    <div class="tl-body">
                      <div>
                        <span class="tl-stop-name">
                          {{ alt.transbordos[idx].paragemChegadaNome || `Paragem ${alt.transbordos[idx].paragemChegadaId}` }}
                        </span>
                        <span class="tl-stop-code mono">
                          <template v-if="alt.transbordos[idx].paragemChegadaId === alt.transbordos[idx].paragemPartidaId">
                            Paragem {{ alt.transbordos[idx].paragemChegadaId }} (mesma paragem)
                          </template>
                          <template v-else>
                            Paragem {{ alt.transbordos[idx].paragemChegadaId }} para {{ alt.transbordos[idx].paragemPartidaId }}
                          </template>
                        </span>
                      </div>

                      <!-- Decisão e factos junto à paragem de transbordo -->
                      <div
                        class="transfer-callout"
                        :class="classeCalloutTransbordo(alt.transbordos[idx])"
                      >
                        <div class="transfer-callout-head">
                          <span class="transfer-times-line">
                            Chegada às {{ alt.transbordos[idx].horaChegada }}. Partida às {{ alt.transbordos[idx].horaPartida }}.
                          </span>
                          <StatusBadge
                            :variant="varianteClassificacao(alt.transbordos[idx].classificacao, alt.transbordos[idx].esperaProlongada)"
                            :label="rotuloClassificacao(alt.transbordos[idx].classificacao, alt.transbordos[idx].esperaProlongada)"
                            :icon="alt.transbordos[idx].classificacao === 'VIAVEL' && !alt.transbordos[idx].esperaProlongada ? 'check' : 'alert'"
                          />
                        </div>

                        <p class="transfer-decision-text">
                          {{ fraseDecisaoTransbordo(alt.transbordos[idx]) }}
                        </p>

                        <div class="facts-grid">
                          <div>
                            <div class="fact-label">Tempo disponível</div>
                            <div class="fact-value">
                              {{ formatarDuracaoHumana(alt.transbordos[idx].tempoDisponivelSeg, { incluirSegundosExatos: true }) }}
                            </div>
                          </div>
                          <div>
                            <div class="fact-label">Tempo mínimo</div>
                            <div class="fact-value">
                              {{ formatarDuracaoHumana(alt.transbordos[idx].tempoMinimoSeg, { incluirSegundosExatos: true }) }}
                            </div>
                          </div>
                          <div>
                            <div class="fact-label">Deslocação pedonal</div>
                            <div class="fact-value">
                              {{
                                alt.transbordos[idx].tempoPedonalSeg !== null && alt.transbordos[idx].tempoPedonalSeg !== undefined
                                  ? formatarDuracaoHumana(alt.transbordos[idx].tempoPedonalSeg, { incluirSegundosExatos: true })
                                  : 'Não verificável'
                              }}
                            </div>
                          </div>
                          <div>
                            <div class="fact-label">Percurso verificável</div>
                            <div class="fact-value">
                              {{ alt.transbordos[idx].percursoVerificavel ? 'Sim' : 'Não' }}
                            </div>
                          </div>
                          <div>
                            <div class="fact-label">Espera prolongada</div>
                            <div class="fact-value">
                              {{
                                alt.transbordos[idx].esperaProlongada === null ||
                                alt.transbordos[idx].esperaProlongada === undefined
                                  ? 'Não aplicável'
                                  : alt.transbordos[idx].esperaProlongada
                                    ? 'Sim'
                                    : 'Não'
                              }}
                            </div>
                          </div>
                        </div>

                        <div
                          v-if="alt.transbordos[idx].lacunasDados && alt.transbordos[idx].lacunasDados.length > 0"
                          class="notice notice-warning"
                        >
                          <div class="notice-body">
                            <TriangleAlert :size="16" :stroke-width="1.8" class="notice-icon" aria-hidden="true" />
                            <div>
                              <strong>Lacunas de dados identificadas:</strong>
                              <span class="mono"> {{ alt.transbordos[idx].lacunasDados.join(', ') }}</span>
                            </div>
                          </div>
                        </div>

                        <TechnicalDetails
                          label="Justificação original, regras e fontes"
                          open-label="Ocultar justificação e regras"
                        >
                          <div class="stack-sm">
                            <div class="quote-box">{{ alt.transbordos[idx].justificacao }}</div>
                            <dl class="meta-dl">
                              <div>
                                <dt>Identificador do transbordo</dt>
                                <dd class="mono">{{ alt.transbordos[idx].transbordoId }}</dd>
                              </div>
                              <div>
                                <dt>Regras aplicadas</dt>
                                <dd class="tag-list">
                                  <span v-for="r in alt.transbordos[idx].regrasAplicadas" :key="r" class="tag-plain">
                                    {{ r }}
                                  </span>
                                </dd>
                              </div>
                              <div>
                                <dt>Fontes</dt>
                                <dd class="tag-list">
                                  <span v-for="f in alt.transbordos[idx].fontes" :key="f" class="tag-plain">
                                    {{ f }}
                                  </span>
                                </dd>
                              </div>
                              <div>
                                <dt>Lacunas de dados</dt>
                                <dd>
                                  {{
                                    alt.transbordos[idx].lacunasDados && alt.transbordos[idx].lacunasDados.length > 0
                                      ? alt.transbordos[idx].lacunasDados.join(', ')
                                      : 'Nenhuma lacuna identificada'
                                  }}
                                </dd>
                              </div>
                            </dl>
                          </div>
                        </TechnicalDetails>
                      </div>
                    </div>
                  </div>

                  <!-- Última paragem da alternativa (termina a linha vertical) -->
                  <div v-if="idx === alt.segmentos.length - 1" class="tl-row is-last">
                    <div class="tl-time">{{ seg.horaChegada }}</div>
                    <div class="tl-track" aria-hidden="true">
                      <span class="tl-dot is-end"></span>
                    </div>
                    <div class="tl-body">
                      <div>
                        <span class="tl-stop-name">{{ seg.destinoNome || `Paragem ${seg.destinoId}` }}</span>
                        <span class="tl-stop-code mono">Paragem {{ seg.destinoId }}</span>
                      </div>
                      <div v-if="(alt.transbordos || []).length === 0" class="tl-leg-meta">
                        Viagem direta sem transbordo.
                      </div>
                    </div>
                  </div>
                </template>
              </div>
            </div>
          </article>
        </div>

        <div v-if="alternativasRestantes > 0" class="alt-pagination-bar">
          <span class="section-sub mt-0 tnum">
            A apresentar <strong>{{ alternativasVisiveis.length }}</strong> de
            <strong>{{ todasAlternativas.length }}</strong> alternativas.
          </span>
          <div class="inline-wrap">
            <button
              v-if="alternativasRestantes > LIMITE_PAGINA_ALTERNATIVAS"
              type="button"
              class="btn btn-secondary btn-sm"
              @click="mostrarMaisAlternativas"
            >
              Mostrar mais {{ LIMITE_PAGINA_ALTERNATIVAS }}
            </button>
            <button
              type="button"
              class="btn btn-secondary btn-sm"
              @click="mostrarTodasAlternativas"
            >
              Mostrar restantes ({{ alternativasRestantes }})
            </button>
          </div>
        </div>
      </section>

      <!-- Envelope MSG05 completo para verificação académica -->
      <TechnicalDetails
        label="Envelope MSG05 (JSON)"
        open-label="Ocultar envelope MSG05"
        boxed
      >
        <pre class="json-block">{{ JSON.stringify(detalhe.resultado.msg05Completa, null, 2) }}</pre>
      </TechnicalDetails>
    </template>
  </div>
</template>
