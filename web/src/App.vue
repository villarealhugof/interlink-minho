<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue';
import { api } from './api.js';
import NovaAnaliseView from './components/NovaAnaliseView.vue';
import ResultadoExplicacaoView from './components/ResultadoExplicacaoView.vue';
import ReavaliacaoRealtimeView from './components/ReavaliacaoRealtimeView.vue';
import DiagnosticoRejeicoesView from './components/DiagnosticoRejeicoesView.vue';

const activeTab = ref('nova-analise');
const selectedAnalysisId = ref('');
const estadoSistema = ref(null);
const paragens = ref([]);
const erroGlobal = ref('');
const carregandoEstado = ref(false);

let timerEstado = null;

const tabs = computed(() => {
  const c = estadoSistema.value?.contadores || {};
  const rejeicoesTotal = (c.diagnosticosRejeitados || 0) + (c.pendentesOutbox || 0);
  return [
    {
      id: 'nova-analise',
      num: '01',
      titulo: 'Nova Análise',
      subtitulo: 'COMP01 · Pedido & Progresso',
      contador: c.emCurso > 0 ? `${c.emCurso} ativa` : null,
      alerta: false
    },
    {
      id: 'resultado',
      num: '02',
      titulo: 'Resultado e Explicação',
      subtitulo: 'COMP04–06 · Oferta Planeada',
      contador: c.concluidas ?? 0,
      alerta: false
    },
    {
      id: 'realtime',
      num: '03',
      titulo: 'Reavaliação Realtime',
      subtitulo: 'Inc. 2 · Captura 2026-10-19',
      contador: c.reavaliacoesRealtime ?? 0,
      alerta: false
    },
    {
      id: 'diagnostico',
      num: '04',
      titulo: 'Diagnóstico e Rejeições',
      subtitulo: 'PostgreSQL & analise.rejeitados',
      contador: rejeicoesTotal,
      alerta: rejeicoesTotal > 0
    }
  ];
});

const metaTabAtual = computed(() => {
  switch (activeTab.value) {
    case 'nova-analise':
      return {
        titulo: 'Submissão de Pedido e Acompanhamento Assíncrono',
        subtitulo: 'COMP01 → Pipeline B (B1 Seleção · B2 Pesquisa · B3 Avaliação · B4 Classificação · COMP06 Persistência)'
      };
    case 'resultado':
      return {
        titulo: 'Resultado da Análise e Explicação Técnica de Transbordos',
        subtitulo: 'Decomposição de alternativas sobre horários teóricos planeados (RB02, RB03, RB04, RB06 e RB07)'
      };
    case 'realtime':
      return {
        titulo: 'Reavaliação Operacional Offline (GTFS-Realtime)',
        subtitulo: 'Comparação lado a lado Planeado vs. Previsto sobre a captura real TUB de 2026-10-19 17:27:08 WEST'
      };
    case 'diagnostico':
      return {
        titulo: 'Auditoria de Persistência, Idempotência e Rejeições',
        subtitulo: 'Monitorização de estado em PostgreSQL, tópico analise.rejeitados e simulações T03 / T05'
      };
    default:
      return { titulo: 'InterLink Minho', subtitulo: '' };
  }
});

async function atualizarEstadoGlobal() {
  try {
    carregandoEstado.value = true;
    estadoSistema.value = await api.obterEstado();
    erroGlobal.value = '';
  } catch (e) {
    erroGlobal.value = e.message || 'Não foi possível contactar a API HTTP do Pipeline B.';
  } finally {
    carregandoEstado.value = false;
  }
}

async function carregarCatalogoParagens() {
  try {
    const res = await api.listarParagens('', 2500);
    paragens.value = res.paragens || [];
  } catch {
    paragens.value = [];
  }
}

function abrirResultadoAnalise(analysisId) {
  if (analysisId) {
    selectedAnalysisId.value = analysisId;
  }
  activeTab.value = 'resultado';
  atualizarEstadoGlobal();
}

function irParaNovaAnalise() {
  activeTab.value = 'nova-analise';
}

onMounted(async () => {
  await Promise.all([atualizarEstadoGlobal(), carregarCatalogoParagens()]);
  timerEstado = setInterval(atualizarEstadoGlobal, 5000);
});

onUnmounted(() => {
  if (timerEstado) clearInterval(timerEstado);
});
</script>

<template>
  <div class="app-shell">
    <!-- Barra Lateral Institucional (Pentágono Urbano) -->
    <aside class="sidebar">
      <div class="brand-card">
        <div class="brand-logo-wrap">
          <img
            src="/assets/pentagono-urbano-logo.png"
            alt="Logótipo Pentágono Urbano"
            class="brand-logo"
          />
        </div>
        <div>
          <div class="brand-title">InterLink Minho</div>
          <div class="brand-subtitle">Pentágono Urbano</div>
          <div class="brand-tag">Protótipo M3 · Pipeline B</div>
        </div>
      </div>

      <div class="nav-section-label">Separadores de Demonstração</div>
      <nav class="nav-list" aria-label="Navegação principal">
        <button
          v-for="tab in tabs"
          :key="tab.id"
          type="button"
          class="nav-btn"
          :class="{ active: activeTab === tab.id }"
          @click="activeTab = tab.id"
        >
          <span class="nav-btn-left">
            <span class="nav-step-index">{{ tab.num }}</span>
            <span>
              <span class="nav-btn-title">{{ tab.titulo }}</span>
              <span class="nav-btn-sub">{{ tab.subtitulo }}</span>
            </span>
          </span>
          <span
            v-if="tab.contador !== null && tab.contador !== undefined"
            class="nav-counter"
            :class="{ alert: tab.alerta && activeTab !== tab.id }"
          >
            {{ tab.contador }}
          </span>
        </button>
      </nav>

      <div class="sidebar-footer">
        <div class="gov-box">
          <div class="gov-box-header">
            <span>Governação &amp; Versões</span>
            <span
              class="status-dot"
              :class="{ offline: !!erroGlobal }"
              :title="erroGlobal ? 'API indisponível' : 'API & Persistência ativas'"
            ></span>
          </div>
          <div class="gov-row">
            <span>Transporte</span>
            <strong>{{ estadoSistema?.modoTransporte?.toUpperCase() || '—' }}</strong>
          </div>
          <div class="gov-row">
            <span>Oferta GTFS</span>
            <strong>{{ estadoSistema?.ofertaPlaneadaVersion || 'TUB-2026-v1' }}</strong>
          </div>
          <div class="gov-row">
            <span>Critérios (COMP09)</span>
            <strong>v{{ estadoSistema?.criteriosVersion || '1.0' }} (120s / 1200s)</strong>
          </div>
          <div class="gov-row">
            <span>SLA Global</span>
            <strong>{{ estadoSistema?.prazoGlobalSeg || 60 }} s (deadlineAt)</strong>
          </div>
          <div class="gov-row">
            <span>Paragens TUB</span>
            <strong>{{ estadoSistema?.totalParagensCatalogadas || paragens.length || '—' }}</strong>
          </div>
        </div>
      </div>
    </aside>

    <!-- Área Principal -->
    <div class="main-area">
      <header class="topbar">
        <div>
          <h1 class="topbar-title">{{ metaTabAtual.titulo }}</h1>
          <p class="topbar-subtitle">{{ metaTabAtual.subtitulo }}</p>
        </div>
        <div class="topbar-actions">
          <span class="badge badge-primary">
            Schema MSG01–MSG05 v{{ estadoSistema?.schemaVersion || '1.0' }}
          </span>
          <span class="badge badge-neutral">
            Análises: {{ estadoSistema?.contadores?.totalAnalises ?? 0 }}
          </span>
          <button
            type="button"
            class="btn btn-outline btn-sm"
            :disabled="carregandoEstado"
            @click="atualizarEstadoGlobal"
          >
            ↻ Atualizar Estado
          </button>
        </div>
      </header>

      <main class="page-container">
        <div v-if="erroGlobal" class="alert-banner error">
          <div>
            <strong>Ligação à API interrompida:</strong> {{ erroGlobal }}
          </div>
          <button type="button" class="btn btn-sm btn-outline" @click="atualizarEstadoGlobal">
            Tentar novamente
          </button>
        </div>

        <NovaAnaliseView
          v-if="activeTab === 'nova-analise'"
          :paragens="paragens"
          :estado-sistema="estadoSistema"
          @analise-atualizada="atualizarEstadoGlobal"
          @abrir-resultado="abrirResultadoAnalise"
        />

        <ResultadoExplicacaoView
          v-else-if="activeTab === 'resultado'"
          :selected-analysis-id="selectedAnalysisId"
          @selecionar-analise="id => (selectedAnalysisId = id)"
          @ir-nova-analise="irParaNovaAnalise"
        />

        <ReavaliacaoRealtimeView
          v-else-if="activeTab === 'realtime'"
          @realtime-atualizado="atualizarEstadoGlobal"
        />

        <DiagnosticoRejeicoesView
          v-else-if="activeTab === 'diagnostico'"
          @diagnostico-atualizado="atualizarEstadoGlobal"
          @abrir-resultado="abrirResultadoAnalise"
        />
      </main>
    </div>
  </div>
</template>
