<script setup>
import { ref, computed, watch, nextTick, onMounted, onUnmounted } from 'vue';
import { ArrowLeftRight, Check, TriangleAlert, Clock } from 'lucide-vue-next';
import {
  api,
  varianteEstadoAnalise,
  formatarDataPt,
  formatarJanelaHoraria,
  formatarDataHoraCurta
} from '../api.js';
import StopCombobox from './ui/StopCombobox.vue';
import StatusBadge from './ui/StatusBadge.vue';
import TechnicalDetails from './ui/TechnicalDetails.vue';

const props = defineProps({
  paragens: { type: Array, default: () => [] },
  loadingCatalog: { type: Boolean, default: false },
  catalogFailed: { type: Boolean, default: false },
  estadoSistema: { type: Object, default: null },
  selectedAnalysisId: { type: String, default: '' }
});

const emit = defineEmits(['analise-atualizada', 'selecionar-analise', 'abrir-resultado', 'anunciar']);

const form = ref({
  origemId: '',
  destinoId: '',
  dataAnalise: '2026-06-15',
  horaInicio: '08:00',
  horaFim: '09:00',
  maxTransbordos: 1,
  ofertaVersion: 'TUB-2026-v1',
  criteriosVersion: '1.0'
});

const submetendo = ref(false);
const erroSubmissao = ref('');
const analiseAtiva = ref(null);
const resultadoAtivo = ref(null);
const ocorrenciasAtivas = ref([]);
const msg01Enviada = ref(null);
const historicoRecente = ref([]);
const carregandoHistorico = ref(false);
const painelProgressoRef = ref(null);

let timerPolling = null;
let ultimoEstadoAnunciado = '';

const ofertaLabel = computed(() => props.estadoSistema?.ofertaPlaneadaVersion || form.value.ofertaVersion);
const criteriosLabel = computed(() => {
  const c = props.estadoSistema?.criterios;
  if (c) {
    return `${c.criteriosVersion} (mín. ${c.tempoMinimoSeg} s · espera prolongada acima de ${c.limiarEsperaProlongadaSeg} s)`;
  }
  return form.value.criteriosVersion;
});

function aplicarExemplo186Para16(maxTr) {
  form.value.origemId = '186';
  form.value.destinoId = '16';
  form.value.dataAnalise = '2026-06-15';
  form.value.horaInicio = '08:00';
  form.value.horaFim = '09:00';
  form.value.maxTransbordos = maxTr;
  erroSubmissao.value = '';
}

function inverterOrigemDestino() {
  const tmp = form.value.origemId;
  form.value.origemId = form.value.destinoId;
  form.value.destinoId = tmp;
}

const passosProgresso = computed(() => {
  const a = analiseAtiva.value;
  if (!a) return [];

  const cod = a.estadoCodigo || '';
  const seq = a.ultimaSequencia ?? 0;
  const falhouTerminal = cod === 'EXPIRADA' || cod === 'FALHADA';

  let indiceAtual = 0;
  if (cod === 'PENDENTE') indiceAtual = 0;
  else if (cod === 'EM_PROCESSAMENTO') indiceAtual = 1;
  else if (cod === 'A_PERSISTIR') indiceAtual = 2;
  else if (cod === 'CONCLUIDA') indiceAtual = 3;
  else if (falhouTerminal) {
    indiceAtual = seq >= 4 ? 3 : seq >= 1 ? 1 : 0;
  }

  const etapas = [
    { id: 'pendente', titulo: 'Pendente', desc: 'Pedido registado' },
    { id: 'processamento', titulo: 'Em processamento', desc: 'Seleção, pesquisa e avaliação' },
    { id: 'persistir', titulo: 'A persistir', desc: 'Classificação pronta para gravação' },
    {
      id: 'final',
      titulo: falhouTerminal ? a.estado : 'Concluída',
      desc: falhouTerminal ? 'Análise terminada sem resultado' : 'Resultado disponível para consulta'
    }
  ];

  return etapas.map((et, idx) => {
    let estado = 'waiting';
    if (falhouTerminal && idx === 3) estado = 'expired';
    else if (cod === 'CONCLUIDA') estado = 'done';
    else if (idx < indiceAtual) estado = 'done';
    else if (idx === indiceAtual) estado = falhouTerminal ? 'expired' : 'current';
    return { ...et, estado };
  });
});

function formatarPercurso(pedido) {
  if (!pedido) return 'Percurso indisponível';
  const orig = pedido.origemNome ? `${pedido.origemNome} (${pedido.origemId})` : `Paragem ${pedido.origemId}`;
  const dest = pedido.destinoNome ? `${pedido.destinoNome} (${pedido.destinoId})` : `Paragem ${pedido.destinoId}`;
  return `${orig} para ${dest}`;
}

function pararPolling() {
  if (timerPolling) {
    clearInterval(timerPolling);
    timerPolling = null;
  }
}

async function carregarHistoricoRecente() {
  try {
    carregandoHistorico.value = true;
    const res = await api.listarAnalises();
    historicoRecente.value = (res.analises || []).slice(0, 8);
  } catch {
    // Erro de API já reportado pelo cabeçalho global
  } finally {
    carregandoHistorico.value = false;
  }
}

async function consultarEstadoAnalise(analysisId) {
  try {
    const det = await api.obterDetalheAnalise(analysisId);
    analiseAtiva.value = det.analise;
    resultadoAtivo.value = det.resultado;
    ocorrenciasAtivas.value = det.ocorrencias || [];

    const chaveEstado = `${det.analise?.analysisId}:${det.analise?.estadoCodigo}`;
    if (chaveEstado !== ultimoEstadoAnunciado && det.analise?.estado) {
      ultimoEstadoAnunciado = chaveEstado;
      emit('anunciar', `Estado da análise atualizado para ${det.analise.estado}.`);
    }

    if (det.analise?.terminal) {
      pararPolling();
      await carregarHistoricoRecente();
      emit('analise-atualizada');
    }
  } catch {
    pararPolling();
  }
}

function iniciarPolling(analysisId) {
  pararPolling();
  timerPolling = setInterval(() => consultarEstadoAnalise(analysisId), 500);
}

function normalizarHoraEnvio(valor) {
  const limpo = String(valor || '').trim();
  return limpo.length === 5 ? `${limpo}:00` : limpo;
}

async function submeterFormulario() {
  if (submetendo.value) return;
  erroSubmissao.value = '';

  const orig = String(form.value.origemId || '').trim();
  const dest = String(form.value.destinoId || '').trim();
  if (!orig || !dest) {
    erroSubmissao.value = 'Selecione uma paragem de origem e uma paragem de destino válidas antes de continuar.';
    return;
  }
  if (orig === dest) {
    erroSubmissao.value = 'A paragem de origem e a paragem de destino têm de ser diferentes.';
    return;
  }

  submetendo.value = true;
  pararPolling();

  try {
    const payload = {
      origemId: orig,
      destinoId: dest,
      dataAnalise: form.value.dataAnalise,
      horaInicio: normalizarHoraEnvio(form.value.horaInicio),
      horaFim: normalizarHoraEnvio(form.value.horaFim),
      maxTransbordos: Number(form.value.maxTransbordos),
      criteriosVersion: props.estadoSistema?.criteriosVersion || form.value.criteriosVersion
    };

    const resp = await api.submeterAnalise(payload);
    analiseAtiva.value = resp.analise;
    msg01Enviada.value = resp.msg01;
    resultadoAtivo.value = null;
    ocorrenciasAtivas.value = [];
    ultimoEstadoAnunciado = `${resp.analise.analysisId}:${resp.analise.estadoCodigo}`;

    emit('selecionar-analise', resp.analise.analysisId);
    emit('analise-atualizada');
    emit('anunciar', 'Pedido de análise submetido.');

    await consultarEstadoAnalise(resp.analise.analysisId);
    if (!analiseAtiva.value?.terminal) {
      iniciarPolling(resp.analise.analysisId);
    } else {
      await carregarHistoricoRecente();
    }
  } catch (e) {
    erroSubmissao.value = e.message || 'Não foi possível submeter o pedido de análise.';
  } finally {
    submetendo.value = false;
  }
}

async function acompanharAnalise(item) {
  pararPolling();
  msg01Enviada.value = null;
  emit('selecionar-analise', item.analysisId);
  await consultarEstadoAnalise(item.analysisId);
  if (analiseAtiva.value && !analiseAtiva.value.terminal) {
    iniciarPolling(item.analysisId);
  }
  await nextTick();
  painelProgressoRef.value?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  emit('anunciar', `A acompanhar a análise de ${formatarPercurso(item.pedido)}.`);
}

watch(
  () => props.estadoSistema,
  est => {
    if (est?.ofertaPlaneadaVersion) form.value.ofertaVersion = est.ofertaPlaneadaVersion;
    if (est?.criteriosVersion) form.value.criteriosVersion = est.criteriosVersion;
  },
  { immediate: true }
);

onMounted(async () => {
  await carregarHistoricoRecente();
  if (props.selectedAnalysisId) {
    await consultarEstadoAnalise(props.selectedAnalysisId);
    if (analiseAtiva.value && !analiseAtiva.value.terminal) {
      iniciarPolling(props.selectedAnalysisId);
    }
  }
});

onUnmounted(pararPolling);
</script>

<template>
  <div class="stack-lg">
    <!-- Formulário principal: Definir percurso -->
    <section class="panel" aria-labelledby="titulo-definir-percurso">
      <div class="panel-header">
        <div>
          <h2 id="titulo-definir-percurso">Definir percurso</h2>
          <p class="section-sub">
            Escolha as paragens e a janela horária para verificar as alternativas e a viabilidade dos transbordos.
          </p>
        </div>
      </div>

      <form @submit.prevent="submeterFormulario" novalidate>
        <!-- Linha 1: Origem, inversão e Destino -->
        <div class="route-row">
          <StopCombobox
            v-model="form.origemId"
            :paragens="paragens"
            :loading-catalog="loadingCatalog"
            :catalog-failed="catalogFailed"
            label="Origem"
            placeholder="Pesquisar paragem de origem por nome ou código"
            required
          />

          <div class="swap-slot">
            <button
              type="button"
              class="btn btn-secondary btn-icon-only"
              aria-label="Inverter origem e destino"
              title="Inverter origem e destino"
              @click="inverterOrigemDestino"
            >
              <ArrowLeftRight :size="18" :stroke-width="1.8" aria-hidden="true" />
            </button>
          </div>

          <StopCombobox
            v-model="form.destinoId"
            :paragens="paragens"
            :loading-catalog="loadingCatalog"
            :catalog-failed="catalogFailed"
            label="Destino"
            placeholder="Pesquisar paragem de destino por nome ou código"
            required
          />
        </div>

        <!-- Linha 2: Data, Das, Até, Máximo de transbordos -->
        <div class="params-row">
          <div class="field">
            <label class="field-label" for="campo-data">Data de serviço</label>
            <input
              id="campo-data"
              v-model="form.dataAnalise"
              type="date"
              class="field-input tnum"
              required
            />
          </div>

          <div class="field">
            <label class="field-label" for="campo-hora-inicio">Das</label>
            <input
              id="campo-hora-inicio"
              v-model="form.horaInicio"
              type="text"
              inputmode="numeric"
              pattern="^\d{2}:\d{2}(:\d{2})?$"
              class="field-input tnum"
              placeholder="08:00"
              required
            />
          </div>

          <div class="field">
            <label class="field-label" for="campo-hora-fim">Até</label>
            <input
              id="campo-hora-fim"
              v-model="form.horaFim"
              type="text"
              inputmode="numeric"
              pattern="^\d{2}:\d{2}(:\d{2})?$"
              class="field-input tnum"
              placeholder="09:00"
              required
            />
          </div>

          <div class="field">
            <label class="field-label" for="campo-max-tr">Máximo de transbordos</label>
            <select id="campo-max-tr" v-model.number="form.maxTransbordos" class="field-select">
              <option :value="0">0 — Só ligações diretas</option>
              <option :value="1">Até 1 transbordo</option>
              <option :value="2">Até 2 transbordos</option>
            </select>
          </div>
        </div>

        <!-- Referência em modo de leitura da oferta e critérios -->
        <div class="form-meta-line">
          <span>Oferta ativa: <strong class="mono" :title="ofertaLabel">{{ ofertaLabel.slice(0, 17) }}</strong></span>
          <span>Critérios: <strong>{{ criteriosLabel }}</strong></span>
        </div>

        <div v-if="erroSubmissao" class="notice notice-danger mt-4" role="alert">
          <div class="notice-body">
            <TriangleAlert :size="18" :stroke-width="1.8" class="notice-icon" aria-hidden="true" />
            <span>{{ erroSubmissao }}</span>
          </div>
        </div>

        <!-- Base do formulário: atalhos secundários e ação principal -->
        <div class="form-footer">
          <div class="preset-group">
            <div class="preset-actions">
              <button
                type="button"
                class="btn btn-secondary btn-sm"
                @click="aplicarExemplo186Para16(1)"
              >
                Exemplo com transbordo
              </button>
              <button
                type="button"
                class="btn btn-secondary btn-sm"
                @click="aplicarExemplo186Para16(0)"
              >
                Só ligações diretas
              </button>
            </div>
            <p class="preset-caption">
              Preenche o caso 186 para 16 (15/06/2026, 08:00 às 09:00). O exemplo com transbordo permite até um transbordo e inclui também a viagem direta.
            </p>
          </div>

          <button type="submit" class="btn btn-primary" :disabled="submetendo">
            <Clock v-if="submetendo" :size="17" :stroke-width="1.8" aria-hidden="true" />
            <span>{{ submetendo ? 'A submeter pedido…' : 'Analisar percurso' }}</span>
          </button>
        </div>
      </form>
    </section>

    <!-- Painel de progresso (visível apenas quando há uma análise submetida ou em acompanhamento) -->
    <section
      v-if="analiseAtiva"
      ref="painelProgressoRef"
      class="panel scroll-target"
      aria-labelledby="titulo-progresso"
    >
      <div class="panel-header">
        <div>
          <h2 id="titulo-progresso">Progresso</h2>
          <p class="section-sub">
            {{ formatarPercurso(analiseAtiva.pedido) }} ·
            <span class="tnum">{{ formatarDataPt(analiseAtiva.pedido?.dataAnalise) }}</span>,
            <span class="tnum">{{ formatarJanelaHoraria(analiseAtiva.pedido?.horaInicio, analiseAtiva.pedido?.horaFim) }}</span>
          </p>
        </div>

        <div class="inline-wrap">
          <StatusBadge
            :variant="varianteEstadoAnalise(analiseAtiva.estado)"
            :label="analiseAtiva.estado"
            :icon="analiseAtiva.estadoCodigo === 'CONCLUIDA' ? 'check' : analiseAtiva.estadoCodigo === 'EXPIRADA' || analiseAtiva.estadoCodigo === 'FALHADA' ? 'alert' : 'dot'"
          />
          <button
            v-if="analiseAtiva.estadoCodigo === 'CONCLUIDA'"
            type="button"
            class="btn btn-primary btn-sm"
            @click="emit('abrir-resultado', analiseAtiva.analysisId)"
          >
            Ver resultado
          </button>
        </div>
      </div>

      <ol class="progress-steps" aria-label="Estados da análise">
        <li
          v-for="passo in passosProgresso"
          :key="passo.id"
          class="progress-step"
          :class="passo.estado"
        >
          <div class="progress-step-head">
            <Check v-if="passo.estado === 'done'" :size="15" :stroke-width="2" aria-hidden="true" />
            <TriangleAlert v-else-if="passo.estado === 'expired'" :size="15" :stroke-width="1.9" aria-hidden="true" />
            <span>{{ passo.titulo }}</span>
          </div>
          <p class="progress-step-desc">{{ passo.desc }}</p>
        </li>
      </ol>

      <div
        v-if="analiseAtiva.estadoCodigo === 'CONCLUIDA'"
        class="notice notice-viable"
      >
        <div class="notice-body">
          <Check :size="18" :stroke-width="2" class="notice-icon" aria-hidden="true" />
          <span>
            Análise concluída com
            <strong class="tnum">{{ resultadoAtivo?.alternativas?.length ?? 0 }}</strong>
            alternativa(s) registada(s).
          </span>
        </div>
        <button
          type="button"
          class="btn btn-primary btn-sm"
          @click="emit('abrir-resultado', analiseAtiva.analysisId)"
        >
          Ver resultado
        </button>
      </div>

      <div
        v-else-if="analiseAtiva.terminal"
        class="notice notice-danger"
      >
        <div class="notice-body">
          <TriangleAlert :size="18" :stroke-width="1.8" class="notice-icon" aria-hidden="true" />
          <span>
            A análise terminou no estado <strong>{{ analiseAtiva.estado }}</strong> e não produziu resultado final.
          </span>
        </div>
      </div>

      <TechnicalDetails
        label="Ver detalhes técnicos"
        open-label="Ocultar detalhes técnicos"
        class="drawer-tech-panel"
      >
        <div class="stack-md">
          <dl class="meta-dl">
            <div>
              <dt>Identificador da análise</dt>
              <dd class="mono">{{ analiseAtiva.analysisId }}</dd>
            </div>
            <div>
              <dt>Última etapa concluída</dt>
              <dd class="mono">{{ analiseAtiva.ultimaEtapaConcluida }} (seq. {{ analiseAtiva.ultimaSequencia }})</dd>
            </div>
            <div>
              <dt>Submetida em</dt>
              <dd class="tnum">{{ formatarDataHoraCurta(analiseAtiva.criadoEm) }}</dd>
            </div>
            <div>
              <dt>Prazo limite (deadlineAt)</dt>
              <dd class="tnum">{{ formatarDataHoraCurta(analiseAtiva.deadlineAt) }}</dd>
            </div>
            <div>
              <dt>Versão da oferta</dt>
              <dd class="mono">{{ analiseAtiva.ofertaVersion }}</dd>
              <dd v-if="analiseAtiva.avisoCatalogo">{{ analiseAtiva.avisoCatalogo }}</dd>
            </div>
            <div>
              <dt>Versão dos critérios</dt>
              <dd class="mono">{{ analiseAtiva.criteriosVersion }}</dd>
            </div>
          </dl>

          <div v-if="ocorrenciasAtivas.length > 0" class="stack-sm">
            <h3>Ocorrências registadas</h3>
            <div v-for="(oc, idx) in ocorrenciasAtivas" :key="idx" class="notice notice-danger">
              <div class="notice-body">
                <TriangleAlert :size="16" :stroke-width="1.8" class="notice-icon" aria-hidden="true" />
                <span>
                  <strong class="mono">{{ oc.code }}</strong> — {{ oc.reason }}
                </span>
              </div>
            </div>
          </div>

          <div v-if="msg01Enviada" class="stack-sm">
            <h3>Envelope MSG01 enviado</h3>
            <pre class="json-block">{{ JSON.stringify(msg01Enviada, null, 2) }}</pre>
          </div>
        </div>
      </TechnicalDetails>
    </section>

    <!-- Análises recentes -->
    <section class="stack-md" aria-labelledby="titulo-analises-recentes">
      <div class="panel-header mb-0">
        <div>
          <h2 id="titulo-analises-recentes">Análises recentes</h2>
          <p class="section-sub">Acompanhe o estado ou abra diretamente o resultado de análises anteriores.</p>
        </div>
      </div>

      <div v-if="carregandoHistorico && historicoRecente.length === 0" class="panel">
        <p class="section-sub">A carregar análises recentes…</p>
      </div>

      <div v-else-if="historicoRecente.length === 0" class="panel empty-state">
        <div class="empty-state-title">Sem análises registadas</div>
        <p class="empty-state-text">
          Quando submeter um percurso acima, o histórico recente ficará disponível aqui para acompanhamento e consulta.
        </p>
      </div>

      <div v-else class="table-scroll">
        <table class="data-table">
          <thead>
            <tr>
              <th>Percurso</th>
              <th>Data e janela</th>
              <th>Máx. transbordos</th>
              <th>Estado</th>
              <th class="text-right">Ações</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="item in historicoRecente"
              :key="item.analysisId"
              :class="{ 'is-selected-row': analiseAtiva?.analysisId === item.analysisId }"
            >
              <td>
                <div class="cell-primary">
                  {{ item.pedido?.origemNome || `Paragem ${item.pedido?.origemId}` }}
                  para
                  {{ item.pedido?.destinoNome || `Paragem ${item.pedido?.destinoId}` }}
                </div>
                <div class="cell-secondary mono">
                  {{ item.pedido?.origemId }} para {{ item.pedido?.destinoId }}
                </div>
              </td>
              <td class="tnum">
                <div class="cell-primary">{{ formatarDataPt(item.pedido?.dataAnalise) }}</div>
                <div class="cell-secondary">{{ formatarJanelaHoraria(item.pedido?.horaInicio, item.pedido?.horaFim) }}</div>
              </td>
              <td class="tnum">
                {{ item.pedido?.maxTransbordos === 0 ? 'Só diretas' : `Até ${item.pedido?.maxTransbordos}` }}
              </td>
              <td>
                <StatusBadge
                  :variant="varianteEstadoAnalise(item.estado)"
                  :label="item.estado"
                  :icon="item.estadoCodigo === 'CONCLUIDA' ? 'check' : item.estadoCodigo === 'EXPIRADA' || item.estadoCodigo === 'FALHADA' ? 'alert' : 'dot'"
                />
              </td>
              <td>
                <div class="table-actions">
                  <button
                    type="button"
                    class="btn btn-secondary btn-sm"
                    :aria-pressed="analiseAtiva?.analysisId === item.analysisId"
                    @click="acompanharAnalise(item)"
                  >
                    {{ analiseAtiva?.analysisId === item.analysisId ? 'Em acompanhamento' : 'Acompanhar' }}
                  </button>
                  <button
                    v-if="item.estadoCodigo === 'CONCLUIDA'"
                    type="button"
                    class="btn btn-primary btn-sm"
                    @click="emit('abrir-resultado', item.analysisId)"
                  >
                    Ver resultado
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>
