<script setup>
import { ref, computed, onMounted, onUnmounted } from 'vue';
import { ChevronDown, TriangleAlert, Check } from 'lucide-vue-next';
import {
  api,
  normalizarTextoPesquisa,
  varianteEstadoAnalise,
  formatarDataHoraCurta
} from '../api.js';
import StatusBadge from './ui/StatusBadge.vue';
import TechnicalDetails from './ui/TechnicalDetails.vue';

const emit = defineEmits(['diagnostico-atualizado', 'abrir-resultado', 'anunciar']);

const subTab = ref('rejeicoes'); // 'rejeicoes' | 'analises'
const diag = ref(null);
const carregando = ref(false);
const simulando = ref('');
const erro = ref('');
const resultadoSimulacao = ref(null);

const pesquisaRejeicoes = ref('');
const pesquisaAnalises = ref('');
const filtroEstadoAnalise = ref('TODOS');

const rejeicoesAbertas = ref(new Set());
const analisesAbertas = ref(new Set());

let timersPosSimulacao = [];

function limparTimersPosSimulacao() {
  for (const t of timersPosSimulacao) clearTimeout(t);
  timersPosSimulacao = [];
}

function encurtarId(id, max = 16) {
  if (!id) return '—';
  const s = String(id);
  return s.length > max ? `${s.slice(0, max)}…` : s;
}

const listaRejeicoes = computed(() => diag.value?.diagnosticosRejeitados || []);
const listaPendentesOutbox = computed(() => diag.value?.ocorrenciasPendentes || []);
const listaAnalises = computed(() => diag.value?.analises || []);

const rejeicoesFiltradas = computed(() => {
  const q = normalizarTextoPesquisa(pesquisaRejeicoes.value);
  if (!q) return listaRejeicoes.value;
  return listaRejeicoes.value.filter(d => {
    const oc = d.ocorrencia || {};
    const alvo = normalizarTextoPesquisa(
      [oc.errorId, oc.analysisId, oc.code, oc.componentId, oc.reason].filter(Boolean).join(' ')
    );
    return alvo.includes(q);
  });
});

const analisesFiltradas = computed(() => {
  const q = normalizarTextoPesquisa(pesquisaAnalises.value);
  return listaAnalises.value.filter(a => {
    if (filtroEstadoAnalise.value !== 'TODOS' && a.estadoCodigo !== filtroEstadoAnalise.value) {
      return false;
    }
    if (!q) return true;
    const alvo = normalizarTextoPesquisa(
      [
        a.analysisId,
        a.estado,
        a.pedido?.origemId,
        a.pedido?.origemNome,
        a.pedido?.destinoId,
        a.pedido?.destinoNome
      ]
        .filter(Boolean)
        .join(' ')
    );
    return alvo.includes(q);
  });
});

function alternarRejeicao(errorId) {
  const novo = new Set(rejeicoesAbertas.value);
  if (novo.has(errorId)) novo.delete(errorId);
  else novo.add(errorId);
  rejeicoesAbertas.value = novo;
}

function alternarAnalise(analysisId) {
  const novo = new Set(analisesAbertas.value);
  if (novo.has(analysisId)) novo.delete(analysisId);
  else novo.add(analysisId);
  analisesAbertas.value = novo;
}

async function carregarDiagnostico({ silencioso = false } = {}) {
  if (!silencioso) carregando.value = true;
  erro.value = '';
  try {
    diag.value = await api.obterDiagnostico();
  } catch (e) {
    erro.value = e.message || 'Não foi possível consultar os registos de diagnóstico.';
  } finally {
    if (!silencioso) carregando.value = false;
  }
}

function agendarAtualizacaoOutbox() {
  limparTimersPosSimulacao();
  for (const atraso of [1500, 3800]) {
    const id = setTimeout(async () => {
      await carregarDiagnostico({ silencioso: true });
      emit('diagnostico-atualizado');
    }, atraso);
    timersPosSimulacao.push(id);
  }
}

async function executarSimulacao(tipo) {
  if (simulando.value) return;
  simulando.value = tipo;
  erro.value = '';
  try {
    let resp;
    if (tipo === 'T03') resp = await api.simularT03();
    else if (tipo === 'T05') resp = await api.simularT05();
    else resp = await api.simularEnvelopeDanificado();

    resultadoSimulacao.value = resp;
    await carregarDiagnostico({ silencioso: true });
    emit('diagnostico-atualizado');
    emit(
      'anunciar',
      tipo === 'DANIFICADO'
        ? 'Simulação de envelope danificado concluída.'
        : `Simulação ${tipo} concluída.`
    );

    if (tipo === 'T05' || tipo === 'DANIFICADO') {
      agendarAtualizacaoOutbox();
    }
  } catch (e) {
    erro.value = e.message || `Não foi possível executar a simulação ${tipo}.`;
  } finally {
    simulando.value = '';
  }
}

onMounted(() => carregarDiagnostico());
onUnmounted(limparTimersPosSimulacao);
</script>

<template>
  <div class="stack-lg">
    <div v-if="erro" class="notice notice-danger" role="alert">
      <div class="notice-body">
        <TriangleAlert :size="18" :stroke-width="1.8" class="notice-icon" aria-hidden="true" />
        <span>{{ erro }}</span>
      </div>
    </div>

    <!-- Secção principal de consulta com separadores locais (abre em Rejeições) -->
    <section class="panel stack-md">
      <div class="panel-header mb-0">
        <div class="local-tabs" role="tablist" aria-label="Listagens de diagnóstico">
          <button
            type="button"
            role="tab"
            class="local-tab-btn"
            :class="{ active: subTab === 'rejeicoes' }"
            :aria-selected="subTab === 'rejeicoes'"
            aria-controls="painel-rejeicoes"
            @click="subTab = 'rejeicoes'"
          >
            <span>Rejeições</span>
            <span class="nav-count" :class="{ 'is-danger': listaRejeicoes.length > 0 }">
              {{ listaRejeicoes.length }}
            </span>
          </button>

          <button
            type="button"
            role="tab"
            class="local-tab-btn"
            :class="{ active: subTab === 'analises' }"
            :aria-selected="subTab === 'analises'"
            aria-controls="painel-analises-guardadas"
            @click="subTab = 'analises'"
          >
            <span>Análises guardadas</span>
            <span class="nav-count">{{ listaAnalises.length }}</span>
          </button>
        </div>

        <div class="summary-strip">
          <span>Concluídas: <strong>{{ diag?.resumo?.concluidas ?? 0 }}</strong></span>
          <span>Expiradas: <strong>{{ diag?.resumo?.expiradas ?? 0 }}</strong></span>
          <span>Falhadas: <strong>{{ diag?.resumo?.falhadas ?? 0 }}</strong></span>
          <span>Pendentes na outbox: <strong>{{ listaPendentesOutbox.length }}</strong></span>
        </div>
      </div>

      <!-- Separador 1: Rejeições (analise.rejeitados + outbox separada) -->
      <div
        v-if="subTab === 'rejeicoes'"
        id="painel-rejeicoes"
        role="tabpanel"
        class="stack-md"
      >
        <div class="toolbar-inline mb-0">
          <p class="section-sub mt-0">
            Ocorrências consolidadas de <span class="mono">analise.rejeitados</span> (retenção de 30 dias).
          </p>
          <div class="toolbar-filters">
            <label for="pesquisa-rejeicoes" class="sr-only">Pesquisar rejeições</label>
            <input
              id="pesquisa-rejeicoes"
              v-model="pesquisaRejeicoes"
              type="search"
              class="field-input field-input-sm toolbar-search"
              placeholder="Pesquisar por identificador ou motivo"
            />
          </div>
        </div>

        <!-- Ocorrências pendentes na outbox apresentadas de forma separada quando existem -->
        <div v-if="listaPendentesOutbox.length > 0" class="notice notice-warning">
          <div class="notice-body">
            <TriangleAlert :size="18" :stroke-width="1.8" class="notice-icon" aria-hidden="true" />
            <div>
              <strong>{{ listaPendentesOutbox.length }} ocorrência(s) pendente(s) na outbox</strong>
              <span> — aguardam publicação recuperável para <span class="mono">analise.rejeitados</span>.</span>
            </div>
          </div>
        </div>

        <div v-if="carregando && !diag" class="section-sub">
          A carregar ocorrências…
        </div>

        <div v-else-if="listaRejeicoes.length === 0" class="empty-state">
          <div class="empty-state-title">Sem rejeições registadas</div>
          <p class="empty-state-text">
            Não existem ocorrências consolidadas no registo de diagnóstico de <span class="mono">analise.rejeitados</span>.
          </p>
        </div>

        <div v-else-if="rejeicoesFiltradas.length === 0" class="empty-state">
          <div class="empty-state-title">Nenhuma ocorrência corresponde à pesquisa</div>
          <p class="empty-state-text">
            Não foram encontradas rejeições para «{{ pesquisaRejeicoes.trim() }}».
          </p>
        </div>

        <div v-else class="table-scroll">
          <table class="data-table">
            <thead>
              <tr>
                <th>Código</th>
                <th>Identificador</th>
                <th>Análise / Chave</th>
                <th>Componente</th>
                <th>Registo</th>
                <th>Motivo</th>
                <th class="text-right">Detalhe</th>
              </tr>
            </thead>
            <tbody>
              <template v-for="d in rejeicoesFiltradas" :key="d.ocorrencia?.errorId">
                <tr>
                  <td>
                    <StatusBadge
                      variant="danger"
                      :label="d.ocorrencia?.code || 'REJEITADA'"
                      icon="alert"
                    />
                  </td>
                  <td class="mono" :title="d.ocorrencia?.errorId">
                    {{ encurtarId(d.ocorrencia?.errorId, 16) }}
                  </td>
                  <td class="mono" :title="d.ocorrencia?.analysisId || d.ocorrencia?.errorId">
                    {{ encurtarId(d.ocorrencia?.analysisId || d.ocorrencia?.errorId, 18) }}
                    <div v-if="!d.ocorrencia?.analysisId" class="cell-secondary">
                      Chave por errorId
                    </div>
                  </td>
                  <td class="mono">{{ d.ocorrencia?.componentId || '—' }}</td>
                  <td class="tnum nowrap">{{ formatarDataHoraCurta(d.registadoEm) }}</td>
                  <td class="reason-cell">{{ d.ocorrencia?.reason || '—' }}</td>
                  <td>
                    <div class="table-actions">
                      <button
                        type="button"
                        class="btn btn-secondary btn-sm"
                        :aria-expanded="rejeicoesAbertas.has(d.ocorrencia?.errorId)"
                        @click="alternarRejeicao(d.ocorrencia?.errorId)"
                      >
                        <span>{{ rejeicoesAbertas.has(d.ocorrencia?.errorId) ? 'Ocultar' : 'Detalhes' }}</span>
                        <ChevronDown
                          :size="15"
                          :stroke-width="1.8"
                          class="tech-details-chevron"
                          :class="{ open: rejeicoesAbertas.has(d.ocorrencia?.errorId) }"
                          aria-hidden="true"
                        />
                      </button>
                    </div>
                  </td>
                </tr>
                <tr v-if="rejeicoesAbertas.has(d.ocorrencia?.errorId)" class="detail-row">
                  <td colspan="7" class="detail-cell">
                    <div class="stack-md">
                      <dl class="meta-dl">
                        <div>
                          <dt>errorId completo</dt>
                          <dd class="mono">{{ d.ocorrencia?.errorId }}</dd>
                        </div>
                        <div>
                          <dt>analysisId</dt>
                          <dd class="mono">{{ d.ocorrencia?.analysisId || 'Ausente (envelope danificado)' }}</dd>
                        </div>
                        <div>
                          <dt>Origem da mensagem</dt>
                          <dd class="mono">
                            {{ d.ocorrencia?.source?.topic }} · partição {{ d.ocorrencia?.source?.partition }} · offset {{ d.ocorrencia?.source?.offset }}
                          </dd>
                        </div>
                        <div>
                          <dt>Retenção até</dt>
                          <dd class="tnum">{{ formatarDataHoraCurta(d.retencaoAte) }}</dd>
                        </div>
                      </dl>
                      <pre class="json-block">{{ JSON.stringify(d.ocorrencia, null, 2) }}</pre>
                    </div>
                  </td>
                </tr>
              </template>
            </tbody>
          </table>
        </div>

        <!-- Tabela dedicada de pendentes da outbox, se existirem -->
        <TechnicalDetails
          v-if="listaPendentesOutbox.length > 0"
          :label="`Ver ocorrências pendentes na outbox (${listaPendentesOutbox.length})`"
          open-label="Ocultar ocorrências pendentes"
        >
          <div class="table-scroll">
            <table class="data-table">
              <thead>
                <tr>
                  <th>Código</th>
                  <th>Chave Kafka</th>
                  <th>Estado publicação</th>
                  <th>Criado em</th>
                  <th>Motivo</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="p in listaPendentesOutbox" :key="p.ocorrencia?.errorId">
                  <td class="mono">{{ p.ocorrencia?.code }}</td>
                  <td class="mono" :title="p.chaveKafka">{{ encurtarId(p.chaveKafka, 20) }}</td>
                  <td><StatusBadge variant="warning" :label="p.estadoPublicacao" icon="dot" /></td>
                  <td class="tnum nowrap">{{ formatarDataHoraCurta(p.criadoEm) }}</td>
                  <td>{{ p.ocorrencia?.reason }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </TechnicalDetails>
      </div>

      <!-- Separador 2: Análises guardadas em PostgreSQL -->
      <div
        v-else
        id="painel-analises-guardadas"
        role="tabpanel"
        class="stack-md"
      >
        <div class="toolbar-inline mb-0">
          <p class="section-sub mt-0">
            Registo de ciclo de vida e persistência na tabela <span class="mono">analises</span>.
          </p>
          <div class="toolbar-filters">
            <label for="pesquisa-analises" class="sr-only">Pesquisar análises</label>
            <input
              id="pesquisa-analises"
              v-model="pesquisaAnalises"
              type="search"
              class="field-input field-input-sm toolbar-search"
              placeholder="Pesquisar por ID ou paragem"
            />
            <label for="filtro-estado" class="sr-only">Filtrar por estado</label>
            <select
              id="filtro-estado"
              v-model="filtroEstadoAnalise"
              class="field-select field-select-sm"
            >
              <option value="TODOS">Todos os estados</option>
              <option value="CONCLUIDA">Concluída</option>
              <option value="EXPIRADA">Expirada</option>
              <option value="FALHADA">Falhada</option>
              <option value="PENDENTE">Pendente</option>
              <option value="EM_PROCESSAMENTO">Em processamento</option>
              <option value="A_PERSISTIR">A persistir</option>
            </select>
          </div>
        </div>

        <div v-if="carregando && !diag" class="section-sub">
          A carregar análises guardadas…
        </div>

        <div v-else-if="listaAnalises.length === 0" class="empty-state">
          <div class="empty-state-title">Sem análises guardadas</div>
          <p class="empty-state-text">
            Ainda não foram persistidas análises na base de dados.
          </p>
        </div>

        <div v-else-if="analisesFiltradas.length === 0" class="empty-state">
          <div class="empty-state-title">Nenhuma análise corresponde aos filtros</div>
          <p class="empty-state-text">
            Ajuste o termo de pesquisa ou o filtro de estado para consultar outros registos.
          </p>
        </div>

        <div v-else class="table-scroll">
          <table class="data-table">
            <thead>
              <tr>
                <th>Percurso</th>
                <th>Identificador</th>
                <th>Estado</th>
                <th>Última etapa</th>
                <th>Submetida em</th>
                <th class="text-right">Ações</th>
              </tr>
            </thead>
            <tbody>
              <template v-for="a in analisesFiltradas" :key="a.analysisId">
                <tr>
                  <td>
                    <div class="cell-primary">
                      {{ a.pedido?.origemNome || `Paragem ${a.pedido?.origemId}` }}
                      para
                      {{ a.pedido?.destinoNome || `Paragem ${a.pedido?.destinoId}` }}
                    </div>
                    <div class="cell-secondary mono">
                      {{ a.pedido?.origemId }} para {{ a.pedido?.destinoId }}
                    </div>
                  </td>
                  <td class="mono" :title="a.analysisId">{{ encurtarId(a.analysisId, 16) }}</td>
                  <td>
                    <StatusBadge
                      :variant="varianteEstadoAnalise(a.estado)"
                      :label="a.estado"
                      :icon="a.estadoCodigo === 'CONCLUIDA' ? 'check' : a.estadoCodigo === 'EXPIRADA' || a.estadoCodigo === 'FALHADA' ? 'alert' : 'dot'"
                    />
                  </td>
                  <td class="mono">{{ a.ultimaEtapaConcluida }} ({{ a.ultimaSequencia }})</td>
                  <td class="tnum nowrap">{{ formatarDataHoraCurta(a.criadoEm) }}</td>
                  <td>
                    <div class="table-actions">
                      <button
                        v-if="a.temResultado"
                        type="button"
                        class="btn btn-primary btn-sm"
                        @click="emit('abrir-resultado', a.analysisId)"
                      >
                        Ver resultado
                      </button>
                      <button
                        type="button"
                        class="btn btn-secondary btn-sm"
                        :aria-expanded="analisesAbertas.has(a.analysisId)"
                        @click="alternarAnalise(a.analysisId)"
                      >
                        <span>{{ analisesAbertas.has(a.analysisId) ? 'Ocultar' : 'Detalhes' }}</span>
                        <ChevronDown
                          :size="15"
                          :stroke-width="1.8"
                          class="tech-details-chevron"
                          :class="{ open: analisesAbertas.has(a.analysisId) }"
                          aria-hidden="true"
                        />
                      </button>
                    </div>
                  </td>
                </tr>
                <tr v-if="analisesAbertas.has(a.analysisId)" class="detail-row">
                  <td colspan="6" class="detail-cell">
                    <dl class="meta-dl">
                      <div>
                        <dt>analysisId completo</dt>
                        <dd class="mono">{{ a.analysisId }}</dd>
                      </div>
                      <div>
                        <dt>Versões</dt>
                        <dd class="mono">{{ a.ofertaVersion }} · critérios {{ a.criteriosVersion }}</dd>
                        <dd v-if="a.avisoCatalogo">{{ a.avisoCatalogo }}</dd>
                      </div>
                      <div>
                        <dt>Prazo limite (deadlineAt)</dt>
                        <dd class="tnum">{{ formatarDataHoraCurta(a.deadlineAt) }}</dd>
                      </div>
                      <div>
                        <dt>Concluída em</dt>
                        <dd class="tnum">{{ formatarDataHoraCurta(a.concluidoEm) }}</dd>
                      </div>
                      <div>
                        <dt>Retenção até</dt>
                        <dd class="tnum">{{ formatarDataHoraCurta(a.retencaoAte) }}</dd>
                      </div>
                    </dl>
                  </td>
                </tr>
              </template>
            </tbody>
          </table>
        </div>
      </div>
    </section>

    <!-- Painel dedicado de simulação (isolado, com aviso claro, nunca dispara automaticamente) -->
    <section class="panel" aria-labelledby="titulo-simular-ocorrencia">
      <h2 id="titulo-simular-ocorrencia">Simular ocorrência</h2>
      <p class="section-sub">
        Executa cenários de verificação de idempotência e rejeição em COMP06. Estas ações podem criar registos em PostgreSQL e no tópico <span class="mono">analise.rejeitados</span>.
      </p>

      <div class="sim-actions">
        <button
          type="button"
          class="btn btn-secondary"
          :disabled="!!simulando"
          @click="executarSimulacao('T03')"
        >
          {{ simulando === 'T03' ? 'A executar T03…' : 'Mensagem repetida (T03)' }}
        </button>

        <button
          type="button"
          class="btn btn-secondary"
          :disabled="!!simulando"
          @click="executarSimulacao('T05')"
        >
          {{ simulando === 'T05' ? 'A executar T05…' : 'Prazo expirado (T05)' }}
        </button>

        <button
          type="button"
          class="btn btn-secondary"
          :disabled="!!simulando"
          @click="executarSimulacao('DANIFICADO')"
        >
          {{ simulando === 'DANIFICADO' ? 'A simular envelope…' : 'Envelope danificado (Sec. 5.2)' }}
        </button>
      </div>

      <div
        v-if="resultadoSimulacao"
        class="notice mt-4"
        :class="resultadoSimulacao.cenario === 'T03' ? 'notice-viable' : 'notice-info'"
        role="status"
      >
        <div class="notice-body">
          <Check
            v-if="resultadoSimulacao.cenario === 'T03'"
            :size="18"
            :stroke-width="2"
            class="notice-icon"
            aria-hidden="true"
          />
          <TriangleAlert
            v-else
            :size="18"
            :stroke-width="1.8"
            class="notice-icon"
            aria-hidden="true"
          />
          <div class="stack-sm">
            <div>
              <strong>Cenário {{ resultadoSimulacao.cenario }}</strong> —
              decisão <span class="mono">{{ resultadoSimulacao.decisao }}</span>
              <template v-if="resultadoSimulacao.analysisId">
                · análise <span class="mono">{{ resultadoSimulacao.analysisId }}</span>
              </template>
              <template v-if="resultadoSimulacao.errorId">
                · ocorrência <span class="mono">{{ resultadoSimulacao.errorId }}</span> ({{ resultadoSimulacao.code }})
              </template>
            </div>
            <div>
              {{ resultadoSimulacao.detalhe }}
              <template v-if="resultadoSimulacao.contagemResultadosPersistidos !== undefined">
                Registos em <span class="mono">resultados_analise</span>:
                <strong class="tnum">{{ resultadoSimulacao.contagemResultadosPersistidos }}</strong>.
              </template>
            </div>
          </div>
        </div>
        <button type="button" class="btn btn-secondary btn-sm" @click="resultadoSimulacao = null">
          Fechar
        </button>
      </div>
    </section>
  </div>
</template>
