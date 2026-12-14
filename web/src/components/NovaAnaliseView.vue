<script setup>
import { ref, computed, watch, onMounted, onUnmounted } from 'vue';
import { api, classeEstadoAnalise, formatarDataHoraCurta } from '../api.js';

const props = defineProps({
  paragens: { type: Array, default: () => [] },
  estadoSistema: { type: Object, default: null }
});

const emit = defineEmits(['analise-atualizada', 'abrir-resultado']);

const form = ref({
  origemId: '186',
  destinoId: '16',
  dataAnalise: '2026-06-15',
  horaInicio: '08:00:00',
  horaFim: '09:00:00',
  maxTransbordos: 1,
  ofertaVersion: 'TUB-2026-v1',
  criteriosVersion: '1.0'
});

const submetendo = ref(false);
const erroSubmissao = ref('');
const analiseAtiva = ref(null);
const resultadoAtivo = ref(null);
const msg01Enviada = ref(null);
const mostrarMsg01 = ref(false);
const historicoRecente = ref([]);

let timerPolling = null;

const mapaParagens = computed(() => {
  const m = new Map();
  for (const p of props.paragens) {
    m.set(String(p.stopId), p);
  }
  return m;
});

const nomeOrigem = computed(() => mapaParagens.value.get(String(form.value.origemId).trim())?.nome || '');
const nomeDestino = computed(() => mapaParagens.value.get(String(form.value.destinoId).trim())?.nome || '');

function aplicarAtalho186Para16(maxTr = 1) {
  form.value = {
    origemId: '186',
    destinoId: '16',
    dataAnalise: '2026-06-15',
    horaInicio: '08:00:00',
    horaFim: '09:00:00',
    maxTransbordos: maxTr,
    ofertaVersion: props.estadoSistema?.ofertaPlaneadaVersion || 'TUB-2026-v1',
    criteriosVersion: props.estadoSistema?.criteriosVersion || '1.0'
  };
  erroSubmissao.value = '';
}

function inverterOrigemDestino() {
  const tmp = form.value.origemId;
  form.value.origemId = form.value.destinoId;
  form.value.destinoId = tmp;
}

const passosEstadoOficial = computed(() => {
  const a = analiseAtiva.value;
  const cod = a?.estadoCodigo || '';
  const seq = a?.ultimaSequencia ?? 0;

  let indiceAtual = -1;
  if (cod === 'PENDENTE') indiceAtual = 0;
  else if (cod === 'EM_PROCESSAMENTO') indiceAtual = 1;
  else if (cod === 'A_PERSISTIR') indiceAtual = 2;
  else if (cod === 'CONCLUIDA') indiceAtual = 3;
  else if (cod === 'EXPIRADA' || cod === 'FALHADA') {
    indiceAtual = seq >= 4 ? 3 : seq >= 1 ? 1 : 0;
  }

  const falhouTerminal = cod === 'EXPIRADA' || cod === 'FALHADA';

  const definicao = [
    {
      num: '1',
      titulo: 'Pendente',
      desc: 'COMP01 registou pedido e publicou MSG01'
    },
    {
      num: '2',
      titulo: 'Em processamento',
      desc: 'Filtros B1, B2 e B3 a enriquecer alternativas'
    },
    {
      num: '3',
      titulo: 'A persistir',
      desc: 'B4 classificou MSG05 · aguarda COMP06'
    },
    {
      num: '4',
      titulo: falhouTerminal ? (a?.estado || 'Expirada') : 'Concluída',
      desc: falhouTerminal
        ? 'Prazo deadlineAt excedido ou rejeição'
        : 'Resultado imutável gravado em PostgreSQL'
    }
  ];

  return definicao.map((p, idx) => {
    let estadoPasso = 'waiting';
    if (!a) {
      estadoPasso = 'waiting';
    } else if (falhouTerminal && idx === 3) {
      estadoPasso = 'expired';
    } else if (cod === 'CONCLUIDA') {
      estadoPasso = 'done';
    } else if (idx < indiceAtual) {
      estadoPasso = 'done';
    } else if (idx === indiceAtual) {
      estadoPasso = falhouTerminal ? 'expired' : 'current';
    }
    return { ...p, estadoPasso };
  });
});

const etapasFiltros = computed(() => {
  const a = analiseAtiva.value;
  const seq = a?.ultimaSequencia ?? -1;
  const concluida = a?.estadoCodigo === 'CONCLUIDA';

  const lista = [
    { codigo: 'COMP01', label: 'COMP01 · Pedido (MSG01)', minSeq: 1 },
    { codigo: 'COMP02_B1', label: 'B1 · Serviços Ativos (MSG02)', minSeq: 2 },
    { codigo: 'COMP03_B2', label: 'B2 · Pesquisa Ligações (MSG03)', minSeq: 3 },
    { codigo: 'COMP04_B3', label: 'B3 · Avaliação Tempos (MSG04)', minSeq: 4 },
    { codigo: 'COMP05_B4', label: 'B4 · Classificação (MSG05)', minSeq: 5 },
    { codigo: 'COMP06', label: 'COMP06 · Persistência Final', minSeq: 6 }
  ];

  return lista.map(item => {
    if (!a) return { ...item, status: 'idle' };
    if (concluida) return { ...item, status: 'done' };
    // Em ContratoEstadoPipeline:
    // Pendente => ultimaSequencia = 1 (MSG01 emitida)
    // B1 concluído => ultimaSequencia = 1 / etapa COMP02_B1? Vamos considerar ambos:
    const etapaAtual = a.ultimaEtapaConcluida || '';
    const ordemEtapas = ['COMP01', 'COMP02_B1', 'COMP03_B2', 'COMP04_B3', 'COMP05_B4', 'COMP06'];
    const idxConcluida = ordemEtapas.indexOf(etapaAtual);
    const idxItem = ordemEtapas.indexOf(item.codigo);

    if (idxItem <= idxConcluida || (idxItem === 0 && seq >= 1)) {
      return { ...item, status: 'done' };
    }
    if (idxItem === idxConcluida + 1 && !a.terminal) {
      return { ...item, status: 'active' };
    }
    return { ...item, status: 'idle' };
  });
});

function pararPolling() {
  if (timerPolling) {
    clearInterval(timerPolling);
    timerPolling = null;
  }
}

async function carregarHistoricoRecente() {
  try {
    const res = await api.listarAnalises();
    historicoRecente.value = (res.analises || []).slice(0, 6);
  } catch {
    // silencioso
  }
}

async function consultarEstadoAnalise(analysisId) {
  try {
    const det = await api.obterDetalheAnalise(analysisId);
    analiseAtiva.value = det.analise;
    resultadoAtivo.value = det.resultado;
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
  timerPolling = setInterval(() => consultarEstadoAnalise(analysisId), 450);
}

async function submeterFormulario() {
  erroSubmissao.value = '';
  submetendo.value = true;
  pararPolling();

  try {
    const payload = {
      origemId: String(form.value.origemId).trim(),
      destinoId: String(form.value.destinoId).trim(),
      dataAnalise: form.value.dataAnalise,
      horaInicio: form.value.horaInicio.length === 5 ? `${form.value.horaInicio}:00` : form.value.horaInicio,
      horaFim: form.value.horaFim.length === 5 ? `${form.value.horaFim}:00` : form.value.horaFim,
      maxTransbordos: Number(form.value.maxTransbordos),
      ofertaVersion: form.value.ofertaVersion,
      criteriosVersion: form.value.criteriosVersion
    };

    const resp = await api.submeterAnalise(payload);
    analiseAtiva.value = resp.analise;
    msg01Enviada.value = resp.msg01;
    resultadoAtivo.value = null;

    emit('analise-atualizada');
    await consultarEstadoAnalise(resp.analise.analysisId);

    if (!analiseAtiva.value?.terminal) {
      iniciarPolling(resp.analise.analysisId);
    } else {
      await carregarHistoricoRecente();
    }
  } catch (e) {
    erroSubmissao.value = e.message || 'Falha ao submeter o pedido de análise.';
  } finally {
    submetendo.value = false;
  }
}

async function selecionarDoHistorico(a) {
  pararPolling();
  await consultarEstadoAnalise(a.analysisId);
  if (!a.terminal) {
    iniciarPolling(a.analysisId);
  }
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
  if (historicoRecente.value.length > 0 && !analiseAtiva.value) {
    await consultarEstadoAnalise(historicoRecente.value[0].analysisId);
  }
});

onUnmounted(pararPolling);
</script>

<template>
  <div class="nova-analise-page" style="display: flex; flex-direction: column; gap: 20px">
    <!-- Barra de Atalhos Rápidos de Demonstração -->
    <section class="card" style="padding: 15px 20px">
      <div style="display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap">
        <div>
          <span class="badge badge-primary" style="margin-right: 8px">Atalhos Oficiais M3</span>
          <span style="font-size: 13px; color: var(--c-text)">
            Preenchimento imediato do caso de referência validado sobre a rede dos Transportes Urbanos de Braga (TUB):
          </span>
        </div>
        <div style="display: flex; gap: 8px; flex-wrap: wrap">
          <button type="button" class="btn btn-primary btn-sm" @click="aplicarAtalho186Para16(1)">
            ★ Caso de Referência 186 → 16 (até 1 transbordo)
          </button>
          <button type="button" class="btn btn-outline btn-sm" @click="aplicarAtalho186Para16(0)">
            Ligação Direta 186 → 16 (maxTransbordos = 0)
          </button>
        </div>
      </div>
    </section>

    <div class="grid-2">
      <!-- Coluna Esquerda: Formulário Técnico COMP01 -->
      <section class="card">
        <div class="card-header">
          <div>
            <h2 class="card-title">Formulário Técnico de Submissão (COMP01)</h2>
            <p class="card-subtitle">
              Gera envelope <code>MSG01</code> com <code>analysisId</code> único e prazo <code>deadlineAt = +60 s</code>
            </p>
          </div>
          <span class="badge badge-neutral mono">analise.pedido</span>
        </div>

        <datalist id="catalogo-paragens-tub">
          <option v-for="p in paragens" :key="p.stopId" :value="p.stopId">
            {{ p.stopId }} — {{ p.nome }}
          </option>
        </datalist>

        <form @submit.prevent="submeterFormulario" style="display: flex; flex-direction: column; gap: 15px">
          <div style="display: grid; grid-template-columns: 1fr auto 1fr; gap: 10px; align-items: end">
            <div class="form-group">
              <label class="form-label" for="campo-origem">
                <span>Paragem de Origem (<code>origemId</code>)</span>
              </label>
              <input
                id="campo-origem"
                v-model="form.origemId"
                list="catalogo-paragens-tub"
                class="form-control mono"
                placeholder="Ex.: 186"
                required
              />
            </div>

            <button
              type="button"
              class="btn btn-outline"
              title="Inverter origem e destino"
              style="padding: 9px 12px"
              @click="inverterOrigemDestino"
            >
              ⇄
            </button>

            <div class="form-group">
              <label class="form-label" for="campo-destino">
                <span>Paragem de Destino (<code>destinoId</code>)</span>
              </label>
              <input
                id="campo-destino"
                v-model="form.destinoId"
                list="catalogo-paragens-tub"
                class="form-control mono"
                placeholder="Ex.: 16"
                required
              />
            </div>
          </div>

          <!-- Resolução legível RNF05 das paragens selecionadas -->
          <div
            style="
              background: var(--c-surface-alt);
              border: 1px solid var(--c-border);
              border-radius: 10px;
              padding: 10px 13px;
              font-size: 12.5px;
              display: flex;
              align-items: center;
              justify-content: space-between;
              gap: 10px;
              flex-wrap: wrap;
            "
          >
            <div>
              <span style="color: var(--c-muted)">Origem:</span>
              <strong style="margin-left: 5px; color: var(--c-heading)">
                {{ nomeOrigem ? `${nomeOrigem} (#${form.origemId})` : `ID ${form.origemId || '—'}` }}
              </strong>
            </div>
            <span style="color: var(--c-primary); font-weight: 800">→</span>
            <div>
              <span style="color: var(--c-muted)">Destino:</span>
              <strong style="margin-left: 5px; color: var(--c-heading)">
                {{ nomeDestino ? `${nomeDestino} (#${form.destinoId})` : `ID ${form.destinoId || '—'}` }}
              </strong>
            </div>
          </div>

          <div class="grid-3">
            <div class="form-group">
              <label class="form-label" for="campo-data">Data de Serviço</label>
              <input
                id="campo-data"
                v-model="form.dataAnalise"
                type="date"
                class="form-control mono"
                required
              />
            </div>

            <div class="form-group">
              <label class="form-label" for="campo-hora-inicio">Janela Início</label>
              <input
                id="campo-hora-inicio"
                v-model="form.horaInicio"
                type="text"
                pattern="^\d{2}:\d{2}(:\d{2})?$"
                class="form-control mono"
                placeholder="08:00:00"
                required
              />
            </div>

            <div class="form-group">
              <label class="form-label" for="campo-hora-fim">Janela Fim</label>
              <input
                id="campo-hora-fim"
                v-model="form.horaFim"
                type="text"
                pattern="^\d{2}:\d{2}(:\d{2})?$"
                class="form-control mono"
                placeholder="09:00:00"
                required
              />
            </div>
          </div>

          <div class="grid-3">
            <div class="form-group">
              <label class="form-label" for="campo-max-tr">Máx. Transbordos</label>
              <select id="campo-max-tr" v-model.number="form.maxTransbordos" class="form-control">
                <option :value="0">0 (Apenas diretas)</option>
                <option :value="1">1 transbordo</option>
                <option :value="2">2 transbordos</option>
              </select>
            </div>

            <div class="form-group">
              <label class="form-label" for="campo-oferta">Versão Oferta (COMP07)</label>
              <input
                id="campo-oferta"
                :value="form.ofertaVersion"
                class="form-control mono"
                readonly
                title="Versão de oferta estática governada pelo catálogo COMP07"
              />
            </div>

            <div class="form-group">
              <label class="form-label" for="campo-crit">Versão Critérios (COMP09)</label>
              <input
                id="campo-crit"
                :value="`v${form.criteriosVersion} (120s / 1200s)`"
                class="form-control mono"
                readonly
                title="Edição de critérios fora do âmbito da UI (governação COMP09)"
              />
            </div>
          </div>

          <div v-if="erroSubmissao" class="alert-banner error">
            <span><strong>Pedido rejeitado na validação COMP01:</strong> {{ erroSubmissao }}</span>
          </div>

          <div style="display: flex; align-items: center; justify-content: space-between; gap: 12px; padding-top: 4px">
            <span style="font-size: 11.5px; color: var(--c-muted)">
              Chave de partição Kafka: <code>analysisId</code> · Sem autenticação (escopo M3)
            </span>
            <button type="submit" class="btn btn-primary" :disabled="submetendo">
              {{ submetendo ? 'A submeter MSG01…' : 'Submeter Pedido de Análise →' }}
            </button>
          </div>
        </form>
      </section>

      <!-- Coluna Direita: Acompanhamento Visual Assíncrono do Pipeline -->
      <section class="card" style="display: flex; flex-direction: column; justify-content: space-between; gap: 14px">
        <div>
          <div class="card-header">
            <div>
              <h2 class="card-title">Acompanhamento do Ciclo de Vida da Análise</h2>
              <p class="card-subtitle">
                Evolução transacional persistida em PostgreSQL (<code>analises</code>)
              </p>
            </div>
            <span v-if="analiseAtiva" class="badge" :class="classeEstadoAnalise(analiseAtiva.estado)">
              {{ analiseAtiva.estado }}
            </span>
            <span v-else class="badge badge-neutral">Aguardando submissão</span>
          </div>

          <!-- Metadados da análise ativa -->
          <div
            v-if="analiseAtiva"
            style="
              background: var(--c-surface-alt);
              border: 1px solid var(--c-border);
              border-radius: 10px;
              padding: 12px 14px;
              display: grid;
              grid-template-columns: repeat(2, minmax(0, 1fr));
              gap: 8px 16px;
              font-size: 12px;
            "
          >
            <div>
              <span style="color: var(--c-muted)">analysisId:</span>
              <strong class="mono" style="display: block; color: var(--c-heading); word-break: break-all">
                {{ analiseAtiva.analysisId }}
              </strong>
            </div>
            <div>
              <span style="color: var(--c-muted)">Percurso pedido:</span>
              <strong style="display: block; color: var(--c-heading)">
                {{ analiseAtiva.pedido?.origemNome || analiseAtiva.pedido?.origemId }}
                ({{ analiseAtiva.pedido?.origemId }}) →
                {{ analiseAtiva.pedido?.destinoNome || analiseAtiva.pedido?.destinoId }}
                ({{ analiseAtiva.pedido?.destinoId }})
              </strong>
            </div>
            <div>
              <span style="color: var(--c-muted)">Submetido em:</span>
              <strong class="mono" style="display: block">{{ formatarDataHoraCurta(analiseAtiva.criadoEm) }}</strong>
            </div>
            <div>
              <span style="color: var(--c-muted)">Prazo limite (deadlineAt):</span>
              <strong class="mono" style="display: block">{{ formatarDataHoraCurta(analiseAtiva.deadlineAt) }}</strong>
            </div>
          </div>

          <div
            v-else
            style="
              padding: 24px 16px;
              text-align: center;
              background: var(--c-surface-alt);
              border: 1px dashed var(--c-border-strong);
              border-radius: 12px;
              color: var(--c-muted);
            "
          >
            Submeta um pedido à esquerda (ou utilize o atalho <strong>186 → 16</strong>) para acompanhar em tempo real a
            passagem pelos filtros <code>B1 → B2 → B3 → B4 → COMP06</code>.
          </div>

          <!-- Stepper oficial de 4 estados (tarefas.md #26) -->
          <div class="stepper-track">
            <div
              v-for="passo in passosEstadoOficial"
              :key="passo.num"
              class="step-node"
              :class="passo.estadoPasso"
            >
              <div class="step-num">
                <template v-if="passo.estadoPasso === 'done'">✓</template>
                <template v-else-if="passo.estadoPasso === 'expired'">!</template>
                <template v-else>{{ passo.num }}</template>
              </div>
              <div class="step-title">{{ passo.titulo }}</div>
              <div class="step-desc">{{ passo.desc }}</div>
            </div>
          </div>

          <!-- Faixa técnica dos componentes Pipes-and-Filters -->
          <div style="margin-top: 8px">
            <div style="font-size: 11.5px; font-weight: 700; color: var(--c-muted); margin-bottom: 6px">
              Rastreio de Etapas Concluídas (Pipes and Filters):
            </div>
            <div class="filter-strip">
              <span
                v-for="et in etapasFiltros"
                :key="et.codigo"
                class="filter-chip"
                :class="et.status"
              >
                {{ et.status === 'done' ? '✓ ' : et.status === 'active' ? '● ' : '' }}{{ et.label }}
              </span>
            </div>
          </div>
        </div>

        <!-- Call-to-action quando concluída -->
        <div v-if="analiseAtiva?.estadoCodigo === 'CONCLUIDA'" class="alert-banner success">
          <div>
            <strong>Análise concluída dentro do prazo!</strong>
            <div style="font-size: 12px; margin-top: 2px; color: var(--c-text)">
              Foram persistidas
              <strong>{{ resultadoAtivo?.alternativas?.length ?? 0 }} alternativa(s)</strong>
              com versão de oferta <code>{{ analiseAtiva.ofertaVersion }}</code> e critérios
              <code>v{{ analiseAtiva.criteriosVersion }}</code>.
            </div>
          </div>
          <button
            type="button"
            class="btn btn-viable btn-sm"
            @click="emit('abrir-resultado', analiseAtiva.analysisId)"
          >
            Abrir Resultado e Explicação →
          </button>
        </div>

        <div v-else-if="analiseAtiva?.terminal" class="alert-banner error">
          <div>
            <strong>Análise terminada no estado {{ analiseAtiva.estado }}:</strong>
            nenhum resultado incompleto foi exposto como concluído (consulte o separador Diagnóstico e Rejeições).
          </div>
        </div>

        <!-- Envelope MSG01 expansível -->
        <div v-if="msg01Enviada">
          <button
            type="button"
            class="btn btn-outline btn-sm"
            @click="mostrarMsg01 = !mostrarMsg01"
          >
            {{ mostrarMsg01 ? '▾ Ocultar envelope MSG01 gerado' : '▸ Inspecionar envelope MSG01 publicado' }}
          </button>
          <pre v-if="mostrarMsg01" class="json-viewer" style="margin-top: 10px">{{ JSON.stringify(msg01Enviada, null, 2) }}</pre>
        </div>
      </section>
    </div>

    <!-- Histórico rápido de análises recentes -->
    <section v-if="historicoRecente.length > 0" class="card">
      <div class="card-header" style="margin-bottom: 12px">
        <div>
          <h3 class="card-title">Últimas Análises Submetidas</h3>
          <p class="card-subtitle">Clique numa análise concluída para abrir diretamente a explicação técnica</p>
        </div>
      </div>

      <div class="table-wrap">
        <table class="audit-table">
          <thead>
            <tr>
              <th>analysisId</th>
              <th>Percurso (Origem → Destino)</th>
              <th>Data &amp; Janela</th>
              <th>Máx. Transb.</th>
              <th>Estado</th>
              <th>Ação</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in historicoRecente" :key="item.analysisId">
              <td class="mono">{{ item.analysisId }}</td>
              <td>
                <strong>{{ item.pedido?.origemNome || item.pedido?.origemId }}</strong>
                <span class="mono" style="color: var(--c-muted)"> (#{{ item.pedido?.origemId }})</span>
                →
                <strong>{{ item.pedido?.destinoNome || item.pedido?.destinoId }}</strong>
                <span class="mono" style="color: var(--c-muted)"> (#{{ item.pedido?.destinoId }})</span>
              </td>
              <td class="mono">
                {{ item.pedido?.dataAnalise }} · {{ item.pedido?.horaInicio }}–{{ item.pedido?.horaFim }}
              </td>
              <td class="mono">{{ item.pedido?.maxTransbordos }}</td>
              <td>
                <span class="badge" :class="classeEstadoAnalise(item.estado)">{{ item.estado }}</span>
              </td>
              <td style="display: flex; gap: 6px">
                <button type="button" class="btn btn-outline btn-sm" @click="selecionarDoHistorico(item)">
                  Seguir
                </button>
                <button
                  v-if="item.estadoCodigo === 'CONCLUIDA'"
                  type="button"
                  class="btn btn-primary btn-sm"
                  @click="emit('abrir-resultado', item.analysisId)"
                >
                  Ver Resultado →
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>
