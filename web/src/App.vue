<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue';
import {
  Route,
  List,
  History,
  ClipboardList,
  RefreshCw,
  ChevronDown,
  SlidersHorizontal,
  Menu,
  X,
  TriangleAlert
} from 'lucide-vue-next';
import { api } from './api.js';
import GestaoDadosView from './components/GestaoDadosView.vue';
import NovaAnaliseView from './components/NovaAnaliseView.vue';
import ResultadoExplicacaoView from './components/ResultadoExplicacaoView.vue';
import ReavaliacaoRealtimeView from './components/ReavaliacaoRealtimeView.vue';
import DiagnosticoRejeicoesView from './components/DiagnosticoRejeicoesView.vue';

const activeTab = ref('nova-analise');
const selectedAnalysisId = ref('');
const estadoSistema = ref(null);
const verificando = ref(false);
const retornoGtfs = ref('');

async function verificarGtfs() {
  if (verificando.value) return;
  verificando.value = true;
  retornoGtfs.value = '';
  try {
    const { resultado } = await api.verificarGtfs();
    retornoGtfs.value = resultado === 'ATUALIZADA' ? 'Nova versão publicada.' : 'Sem alterações.';
  } catch (erro) {
    retornoGtfs.value = erro.message;
  } finally {
    await atualizarEstadoGlobal();
    verificando.value = false;
  }
}
const paragens = ref([]);
const carregandoParagens = ref(true);
const erroCatalogoParagens = ref(false);

const apiStatus = ref('connecting'); // 'connecting' | 'ok' | 'error'
const estadoGtfs = computed(() => {
  const g = estadoSistema.value?.gtfs;
  if (apiStatus.value === 'error') return 'Estado indisponível';
  if (!g?.configurada) return 'Fonte por configurar';
  if (!g.verificacao && !g.tentativa) return 'A aguardar verificação';
  return g.aviso || (g.verificacao ? 'Fonte verificada' : 'A aguardar verificação');
});
const erroGlobal = ref('');
const carregandoEstado = ref(false);
const dadosTecnicosAbertos = ref(false);
const menuMovelAberto = ref(false);
const anuncioAcessivel = ref('');

let timerEstado = null;

function anunciar(mensagem) {
  if (!mensagem) return;
  anuncioAcessivel.value = '';
  requestAnimationFrame(() => {
    anuncioAcessivel.value = mensagem;
  });
}

const navItems = computed(() => {
  const c = estadoSistema.value?.contadores;
  return [
    {
      id: 'nova-analise',
      label: 'Nova análise',
      icon: Route,
      count: c && c.emCurso > 0 ? c.emCurso : null,
      countTone: 'active',
      countAria: c && c.emCurso > 0 ? `${c.emCurso} em curso` : ''
    },
    {
      id: 'resultado',
      label: 'Resultados',
      icon: List,
      count: null,
      countTone: 'neutral',
      countAria: ''
    },
    {
      id: 'dados',
      label: 'Gestão de dados',
      icon: SlidersHorizontal,
      count: estadoSistema.value?.resumoAlertas?.total > 0 ? estadoSistema.value.resumoAlertas.total : null,
      countTone: estadoSistema.value?.resumoAlertas?.criticas > 0 ? 'danger' : 'active',
      countAria: estadoSistema.value?.resumoAlertas?.total > 0
        ? `${estadoSistema.value.resumoAlertas.total} alerta(s) de qualidade`
        : ''
    },
    {
      id: 'realtime',
      label: 'Reavaliação',
      icon: History,
      count: null,
      countTone: 'neutral',
      countAria: ''
    },
    {
      id: 'diagnostico',
      label: 'Diagnóstico',
      icon: ClipboardList,
      count: c && c.diagnosticosRejeitados > 0 ? c.diagnosticosRejeitados : null,
      countTone: 'danger',
      countAria: c && c.diagnosticosRejeitados > 0 ? `${c.diagnosticosRejeitados} rejeições` : ''
    }
  ];
});

const tituloPagina = computed(() => {
  const item = navItems.value.find(i => i.id === activeTab.value);
  return item ? item.label : 'InterLink Minho';
});

const rotuloEstadoApi = computed(() => {
  if (apiStatus.value === 'ok') return 'API disponível';
  if (apiStatus.value === 'error') return 'Ligação interrompida';
  return 'A ligar…';
});

const resumoTecnico = computed(() => {
  const e = estadoSistema.value;
  if (!e) {
    return {
      origemDados: 'Valores por omissão (sem resposta da API)',
      transporte: 'Indisponível',
      oferta: 'TUB-2026-v1 (omissão)',
      criterios: '1.0 · 120 s / 1200 s (omissão)',
      prazo: '60 s (omissão)',
      schema: '1.0 (omissão)',
      paragens: erroCatalogoParagens.value ? 'Indisponível' : 'A carregar…'
    };
  }
  const crit = e.criterios;
  return {
    origemDados: 'Dados recebidos da API',
    transporte: e.modoTransporte ? String(e.modoTransporte).toUpperCase() : 'Não indicado',
    oferta: e.ofertaPlaneadaVersion || 'Não indicada',
    criterios: crit
      ? `${crit.criteriosVersion} · mín. ${crit.tempoMinimoSeg} s · espera ${crit.limiarEsperaProlongadaSeg} s`
      : e.criteriosVersion || 'Não indicados',
    prazo: e.prazoGlobalSeg != null ? `${e.prazoGlobalSeg} s` : 'Não indicado',
    schema: e.schemaVersion || 'Não indicada',
    paragens: e.totalParagensCatalogadas != null ? String(e.totalParagensCatalogadas) : String(paragens.value.length)
  };
});

async function atualizarEstadoGlobal({ manual = false } = {}) {
  const estadoAnterior = apiStatus.value;
  try {
    carregandoEstado.value = true;
    const anterior = estadoSistema.value?.ofertaPlaneadaVersion;
    const tentativa = estadoSistema.value?.gtfs?.tentativa;
    estadoSistema.value = await api.obterEstado();
    if (!verificando.value && tentativa !== estadoSistema.value.gtfs?.tentativa) retornoGtfs.value = '';
    if (anterior && anterior !== estadoSistema.value.ofertaPlaneadaVersion) await carregarCatalogoParagens();
    apiStatus.value = 'ok';
    erroGlobal.value = '';
    if (estadoAnterior === 'error') {
      anunciar('Ligação à API restabelecida.');
    } else if (manual) {
      anunciar('Estado atualizado.');
    }
  } catch (e) {
    apiStatus.value = 'error';
    erroGlobal.value = e.message || 'Não foi possível contactar a API HTTP.';
    if (estadoAnterior !== 'error') {
      anunciar('Ligação à API interrompida.');
    }
  } finally {
    carregandoEstado.value = false;
  }
}

async function carregarCatalogoParagens() {
  carregandoParagens.value = true;
  erroCatalogoParagens.value = false;
  try {
    const res = await api.listarParagens('', 2500);
    paragens.value = res.paragens || [];
    if (paragens.value.length === 0) {
      erroCatalogoParagens.value = true;
    }
  } catch {
    paragens.value = [];
    erroCatalogoParagens.value = true;
  } finally {
    carregandoParagens.value = false;
  }
}

async function atualizarTudoManual() {
  await Promise.all([
    atualizarEstadoGlobal({ manual: true }),
    erroCatalogoParagens.value ? carregarCatalogoParagens() : Promise.resolve()
  ]);
}

function selecionarSeparador(tabId) {
  activeTab.value = tabId;
  menuMovelAberto.value = false;
}

function abrirResultadoAnalise(analysisId) {
  if (analysisId) {
    selectedAnalysisId.value = analysisId;
  }
  activeTab.value = 'resultado';
  menuMovelAberto.value = false;
  atualizarEstadoGlobal();
}

function irParaNovaAnalise() {
  activeTab.value = 'nova-analise';
  menuMovelAberto.value = false;
}

onMounted(async () => {
  await Promise.all([atualizarEstadoGlobal(), carregarCatalogoParagens()]);
  timerEstado = setInterval(() => atualizarEstadoGlobal(), 5000);
});

onUnmounted(() => {
  if (timerEstado) clearInterval(timerEstado);
});
</script>

<template>
  <div class="app-shell">
    <!-- Região acessível para anúncios de transições relevantes -->
    <div class="sr-only" aria-live="polite" aria-atomic="true">{{ anuncioAcessivel }}</div>

    <!-- Barra lateral (desktop >= 1200 px e rail compacto 768–1199 px) -->
    <aside class="sidebar" aria-label="Navegação principal">
      <div class="brand-header">
        <img
          src="/assets/pentagono-urbano-logo.png"
          alt="Pentágono Urbano"
          class="brand-logo"
        />
        <div class="brand-text">
          <div class="brand-name">InterLink Minho</div>
          <div class="brand-org">Pentágono Urbano</div>
        </div>
      </div>

      <nav class="nav-list" aria-label="Vistas da aplicação">
        <button
          v-for="item in navItems"
          :key="item.id"
          type="button"
          class="nav-item"
          :class="{ active: activeTab === item.id }"
          :aria-current="activeTab === item.id ? 'page' : undefined"
          @click="selecionarSeparador(item.id)"
        >
          <span class="nav-item-main">
            <component :is="item.icon" :size="19" :stroke-width="1.8" class="nav-icon" aria-hidden="true" />
            <span class="nav-label">{{ item.label }}</span>
          </span>
          <span
            v-if="item.count !== null"
            class="nav-count"
            :class="{
              'is-danger': item.countTone === 'danger',
              'is-active': item.countTone === 'active'
            }"
            :aria-label="item.countAria"
          >
            {{ item.count }}
          </span>
        </button>
      </nav>

      <div class="sidebar-footer">
        <button
          type="button"
          class="tech-footer-btn"
          :aria-expanded="dadosTecnicosAbertos"
          aria-controls="painel-dados-tecnicos"
          @click="dadosTecnicosAbertos = !dadosTecnicosAbertos"
        >
          <span class="tech-footer-btn-left">
            <SlidersHorizontal :size="17" :stroke-width="1.75" aria-hidden="true" />
            <span>Dados técnicos</span>
          </span>
          <ChevronDown
            :size="16"
            :stroke-width="1.75"
            class="tech-details-chevron"
            :class="{ open: dadosTecnicosAbertos }"
            aria-hidden="true"
          />
        </button>

        <div v-if="dadosTecnicosAbertos" id="painel-dados-tecnicos" class="tech-footer-panel">
          <div class="tech-kv">
            <span class="tech-kv-label">Protótipo</span>
            <span class="tech-kv-val">M3 · Pipeline B</span>
          </div>
          <div class="tech-kv">
            <span class="tech-kv-label">Transporte</span>
            <span class="tech-kv-val mono">{{ resumoTecnico.transporte }}</span>
          </div>
          <div class="tech-kv">
            <span class="tech-kv-label">Oferta GTFS</span>
            <span class="tech-kv-val mono">{{ resumoTecnico.oferta }}</span>
          </div>
          <div class="tech-kv">
            <span class="tech-kv-label">Critérios</span>
            <span class="tech-kv-val">{{ resumoTecnico.criterios }}</span>
          </div>
          <div class="tech-kv">
            <span class="tech-kv-label">Prazo global</span>
            <span class="tech-kv-val tnum">{{ resumoTecnico.prazo }}</span>
          </div>
          <div class="tech-kv">
            <span class="tech-kv-label">Mensagens</span>
            <span class="tech-kv-val mono">v{{ resumoTecnico.schema }}</span>
          </div>
          <div class="tech-kv">
            <span class="tech-kv-label">Catálogo</span>
            <span class="tech-kv-val tnum">{{ resumoTecnico.paragens }} paragens</span>
          </div>
          <div class="tech-origin-note">{{ resumoTecnico.origemDados }}</div>
        </div>
      </div>
    </aside>

    <!-- Navegação móvel recolhível (< 768 px) -->
    <div class="mobile-bar">
      <div class="mobile-brand">
        <img
          src="/assets/pentagono-urbano-logo.png"
          alt="Pentágono Urbano"
          class="brand-logo"
        />
        <div>
          <div class="brand-name">InterLink Minho</div>
          <div class="brand-org">Pentágono Urbano</div>
        </div>
      </div>
      <button
        type="button"
        class="btn btn-secondary btn-sm"
        :aria-expanded="menuMovelAberto"
        aria-controls="menu-movel-drawer"
        aria-label="Abrir ou fechar menu de navegação"
        @click="menuMovelAberto = !menuMovelAberto"
      >
        <X v-if="menuMovelAberto" :size="18" :stroke-width="1.8" aria-hidden="true" />
        <Menu v-else :size="18" :stroke-width="1.8" aria-hidden="true" />
        <span>Menu</span>
      </button>
    </div>

    <div v-if="menuMovelAberto" id="menu-movel-drawer" class="mobile-drawer">
      <nav class="nav-list" aria-label="Vistas da aplicação (telemóvel)">
        <button
          v-for="item in navItems"
          :key="item.id"
          type="button"
          class="nav-item"
          :class="{ active: activeTab === item.id }"
          :aria-current="activeTab === item.id ? 'page' : undefined"
          @click="selecionarSeparador(item.id)"
        >
          <span class="nav-item-main">
            <component :is="item.icon" :size="18" :stroke-width="1.8" class="nav-icon" aria-hidden="true" />
            <span>{{ item.label }}</span>
          </span>
          <span
            v-if="item.count !== null"
            class="nav-count"
            :class="{
              'is-danger': item.countTone === 'danger',
              'is-active': item.countTone === 'active'
            }"
          >
            {{ item.count }}
          </span>
        </button>
      </nav>

      <div class="tech-footer-panel drawer-tech-panel">
        <div class="tech-kv">
          <span class="tech-kv-label">Oferta</span>
          <span class="tech-kv-val mono">{{ resumoTecnico.oferta }}</span>
        </div>
        <div class="tech-kv">
          <span class="tech-kv-label">Critérios</span>
          <span class="tech-kv-val">{{ resumoTecnico.criterios }}</span>
        </div>
        <div class="tech-kv">
          <span class="tech-kv-label">Transporte</span>
          <span class="tech-kv-val mono">{{ resumoTecnico.transporte }}</span>
        </div>
        <div class="tech-origin-note">{{ resumoTecnico.origemDados }}</div>
      </div>
    </div>

    <!-- Área principal -->
    <div class="main-area">
      <header class="page-header">
        <div class="page-header-inner">
          <h1>{{ tituloPagina }}</h1>
          <div class="header-controls">
            <span class="api-indicator" :class="apiStatus">
              <span class="api-dot" aria-hidden="true"></span>
              <span>{{ rotuloEstadoApi }}</span>
            </span>
            <button
              type="button"
              class="btn btn-secondary btn-sm"
              :disabled="carregandoEstado"
              @click="atualizarTudoManual"
            >
              <RefreshCw
                :size="15"
                :stroke-width="1.8"
                :class="{ spin: carregandoEstado }"
                aria-hidden="true"
              />
              <span>Atualizar</span>
            </button>
          </div>
        </div>
      </header>

      <main class="page-content">
        <aside v-if="estadoSistema?.gtfs" class="estado-gtfs" role="status"
          :class="{ aviso: !estadoSistema.gtfs.configurada || !estadoSistema.gtfs.verificacao || estadoSistema.gtfs.aviso || !estadoSistema.gtfs.cobreHoje,
                    erro: apiStatus === 'error' }">
          <strong v-if="estadoSistema.gtfs.simulacao">SIMULAÇÃO · Dados de teste</strong>
          <strong>Horários GTFS · {{ estadoSistema.ofertaPlaneadaVersion.slice(0, 17) }}</strong>
          <span>{{ estadoSistema.gtfs.inicio }} — {{ estadoSistema.gtfs.fim }}</span>
          <span v-if="estadoSistema.realtime">Trip Updates · {{ estadoSistema.realtime.estado }}</span>
          <span v-if="!estadoSistema.gtfs.cobreHoje">Sem cobertura para hoje.</span>
          <span>{{ estadoGtfs }}</span>
          <span v-if="estadoSistema.gtfs.verificacao">Última verificação com sucesso em
            {{ new Date(estadoSistema.gtfs.verificacao).toLocaleString('pt-PT') }}</span>
          <span v-if="apiStatus === 'ok' && estadoSistema.gtfs.configurada && estadoSistema.gtfs.proxima">Próxima verificação automática em
            {{ new Date(estadoSistema.gtfs.proxima).toLocaleString('pt-PT') }}</span>
          <button type="button" class="btn btn-secondary btn-sm"
            :disabled="!estadoSistema.gtfs.configurada || verificando || estadoSistema.gtfs.emCurso || apiStatus === 'error'"
            @click="verificarGtfs">
            {{ verificando || estadoSistema.gtfs.emCurso ? 'A verificar…' : 'Verificar agora' }}
          </button>
          <span v-if="retornoGtfs && apiStatus === 'ok' && estadoSistema.gtfs.configurada && !estadoSistema.gtfs.aviso">{{ retornoGtfs }}</span>
        </aside>
        <div v-if="erroGlobal" class="notice notice-danger" role="alert">
          <div class="notice-body">
            <TriangleAlert :size="18" :stroke-width="1.8" class="notice-icon" aria-hidden="true" />
            <div>
              <strong>Ligação à API interrompida.</strong>
              <span> {{ erroGlobal }}</span>
            </div>
          </div>
          <button type="button" class="btn btn-secondary btn-sm" @click="atualizarTudoManual">
            Tentar novamente
          </button>
        </div>

        <NovaAnaliseView
          v-if="activeTab === 'nova-analise'"
          :paragens="paragens"
          :loading-catalog="carregandoParagens"
          :catalog-failed="erroCatalogoParagens"
          :estado-sistema="estadoSistema"
          :selected-analysis-id="selectedAnalysisId"
          @analise-atualizada="atualizarEstadoGlobal"
          @selecionar-analise="id => (selectedAnalysisId = id)"
          @abrir-resultado="abrirResultadoAnalise"
          @anunciar="anunciar"
        />

        <ResultadoExplicacaoView
          v-else-if="activeTab === 'resultado'"
          :selected-analysis-id="selectedAnalysisId"
          :estado-sistema="estadoSistema"
          @selecionar-analise="id => (selectedAnalysisId = id)"
          @ir-nova-analise="irParaNovaAnalise"
        />

        <GestaoDadosView v-else-if="activeTab === 'dados'" :estado="estadoSistema" />

        <ReavaliacaoRealtimeView
          v-else-if="activeTab === 'realtime'"
          @realtime-atualizado="atualizarEstadoGlobal"
          @anunciar="anunciar"
        />

        <DiagnosticoRejeicoesView
          v-else-if="activeTab === 'diagnostico'"
          @diagnostico-atualizado="atualizarEstadoGlobal"
          @abrir-resultado="abrirResultadoAnalise"
          @anunciar="anunciar"
        />
      </main>
    </div>
  </div>
</template>

<style scoped>
.estado-gtfs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: .35rem 1rem;
  padding: .75rem 1rem;
  font-size: .875rem;
  border-radius: .5rem;
  background: var(--c-viable-tint);
  color: var(--c-viable);
  border: 1px solid var(--c-viable-border);
}
.estado-gtfs.aviso {
  background: var(--c-warning-tint);
  color: var(--c-warning-text);
  border-color: var(--c-warning-border);
}
.estado-gtfs.erro {
  background: var(--c-danger-tint);
  color: var(--c-danger-text);
  border-color: var(--c-danger-border);
}
</style>
