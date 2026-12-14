<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue';
import { api, classeEstadoAnalise, formatarDataHoraCurta } from '../api.js';

const emit = defineEmits(['diagnostico-atualizado', 'abrir-resultado']);

const diag = ref(null);
const carregando = ref(false);
const simulando = ref('');
const erro = ref('');
const resultadoSimulacao = ref(null);
const filtroEstadoAnalise = ref('TODOS');
const pesquisaTexto = ref('');
const erroExpandidoId = ref('');

let timersPosSimulacao = [];

function limparTimersPosSimulacao() {
  for (const t of timersPosSimulacao) clearTimeout(t);
  timersPosSimulacao = [];
}

const analisesFiltradas = computed(() => {
  const lista = diag.value?.analises || [];
  const q = pesquisaTexto.value.trim().toLowerCase();
  return lista.filter(a => {
    if (filtroEstadoAnalise.value !== 'TODOS' && a.estadoCodigo !== filtroEstadoAnalise.value) {
      return false;
    }
    if (!q) return true;
    const alvo = [
      a.analysisId,
      a.estado,
      a.pedido?.origemId,
      a.pedido?.origemNome,
      a.pedido?.destinoId,
      a.pedido?.destinoNome
    ]
      .filter(Boolean)
      .join(' ')
      .toLowerCase();
    return alvo.includes(q);
  });
});

const ocorrenciasUnificadas = computed(() => {
  const consolidados = (diag.value?.diagnosticosRejeitados || []).map(d => ({
    idUnico: `DIAG-${d.ocorrencia?.errorId}`,
    canal: 'ANALISE_REJEITADOS',
    canalLabel: 'analise.rejeitados (Consolidado)',
    registadoEm: d.registadoEm,
    retencaoAte: d.retencaoAte,
    chaveKafka: d.ocorrencia?.analysisId || d.ocorrencia?.errorId,
    ocorrencia: d.ocorrencia
  }));

  const idsConsolidados = new Set(consolidados.map(c => c.ocorrencia?.errorId));

  const pendentes = (diag.value?.ocorrenciasPendentes || [])
    .filter(p => !idsConsolidados.has(p.ocorrencia?.errorId))
    .map(p => ({
      idUnico: `OUTBOX-${p.ocorrencia?.errorId}`,
      canal: 'OUTBOX_PENDENTE',
      canalLabel: 'Outbox PostgreSQL (Aguarda publicação)',
      registadoEm: p.criadoEm,
      retencaoAte: null,
      chaveKafka: p.chaveKafka,
      ocorrencia: p.ocorrencia
    }));

  return [...pendentes, ...consolidados];
});

function alternarExpansaoOcorrencia(idUnico) {
  erroExpandidoId.value = erroExpandidoId.value === idUnico ? '' : idUnico;
}

function encurtarId(id, max = 18) {
  if (!id) return '—';
  const s = String(id);
  return s.length > max ? `${s.slice(0, max)}…` : s;
}

async function carregarDiagnostico() {
  carregando.value = true;
  erro.value = '';
  try {
    diag.value = await api.obterDiagnostico();
  } catch (e) {
    erro.value = e.message || 'Falha ao consultar diagnóstico de persistência.';
  } finally {
    carregando.value = false;
  }
}

function agendarAtualizacoesOutboxKafka() {
  limparTimersPosSimulacao();
  for (const atraso of [1500, 3500]) {
    const id = setTimeout(async () => {
      await carregarDiagnostico();
      emit('diagnostico-atualizado');
    }, atraso);
    timersPosSimulacao.push(id);
  }
}

async function executarSimulacaoT03() {
  simulando.value = 'T03';
  erro.value = '';
  try {
    resultadoSimulacao.value = await api.simularT03();
    await carregarDiagnostico();
    emit('diagnostico-atualizado');
  } catch (e) {
    erro.value = e.message || 'Erro ao simular cenário T03.';
  } finally {
    simulando.value = '';
  }
}

async function executarSimulacaoT05() {
  simulando.value = 'T05';
  erro.value = '';
  try {
    resultadoSimulacao.value = await api.simularT05();
    await carregarDiagnostico();
    emit('diagnostico-atualizado');
    agendarAtualizacoesOutboxKafka();
  } catch (e) {
    erro.value = e.message || 'Erro ao simular cenário T05.';
  } finally {
    simulando.value = '';
  }
}

async function executarSimulacaoDanificado() {
  simulando.value = 'DANIFICADO';
  erro.value = '';
  try {
    resultadoSimulacao.value = await api.simularEnvelopeDanificado();
    await carregarDiagnostico();
    emit('diagnostico-atualizado');
    agendarAtualizacoesOutboxKafka();
  } catch (e) {
    erro.value = e.message || 'Erro ao simular envelope danificado.';
  } finally {
    simulando.value = '';
  }
}

onMounted(carregarDiagnostico);
onUnmounted(limparTimersPosSimulacao);
</script>

<template>
  <div style="display: flex; flex-direction: column; gap: 20px">
    <!-- KPIs de Auditoria & Conformidade (Inspiração Audit Log & Compliance Dashboard) -->
    <div class="kpi-grid">
      <div class="kpi-card">
        <div class="kpi-label">Total em PostgreSQL</div>
        <div class="kpi-value">{{ diag?.resumo?.totalAnalises ?? 0 }}</div>
        <div class="kpi-sub">Tabela <code>analises</code> (ret. 7 dias)</div>
      </div>

      <div class="kpi-card">
        <div class="kpi-label">Concluídas (Imutáveis)</div>
        <div class="kpi-value" style="color: var(--c-viable)">{{ diag?.resumo?.concluidas ?? 0 }}</div>
        <div class="kpi-sub">Unicidade 1:1 em <code>resultados_analise</code></div>
      </div>

      <div class="kpi-card">
        <div class="kpi-label">Expiradas (SLA &gt; 60 s)</div>
        <div class="kpi-value" style="color: var(--c-danger)">{{ diag?.resumo?.expiradas ?? 0 }}</div>
        <div class="kpi-sub">Sem resultado parcial exposto</div>
      </div>

      <div class="kpi-card">
        <div class="kpi-label">Outbox Pendente</div>
        <div class="kpi-value" style="color: var(--c-warning-text)">{{ diag?.resumo?.pendentesOutbox ?? 0 }}</div>
        <div class="kpi-sub"><code>ocorrencias_pendentes</code> → Kafka</div>
      </div>

      <div class="kpi-card">
        <div class="kpi-label">analise.rejeitados</div>
        <div class="kpi-value" style="color: var(--c-danger)">
          {{ diag?.resumo?.diagnosticosRejeitados ?? 0 }}
        </div>
        <div class="kpi-sub"><code>diagnostico_rejeitados</code> (ret. 30 dias)</div>
      </div>
    </div>

    <!-- Consola de Injeção e Demonstração de Cenários de Integração (T03, T05, T08) -->
    <section class="card">
      <div class="card-header" style="margin-bottom: 12px">
        <div>
          <h2 class="card-title">Simulação Interativa de Resiliência, Idempotência e Expiração</h2>
          <p class="card-subtitle">
            Demonstração em 1 clique dos cenários de integração <code>T03</code> (duplicação pós-conclusão),
            <code>T05</code> (expiração de <code>deadlineAt</code>) e <code>T08</code> (isolamento de envelope danificado)
          </p>
        </div>
        <button type="button" class="btn btn-outline btn-sm" @click="carregarDiagnostico">
          ↻ Atualizar Tabelas
        </button>
      </div>

      <div style="display: flex; gap: 10px; flex-wrap: wrap">
        <button
          type="button"
          class="btn btn-primary"
          :disabled="!!simulando"
          @click="executarSimulacaoT03"
        >
          {{
            simulando === 'T03'
              ? 'A simular T03…'
              : '⚡ Simular T03 · Duplicação MSG05 Após Conclusão'
          }}
        </button>

        <button
          type="button"
          class="btn btn-danger-outline"
          :disabled="!!simulando"
          @click="executarSimulacaoT05"
        >
          {{
            simulando === 'T05'
              ? 'A simular T05…'
              : '⏱ Simular T05 · Prazo Expirado (PRAZO_EXPIRADO)'
          }}
        </button>

        <button
          type="button"
          class="btn btn-warning-outline"
          :disabled="!!simulando"
          @click="executarSimulacaoDanificado"
        >
          {{
            simulando === 'DANIFICADO'
              ? 'A simular…'
              : '⚠ Simular T08 · Envelope Danificado (chave = errorId)'
          }}
        </button>
      </div>

      <!-- Resultado estruturado da última simulação executada -->
      <div
        v-if="resultadoSimulacao"
        class="alert-banner"
        :class="resultadoSimulacao.cenario === 'T03' ? 'success' : 'info'"
        style="margin-top: 14px"
      >
        <div style="font-size: 12.5px">
          <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 4px">
            <span class="badge badge-primary mono">Cenário {{ resultadoSimulacao.cenario }}</span>
            <span class="badge badge-neutral mono">Decisão COMP06: {{ resultadoSimulacao.decisao }}</span>
            <span v-if="resultadoSimulacao.analysisId" class="mono">
              analysisId: <strong>{{ resultadoSimulacao.analysisId }}</strong>
            </span>
            <span v-if="resultadoSimulacao.errorId" class="badge badge-danger mono">
              errorId: {{ resultadoSimulacao.errorId }} ({{ resultadoSimulacao.code }})
            </span>
          </div>
          <div style="color: var(--c-heading)">
            {{ resultadoSimulacao.detalhe }}
            <template v-if="resultadoSimulacao.contagemResultadosPersistidos !== undefined">
              · Registos em <code>resultados_analise</code> para esta análise:
              <strong>{{ resultadoSimulacao.contagemResultadosPersistidos }}</strong>.
            </template>
          </div>
        </div>
        <button type="button" class="btn btn-outline btn-sm" @click="resultadoSimulacao = null">
          Fechar
        </button>
      </div>
    </section>

    <div v-if="erro" class="alert-banner error">{{ erro }}</div>

    <!-- Secção 1: Ocorrências de analise.rejeitados e Outbox Recuperável -->
    <section class="card">
      <div class="card-header">
        <div>
          <h2 class="card-title">
            Registo de Rejeições e Canal de Diagnóstico (<code>analise.rejeitados</code>)
          </h2>
          <p class="card-subtitle">
            Combina o consumidor idempotente <code>diagnostico_rejeitados</code> (por <code>errorId</code>) e a outbox
            transacional <code>ocorrencias_pendentes</code> para recuperação pós-falha
          </p>
        </div>
        <span
          class="badge"
          :class="ocorrenciasUnificadas.length > 0 ? 'badge-danger-solid' : 'badge-viable'"
        >
          {{ ocorrenciasUnificadas.length }} ocorrência(s)
        </span>
      </div>

      <div
        v-if="ocorrenciasUnificadas.length === 0"
        style="
          padding: 24px;
          text-align: center;
          background: var(--c-surface-alt);
          border: 1px dashed var(--c-border-strong);
          border-radius: 10px;
          color: var(--c-muted);
        "
      >
        Nenhuma rejeição registada até ao momento. Utilize o botão <strong>Simular T05</strong> acima para demonstrar a
        transição para <code>Expirada</code> e publicação em <code>analise.rejeitados</code>.
      </div>

      <div v-else class="table-wrap">
        <table class="audit-table">
          <thead>
            <tr>
              <th>Código</th>
              <th>errorId</th>
              <th>Chave Kafka / analysisId</th>
              <th>Componente</th>
              <th>Canal / Persistência</th>
              <th>Instante</th>
              <th>Motivo (reason)</th>
              <th>Payload</th>
            </tr>
          </thead>
          <tbody>
            <template v-for="item in ocorrenciasUnificadas" :key="item.idUnico">
              <tr>
                <td>
                  <span class="badge badge-danger-solid mono">{{ item.ocorrencia?.code }}</span>
                </td>
                <td class="mono" :title="item.ocorrencia?.errorId">
                  {{ encurtarId(item.ocorrencia?.errorId, 16) }}
                </td>
                <td class="mono" :title="item.chaveKafka">
                  <strong>{{ encurtarId(item.chaveKafka, 20) }}</strong>
                  <div v-if="!item.ocorrencia?.analysisId" style="font-size: 10.5px; color: var(--c-warning-text)">
                    (sem analysisId → chave = errorId)
                  </div>
                </td>
                <td>
                  <span class="badge badge-neutral mono">{{ item.ocorrencia?.componentId || '—' }}</span>
                </td>
                <td>
                  <span
                    class="badge"
                    :class="item.canal === 'ANALISE_REJEITADOS' ? 'badge-danger' : 'badge-warning-solid'"
                  >
                    {{ item.canalLabel }}
                  </span>
                </td>
                <td class="mono">{{ formatarDataHoraCurta(item.registadoEm) }}</td>
                <td style="max-width: 340px">{{ item.ocorrencia?.reason }}</td>
                <td>
                  <button
                    type="button"
                    class="btn btn-outline btn-sm"
                    @click="alternarExpansaoOcorrencia(item.idUnico)"
                  >
                    {{ erroExpandidoId === item.idUnico ? '▾ Fechar' : '▸ JSON' }}
                  </button>
                </td>
              </tr>
              <tr v-if="erroExpandidoId === item.idUnico">
                <td colspan="8" style="background: #F4F7F8">
                  <pre class="json-viewer">{{ JSON.stringify(item.ocorrencia, null, 2) }}</pre>
                </td>
              </tr>
            </template>
          </tbody>
        </table>
      </div>
    </section>

    <!-- Secção 2: Tabela de Análises Persistidas em PostgreSQL -->
    <section class="card">
      <div class="card-header">
        <div>
          <h2 class="card-title">Análises Persistidas em PostgreSQL (Tabela <code>analises</code>)</h2>
          <p class="card-subtitle">
            Controlo de estado, última etapa concluída, versão de oferta/critérios e prazo global <code>deadlineAt</code>
          </p>
        </div>

        <div style="display: flex; gap: 8px; flex-wrap: wrap; align-items: center">
          <input
            v-model="pesquisaTexto"
            type="search"
            class="form-control"
            style="width: 220px; padding: 6px 10px; font-size: 12.5px"
            placeholder="Filtrar por ID ou paragem…"
          />
          <select
            v-model="filtroEstadoAnalise"
            class="form-control"
            style="width: 175px; padding: 6px 10px; font-size: 12.5px"
          >
            <option value="TODOS">Todos os estados</option>
            <option value="CONCLUIDA">Concluída</option>
            <option value="EXPIRADA">Expirada</option>
            <option value="PENDENTE">Pendente</option>
            <option value="EM_PROCESSAMENTO">Em processamento</option>
            <option value="A_PERSISTIR">A persistir</option>
          </select>
        </div>
      </div>

      <div v-if="analisesFiltradas.length === 0" style="padding: 20px; text-align: center; color: var(--c-muted)">
        Nenhuma análise corresponde aos critérios de filtro selecionados.
      </div>

      <div v-else class="table-wrap">
        <table class="audit-table">
          <thead>
            <tr>
              <th>analysisId</th>
              <th>Estado</th>
              <th>Última Etapa (Seq.)</th>
              <th>Origem → Destino</th>
              <th>Versões</th>
              <th>Criado em</th>
              <th>deadlineAt</th>
              <th>Ação</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="a in analisesFiltradas" :key="a.analysisId">
              <td class="mono">{{ a.analysisId }}</td>
              <td>
                <span class="badge" :class="classeEstadoAnalise(a.estado)">{{ a.estado }}</span>
              </td>
              <td class="mono">
                {{ a.ultimaEtapaConcluida }} (seq {{ a.ultimaSequencia }})
              </td>
              <td>
                <strong>{{ a.pedido?.origemNome || a.pedido?.origemId }}</strong>
                <span class="mono" style="color: var(--c-muted)"> (#{{ a.pedido?.origemId }})</span>
                →
                <strong>{{ a.pedido?.destinoNome || a.pedido?.destinoId }}</strong>
                <span class="mono" style="color: var(--c-muted)"> (#{{ a.pedido?.destinoId }})</span>
              </td>
              <td class="mono">
                {{ a.ofertaVersion }} · v{{ a.criteriosVersion }}
              </td>
              <td class="mono">{{ formatarDataHoraCurta(a.criadoEm) }}</td>
              <td class="mono">{{ formatarDataHoraCurta(a.deadlineAt) }}</td>
              <td>
                <button
                  v-if="a.temResultado"
                  type="button"
                  class="btn btn-primary btn-sm"
                  @click="emit('abrir-resultado', a.analysisId)"
                >
                  Abrir Resultado →
                </button>
                <span v-else style="font-size: 11.5px; color: var(--c-muted)">Sem resultado</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>
