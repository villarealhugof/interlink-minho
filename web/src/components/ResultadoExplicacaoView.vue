<script setup>
import AtualidadeAnalise from './AtualidadeAnalise.vue';
import MapaPercursoView from './MapaPercursoView.vue';
import { ref, computed, watch, onMounted, nextTick } from 'vue';
import { ChevronDown, TriangleAlert, Download, MapPin } from 'lucide-vue-next';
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
import { exportarAnaliseCsv, exportarAnalisePdf } from '../exportacao.js';
import StatusBadge from './ui/StatusBadge.vue';
import TechnicalDetails from './ui/TechnicalDetails.vue';

const props = defineProps({
  selectedAnalysisId: { type: String, default: '' },
  estadoSistema: { type: Object, default: null }
});

const emit = defineEmits(['selecionar-analise', 'ir-nova-analise']);

const LIMITE_PAGINA_ALTERNATIVAS = 50;

const analisesConcluidas = ref([]);
const idAtivo = ref('');
const detalhe = ref(null);
const carregando = ref(false);
const erro = ref('');
const alternativosAbertos = ref(new Set());
const alternativaMapaId = ref('');
const filtroAlternativas = ref('TODAS'); // 'TODAS' | 'VIAVEIS' | 'PEDONAL' | 'INVIAVEIS'
const limiteAlternativasVisiveis = ref(LIMITE_PAGINA_ALTERNATIVAS);

const todasAlternativas = computed(() => detalhe.value?.resultado?.alternativas || []);

function temMarchaPe(alt) {
  return (alt?.transbordos || []).some(
    t => t.paragemChegadaId && t.paragemPartidaId && t.paragemChegadaId !== t.paragemPartidaId
  );
}

function ehAlternativaInviavel(alt) {
  return (alt?.transbordos || []).some(t => t.classificacao === 'INVIAVEL');
}

function ehAlternativaViavel(alt) {
  const trs = alt?.transbordos || [];
  return trs.length === 0 || trs.every(t => t.classificacao === 'VIAVEL');
}

const contadoresFiltro = computed(() => {
  const lista = todasAlternativas.value;
  return {
    TODAS: lista.length,
    VIAVEIS: lista.filter(ehAlternativaViavel).length,
    PEDONAL: lista.filter(temMarchaPe).length,
    INVIAVEIS: lista.filter(ehAlternativaInviavel).length
  };
});

const alternativasFiltradas = computed(() => {
  const lista = todasAlternativas.value;
  if (filtroAlternativas.value === 'VIAVEIS') return lista.filter(ehAlternativaViavel);
  if (filtroAlternativas.value === 'PEDONAL') return lista.filter(temMarchaPe);
  if (filtroAlternativas.value === 'INVIAVEIS') return lista.filter(ehAlternativaInviavel);
  return lista;
});

const alternativasVisiveis = computed(() =>
  alternativasFiltradas.value.slice(0, limiteAlternativasVisiveis.value)
);
const alternativasRestantes = computed(() =>
  Math.max(0, alternativasFiltradas.value.length - alternativasVisiveis.value.length)
);

function selecionarFiltro(chave) {
  filtroAlternativas.value = chave;
  limiteAlternativasVisiveis.value = LIMITE_PAGINA_ALTERNATIVAS;
}

function mostrarMaisAlternativas() {
  limiteAlternativasVisiveis.value = Math.min(
    alternativasFiltradas.value.length,
    limiteAlternativasVisiveis.value + LIMITE_PAGINA_ALTERNATIVAS
  );
}

function mostrarTodasAlternativas() {
  limiteAlternativasVisiveis.value = alternativasFiltradas.value.length;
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
    alternativaMapaId.value = '';
    return;
  }
  const primeiraComTransbordo = alternativas.find(a => (a.transbordos || []).length > 0);
  if (primeiraComTransbordo) {
    conjunto.add(primeiraComTransbordo.alternativaId);
    alternativaMapaId.value = primeiraComTransbordo.alternativaId;
  } else {
    conjunto.add(alternativas[0].alternativaId);
    alternativaMapaId.value = alternativas[0].alternativaId;
  }
  alternativosAbertos.value = conjunto;
}

function selecionarAlternativaNoMapa(altId) {
  alternativaMapaId.value = altId;
  const el = document.getElementById('titulo-mapa-percurso');
  if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' });
}

function exportarCsv() {
  exportarAnaliseCsv(detalhe.value, props.estadoSistema);
}

function exportarPdf() {
  exportarAnalisePdf(detalhe.value, props.estadoSistema);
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
    filtroAlternativas.value = 'TODAS';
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

async function abrirReavaliacao(id) {
  emit('selecionar-analise', id);
  await nextTick();
  await carregarListaEDetalhe();
}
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
          <button v-if="detalhe?.resultado" type="button" class="btn btn-secondary btn-sm" @click="exportarCsv">
            <Download :size="15" :stroke-width="1.8" aria-hidden="true" />
            <span>CSV</span>
          </button>
          <button v-if="detalhe?.resultado" type="button" class="btn btn-secondary btn-sm" @click="exportarPdf">
            <Download :size="15" :stroke-width="1.8" aria-hidden="true" />
            <span>PDF</span>
          </button>
          <button type="button" class="btn btn-secondary btn-sm" @click="emit('ir-nova-analise')">
            Nova análise
          </button>
        </div>
      </div>

      <div v-if="detalhe?.resultado?.explicacaoOferta" class="oferta-explicacao" role="region" aria-label="Explicação da seleção da oferta GTFS">
        <div class="oferta-explicacao-head">
          <strong>Seleção da oferta GTFS · {{ detalhe.resultado.explicacaoOferta.proveniencia }}</strong>
          <span class="oferta-chip" :class="{ historica: detalhe.resultado.explicacaoOferta.ofertaHistorica }">
            {{ detalhe.resultado.explicacaoOferta.ativa ? 'Oferta ativa' : 'Oferta anterior' }}
          </span>
          <span v-if="detalhe.resultado.explicacaoOferta.integridadeFicheiros === 'COMPLETA_10_FICHEIROS'" class="oferta-chip ok">
            10 ficheiros validados
          </span>
          <span v-if="detalhe.resultado.explicacaoOferta.compatibilidadeRealtime === 'COMPATIVEL'" class="oferta-chip ok">
            Compatível com Realtime
          </span>
        </div>
        <p class="oferta-resumo">{{ detalhe.resultado.explicacaoOferta.resumo }}</p>
        <details class="oferta-detalhes">
          <summary>Ver critérios avaliados e ofertas descartadas</summary>
          <ul>
            <li v-for="(c, i) in detalhe.resultado.explicacaoOferta.criteriosAvaliados || []" :key="i">{{ c }}</li>
          </ul>
          <div v-if="detalhe.resultado.explicacaoOferta.alternativasDescartadas?.length" class="oferta-descartadas">
            <strong>Outras ofertas avaliadas:</strong>
            <ul>
              <li v-for="(d, i) in detalhe.resultado.explicacaoOferta.alternativasDescartadas" :key="i">
                <span class="mono">{{ d.versao.slice(0, 17) }}</span> ({{ d.proveniencia }} · {{ d.inicio }} a {{ d.fim }}) — {{ d.motivo }}
              </li>
            </ul>
          </div>
        </details>
      </div>

      <AtualidadeAnalise v-if="detalhe?.resultado" :key="detalhe.analise.analysisId"
        :id="detalhe.analise.analysisId" @abrir="abrirReavaliacao" />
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
              <dd v-if="detalhe.resultado.avisoCatalogo">{{ detalhe.resultado.avisoCatalogo }}</dd>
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
      <MapaPercursoView
        v-if="todasAlternativas.length > 0 && alternativaMapaId"
        :analysis-id="detalhe.resultado.analysisId"
        :alternativa-id="alternativaMapaId"
        :alternativas="todasAlternativas"
        @selecionar-alternativa="id => (alternativaMapaId = id)"
      />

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
              {{ alternativasFiltradas.length }} alternativa(s)<template v-if="filtroAlternativas !== 'TODAS'"> de {{ todasAlternativas.length }}</template><template v-if="alternativasRestantes > 0"> (a mostrar {{ alternativasVisiveis.length }})</template>
            </p>
          </div>
          <div v-if="todasAlternativas.length > 0" class="alt-filter-bar" role="group" aria-label="Filtrar alternativas">
            <button
              type="button"
              class="filter-chip"
              :class="{ active: filtroAlternativas === 'TODAS' }"
              @click="selecionarFiltro('TODAS')"
            >
              Todas ({{ contadoresFiltro.TODAS }})
            </button>
            <button
              type="button"
              class="filter-chip"
              :class="{ active: filtroAlternativas === 'VIAVEIS' }"
              @click="selecionarFiltro('VIAVEIS')"
            >
              Viáveis ({{ contadoresFiltro.VIAVEIS }})
            </button>
            <button
              type="button"
              class="filter-chip"
              :class="{ active: filtroAlternativas === 'PEDONAL' }"
              @click="selecionarFiltro('PEDONAL')"
            >
              Com marcha a pé ({{ contadoresFiltro.PEDONAL }})
            </button>
            <button
              type="button"
              class="filter-chip"
              :class="{ active: filtroAlternativas === 'INVIAVEIS' }"
              @click="selecionarFiltro('INVIAVEIS')"
            >
              Inviáveis ({{ contadoresFiltro.INVIAVEIS }})
            </button>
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

        <div
          v-else-if="alternativasFiltradas.length === 0"
          class="panel empty-state"
        >
          <div class="empty-state-title">Nenhuma alternativa corresponde ao filtro</div>
          <p class="empty-state-text">
            Altere o filtro acima para voltar a ver todas as {{ todasAlternativas.length }} alternativas da análise.
          </p>
          <button type="button" class="btn btn-secondary btn-sm" @click="selecionarFiltro('TODAS')">
            Mostrar todas
          </button>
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
              <div class="alt-map-action">
                <button
                  type="button"
                  class="btn btn-secondary btn-sm"
                  :disabled="alternativaMapaId === alt.alternativaId"
                  @click="selecionarAlternativaNoMapa(alt.alternativaId)"
                >
                  <MapPin :size="15" :stroke-width="1.8" aria-hidden="true" />
                  <span>{{ alternativaMapaId === alt.alternativaId ? 'Apresentada no mapa' : 'Ver no mapa' }}</span>
                </button>
              </div>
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
            <strong>{{ alternativasFiltradas.length }}</strong> alternativas.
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

<style scoped>
.oferta-explicacao {
  margin-top: 0.85rem;
  padding: 0.75rem 1rem;
  border-radius: 0.5rem;
  background: var(--c-surface-subtle);
  border: 1px solid var(--c-border);
  font-size: 0.875rem;
}
.oferta-explicacao-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0.45rem 0.65rem;
}
.oferta-chip {
  font-size: 0.75rem;
  font-weight: 600;
  padding: 0.15rem 0.5rem;
  border-radius: 999px;
  background: var(--c-primary-tint);
  color: var(--c-primary-text);
}
.oferta-chip.ok {
  background: var(--c-viable-tint);
  color: var(--c-viable);
}
.oferta-chip.historica {
  background: var(--c-warning-tint);
  color: var(--c-warning-text);
}
.oferta-resumo {
  margin: 0.45rem 0 0.35rem;
}
.oferta-detalhes {
  font-size: 0.83rem;
  color: var(--c-text-muted);
}
.oferta-detalhes summary {
  cursor: pointer;
  font-weight: 600;
  color: var(--c-primary-text);
}
.oferta-detalhes ul {
  margin: 0.4rem 0 0;
  padding-left: 1.2rem;
}
.oferta-descartadas {
  margin-top: 0.5rem;
}
.alt-map-action {
  display: flex;
  justify-content: flex-end;
  margin-bottom: 0.5rem;
}
.alt-filter-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 0.4rem;
}
.filter-chip {
  padding: 0.32rem 0.7rem;
  border-radius: 999px;
  border: 1px solid var(--c-border);
  background: var(--c-surface);
  color: var(--c-text-muted);
  font-size: 0.8rem;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}
.filter-chip:hover {
  border-color: var(--c-primary);
  color: var(--c-primary-text);
}
.filter-chip.active {
  background: var(--c-primary);
  border-color: var(--c-primary);
  color: #fff;
}
</style>
