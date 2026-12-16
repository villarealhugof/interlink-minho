<script setup>
import { ref, computed, onMounted } from 'vue';
import { History, Play, TriangleAlert, Check } from 'lucide-vue-next';
import {
  api,
  formatarDuracaoHumana,
  formatarDataHoraCurta,
  varianteClassificacao,
  rotuloClassificacao
} from '../api.js';
import StatusBadge from './ui/StatusBadge.vue';
import TechnicalDetails from './ui/TechnicalDetails.vue';

const emit = defineEmits(['realtime-atualizado', 'anunciar']);

const dadosRt = ref(null);
const carregando = ref(false);
const executandoCenario = ref('');
const erro = ref('');
const mostrarApenasMaisRecentePorPar = ref(true);
const cenarioSelecionado = ref('RT01');

const catalogoCenarios = [
  {
    codigo: 'RT01',
    codigoExibicao: 'RT01',
    nome: 'Previsões disponíveis',
    subtitulo: 'Viagens 19_79 e 87_534 · Paragem 275'
  },
  {
    codigo: 'RT02A',
    codigoExibicao: 'RT02a',
    nome: 'Partida prevista em falta',
    subtitulo: 'Viagens 19_79 e 87_534 · Salvaguarda RB09'
  },
  {
    codigo: 'RT02B',
    codigoExibicao: 'RT02b',
    nome: 'Correspondência ambígua na captura',
    subtitulo: 'Viagens 24_172 e 87_534 · Salvaguarda RB09'
  },
  {
    codigo: 'RT03A',
    codigoExibicao: 'RT03a',
    nome: 'Tempo previsto insuficiente',
    subtitulo: 'Viagens 95_32 e 40_130 · Paragem 275'
  },
  {
    codigo: 'RT03B',
    codigoExibicao: 'RT03b',
    nome: 'Perda de ligação (intervalo negativo)',
    subtitulo: 'Viagens 85_27 e 90_260 · Paragem 275'
  }
];

function codigoCenarioDoResultado(r) {
  const id = String(r.reavaliacaoId || '').toUpperCase();
  const trips = `${r.tripChegadaId}->${r.tripPartidaId}`;
  if (id.includes('RT01') || (trips === '19_79->87_534' && r.dadosOperacionaisSuficientes)) return 'RT01';
  if (id.includes('RT02A') || (trips === '19_79->87_534' && !r.dadosOperacionaisSuficientes)) return 'RT02A';
  if (id.includes('RT02B') || trips === '24_172->87_534') return 'RT02B';
  if (id.includes('RT03A') || trips === '95_32->40_130') return 'RT03A';
  if (id.includes('RT03B') || trips === '85_27->90_260') return 'RT03B';
  return 'OUTRO';
}

function metaPorCodigo(codigo) {
  return (
    catalogoCenarios.find(c => c.codigo === codigo) || {
      codigo,
      codigoExibicao: codigo,
      nome: 'Reavaliação operacional',
      subtitulo: ''
    }
  );
}

const todosResultados = computed(() => dadosRt.value?.resultadosPersistidos || []);

const resultadosPorCenario = computed(() => {
  const mapa = new Map();
  for (const r of todosResultados.value) {
    const cod = codigoCenarioDoResultado(r);
    if (!mapa.has(cod)) mapa.set(cod, []);
    mapa.get(cod).push(r);
  }
  return mapa;
});

const resultadosDoSelecionado = computed(() => {
  const lista = resultadosPorCenario.value.get(cenarioSelecionado.value) || [];
  if (mostrarApenasMaisRecentePorPar.value) {
    return lista.slice(0, 1);
  }
  return lista;
});

const temResultadosPersistidos = computed(() => todosResultados.value.length > 0);

function estadoResumoCenario(codigo) {
  const lista = resultadosPorCenario.value.get(codigo) || [];
  if (lista.length === 0) {
    return { label: 'Por executar', variant: 'neutral', icon: 'dot' };
  }
  const r = lista[0];
  if (!r.dadosOperacionaisSuficientes) {
    return { label: 'RB09', variant: 'warning', icon: 'alert' };
  }
  return {
    label: rotuloClassificacao(r.classificacaoPrevista, r.esperaProlongadaPrevista),
    variant: varianteClassificacao(r.classificacaoPrevista, r.esperaProlongadaPrevista),
    icon: r.classificacaoPrevista === 'VIAVEL' && !r.esperaProlongadaPrevista ? 'check' : 'alert'
  };
}

function fraseMudancaDecisao(r) {
  if (!r) return '';
  if (!r.dadosOperacionaisSuficientes) {
    return 'Previsão operacional indisponível ou ambígua (RB09). A avaliação planeada foi preservada sem substituir os dados em falta por zero nem pela hora planeada.';
  }
  const plan = rotuloClassificacao(r.classificacaoPlaneada, r.esperaProlongadaPlaneada).toLowerCase();
  const prev = rotuloClassificacao(r.classificacaoPrevista, r.esperaProlongadaPrevista).toLowerCase();

  if (r.tempoPrevistoSeg !== null && r.tempoPrevistoSeg < 0) {
    return `A decisão mudou de ${plan} para ${prev}: o intervalo previsto é negativo (${formatarDuracaoHumana(r.tempoPrevistoSeg, { incluirSegundosExatos: true })}) porque a partida prevista ocorre antes da chegada prevista.`;
  }
  if (r.classificacaoPlaneada !== r.classificacaoPrevista) {
    return `A decisão mudou de ${plan} para ${prev}: o tempo disponível previsto (${formatarDuracaoHumana(r.tempoPrevistoSeg, { incluirSegundosExatos: true })}) é insuficiente face ao mínimo exigido.`;
  }
  if (r.esperaProlongadaPlaneada !== r.esperaProlongadaPrevista) {
    return `A viabilidade mantém-se, mas a condição de espera prolongada alterou-se com as previsões (${formatarDuracaoHumana(r.tempoPrevistoSeg, { incluirSegundosExatos: true })}).`;
  }
  return `A decisão mantém-se ${prev} com as previsões operacionais (${formatarDuracaoHumana(r.tempoPrevistoSeg, { incluirSegundosExatos: true })} previstos face a ${formatarDuracaoHumana(r.tempoPlaneadoSeg, { incluirSegundosExatos: true })} planeados).`;
}

function classeNoticeDecisao(r) {
  if (!r.dadosOperacionaisSuficientes) return 'notice-warning';
  if (r.classificacaoPrevista === 'INVIAVEL' || (r.tempoPrevistoSeg !== null && r.tempoPrevistoSeg < 0)) {
    return 'notice-danger';
  }
  return 'notice-viable';
}

function tempoMinimoTotalLabel(r) {
  if (r.tempoMinimoSeg === null || r.tempoMinimoSeg === undefined) return 'Indisponível';
  const ped = r.tempoPedonalSeg ?? 0;
  const total = Number(r.tempoMinimoSeg) + Number(ped);
  return formatarDuracaoHumana(total, { incluirSegundosExatos: true });
}

async function carregarDados() {
  carregando.value = true;
  erro.value = '';
  try {
    dadosRt.value = await api.obterRealtime();
  } catch (e) {
    erro.value = e.message || 'Não foi possível carregar os dados de reavaliação.';
  } finally {
    carregando.value = false;
  }
}

async function executarCenario(codigo) {
  if (executandoCenario.value) return;
  executandoCenario.value = codigo;
  erro.value = '';
  try {
    await api.reavaliarRealtime(codigo);
    await carregarDados();
    if (codigo !== 'TODOS') {
      cenarioSelecionado.value = codigo;
    }
    emit('realtime-atualizado');
    emit('anunciar', codigo === 'TODOS' ? 'Todos os cenários de reavaliação foram executados.' : `Cenário ${metaPorCodigo(codigo).codigoExibicao} executado.`);
  } catch (e) {
    erro.value = e.message || 'Não foi possível executar a reavaliação operacional.';
  } finally {
    executandoCenario.value = '';
  }
}

onMounted(carregarDados);
</script>

<template>
  <div class="stack-lg">
    <!-- Faixa discreta e permanente de reprodução offline (desktop e telemóvel) -->
    <section class="offline-strip" aria-label="Contexto da captura offline">
      <div class="offline-strip-main">
        <History :size="18" :stroke-width="1.8" aria-hidden="true" />
        <span>Reprodução offline · Captura TUB de 19/10/2026 às 17:27:08 WEST</span>
      </div>
      <div class="offline-strip-meta">
        {{ dadosRt?.captura?.totalAtualizacoesViagem ?? 70 }} atualizações em
        <span class="mono">trip_updates (2).pb</span> · sem ligação externa
      </div>
    </section>

    <div v-if="erro" class="notice notice-danger" role="alert">
      <div class="notice-body">
        <TriangleAlert :size="18" :stroke-width="1.8" class="notice-icon" aria-hidden="true" />
        <span>{{ erro }}</span>
      </div>
    </div>

    <!-- Layout mestre-detalhe: lista compacta de cenários à esquerda e comparação alinhada à direita -->
    <div class="rt-layout">
      <!-- Lista compacta dos cinco cenários (seleção apenas consulta, botão executa) -->
      <section class="scenario-list" aria-labelledby="titulo-cenarios">
        <div class="scenario-list-head">
          <div>
            <h2 id="titulo-cenarios" class="heading-sm">Cenários</h2>
          </div>
          <button
            v-if="temResultadosPersistidos"
            type="button"
            class="btn btn-primary btn-sm"
            :disabled="!!executandoCenario"
            @click="executarCenario('TODOS')"
          >
            <Play :size="14" :stroke-width="1.9" aria-hidden="true" />
            <span>{{ executandoCenario === 'TODOS' ? 'A executar…' : 'Executar todos' }}</span>
          </button>
        </div>

        <div
          v-for="cen in catalogoCenarios"
          :key="cen.codigo"
          class="scenario-row"
          :class="{ selected: cenarioSelecionado === cen.codigo }"
        >
          <button
            type="button"
            class="scenario-select-btn"
            :aria-pressed="cenarioSelecionado === cen.codigo"
            @click="cenarioSelecionado = cen.codigo"
          >
            <span class="scenario-name">{{ cen.nome }}</span>
            <span class="scenario-meta">
              <span class="mono">{{ cen.codigoExibicao }}</span> · {{ cen.subtitulo }}
            </span>
          </button>

          <div class="inline-wrap">
            <StatusBadge
              :variant="estadoResumoCenario(cen.codigo).variant"
              :label="estadoResumoCenario(cen.codigo).label"
              :icon="estadoResumoCenario(cen.codigo).icon"
            />
            <button
              type="button"
              class="btn btn-secondary btn-sm"
              :disabled="!!executandoCenario"
              :aria-label="`Executar cenário ${cen.nome} (${cen.codigoExibicao})`"
              @click="executarCenario(cen.codigo)"
            >
              <Play :size="14" :stroke-width="1.9" aria-hidden="true" />
              <span>{{ executandoCenario === cen.codigo ? 'A executar…' : 'Executar' }}</span>
            </button>
          </div>
        </div>
      </section>

      <!-- Painel de detalhe e comparação alinhada Planeado vs Previsto -->
      <section class="stack-md" aria-live="polite">
        <div class="panel-header mb-0">
          <div>
            <h2>
              {{ metaPorCodigo(cenarioSelecionado).nome }}
              <span class="mono muted-code">
                ({{ metaPorCodigo(cenarioSelecionado).codigoExibicao }})
              </span>
            </h2>
          </div>

          <label v-if="temResultadosPersistidos" class="checkbox-inline">
            <input v-model="mostrarApenasMaisRecentePorPar" type="checkbox" />
            <span>Apenas mais recente por par</span>
          </label>
        </div>

        <div v-if="carregando" class="panel">
          <p class="section-sub mt-0">A carregar resultados de reavaliação…</p>
        </div>

        <!-- Estado vazio global: única ação de execução (sem duplicar no cabeçalho) -->
        <div v-else-if="!temResultadosPersistidos" class="panel empty-state">
          <div class="empty-state-title">Sem reavaliações executadas</div>
          <p class="empty-state-text">
            Execute a reprodução offline da captura de 19/10/2026 para comparar os horários planeados com as previsões operacionais em RT01, RT02a, RT02b, RT03a e RT03b.
          </p>
          <button
            type="button"
            class="btn btn-primary"
            :disabled="!!executandoCenario"
            @click="executarCenario('TODOS')"
          >
            <Play :size="16" :stroke-width="1.9" aria-hidden="true" />
            <span>{{ executandoCenario === 'TODOS' ? 'A executar cenários…' : 'Executar todos os cenários' }}</span>
          </button>
        </div>

        <!-- Estado vazio do cenário selecionado quando outros já foram executados -->
        <div v-else-if="resultadosDoSelecionado.length === 0" class="panel empty-state">
          <div class="empty-state-title">Cenário ainda não executado</div>
          <p class="empty-state-text">
            Este cenário ainda não tem resultados guardados. Pode executá-lo individualmente para consultar a comparação.
          </p>
          <button
            type="button"
            class="btn btn-primary btn-sm"
            :disabled="!!executandoCenario"
            @click="executarCenario(cenarioSelecionado)"
          >
            <Play :size="15" :stroke-width="1.9" aria-hidden="true" />
            <span>Executar {{ metaPorCodigo(cenarioSelecionado).codigoExibicao }}</span>
          </button>
        </div>

        <!-- Comparação alinhada Planeado vs Previsto -->
        <article
          v-for="r in resultadosDoSelecionado"
          :key="r.reavaliacaoId"
          class="panel stack-md"
        >
          <div class="panel-header mb-0">
            <div>
              <h3>
                {{ r.paragemChegadaNome || `Paragem ${r.paragemChegadaId}` }}
                <span class="mono muted-code">
                  (Paragem {{ r.paragemChegadaId }})
                </span>
              </h3>
              <p class="section-sub">
                Viagem
                <span class="mono">{{ r.tripChegadaId }}</span>{{ r.linhaChegadaCurta ? ` (Linha ${r.linhaChegadaCurta})` : '' }}
                para viagem
                <span class="mono">{{ r.tripPartidaId }}</span>{{ r.linhaPartidaCurta ? ` (Linha ${r.linhaPartidaCurta})` : '' }}
              </p>
            </div>
            <StatusBadge
              v-if="!r.dadosOperacionaisSuficientes"
              variant="warning"
              label="Salvaguarda RB09"
              icon="alert"
            />
          </div>

          <!-- Frase factual de mudança ou preservação de decisão -->
          <div class="notice" :class="classeNoticeDecisao(r)">
            <div class="notice-body">
              <Check
                v-if="r.dadosOperacionaisSuficientes && r.classificacaoPrevista === 'VIAVEL'"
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
              <span>{{ fraseMudancaDecisao(r) }}</span>
            </div>
          </div>

          <!-- Tabela alinhada com exatamente as mesmas linhas em Planeado e Previsto -->
          <div class="table-scroll">
            <table class="compare-table">
              <thead>
                <tr>
                  <th>Métrica</th>
                  <th>Planeado</th>
                  <th>Previsto</th>
                </tr>
              </thead>
              <tbody>
                <tr>
                  <td class="compare-metric">Chegada</td>
                  <td class="compare-val">{{ r.horaChegadaPlaneada || 'Indisponível' }}</td>
                  <td class="compare-val" :class="{ 'is-missing': !r.horaChegadaPrevista }">
                    {{ r.horaChegadaPrevista || 'Em falta' }}
                  </td>
                </tr>
                <tr>
                  <td class="compare-metric">Partida</td>
                  <td class="compare-val">{{ r.horaPartidaPlaneada || 'Indisponível' }}</td>
                  <td class="compare-val" :class="{ 'is-missing': !r.horaPartidaPrevista }">
                    {{ r.horaPartidaPrevista || 'Em falta' }}
                  </td>
                </tr>
                <tr>
                  <td class="compare-metric">Tempo disponível</td>
                  <td class="compare-val">
                    {{ formatarDuracaoHumana(r.tempoPlaneadoSeg, { incluirSegundosExatos: true }) }}
                  </td>
                  <td
                    class="compare-val"
                    :class="{
                      'is-danger':
                        r.classificacaoPrevista === 'INVIAVEL' ||
                        (r.tempoPrevistoSeg !== null &&
                          r.tempoPrevistoSeg !== undefined &&
                          r.tempoPrevistoSeg < ((r.tempoMinimoSeg ?? 120) + (r.tempoPedonalSeg ?? 0))),
                      'is-missing': r.tempoPrevistoSeg === null || r.tempoPrevistoSeg === undefined
                    }"
                  >
                    {{
                      r.tempoPrevistoSeg !== null && r.tempoPrevistoSeg !== undefined
                        ? formatarDuracaoHumana(r.tempoPrevistoSeg, { incluirSegundosExatos: true })
                        : 'Não calculado (RB09)'
                    }}
                  </td>
                </tr>
                <tr>
                  <td class="compare-metric">Tempo mínimo</td>
                  <td class="compare-val">{{ tempoMinimoTotalLabel(r) }}</td>
                  <td class="compare-val">{{ tempoMinimoTotalLabel(r) }}</td>
                </tr>
                <tr>
                  <td class="compare-metric">Classificação</td>
                  <td class="compare-val">
                    <StatusBadge
                      :variant="varianteClassificacao(r.classificacaoPlaneada, r.esperaProlongadaPlaneada)"
                      :label="rotuloClassificacao(r.classificacaoPlaneada, r.esperaProlongadaPlaneada)"
                      :icon="r.classificacaoPlaneada === 'VIAVEL' && !r.esperaProlongadaPlaneada ? 'check' : 'alert'"
                    />
                  </td>
                  <td class="compare-val">
                    <StatusBadge
                      v-if="r.dadosOperacionaisSuficientes && r.classificacaoPrevista"
                      :variant="varianteClassificacao(r.classificacaoPrevista, r.esperaProlongadaPrevista)"
                      :label="rotuloClassificacao(r.classificacaoPrevista, r.esperaProlongadaPrevista)"
                      :icon="r.classificacaoPrevista === 'VIAVEL' && !r.esperaProlongadaPrevista ? 'check' : 'alert'"
                    />
                    <StatusBadge
                      v-else
                      variant="warning"
                      label="Não reavaliável (RB09)"
                      icon="alert"
                    />
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          <TechnicalDetails
            label="Ver detalhes técnicos e explicação comparativa"
            open-label="Ocultar detalhes técnicos"
          >
            <div class="stack-md">
              <div class="quote-box">{{ r.justificacaoComparativa }}</div>

              <div
                v-if="r.motivosIndisponibilidadeOperacional && r.motivosIndisponibilidadeOperacional.length > 0"
                class="stack-sm"
              >
                <div class="fact-label">Motivos de indisponibilidade operacional (RB09)</div>
                <div class="tag-list">
                  <span
                    v-for="(m, mIdx) in r.motivosIndisponibilidadeOperacional"
                    :key="mIdx"
                    class="tag-plain"
                  >
                    {{ m }}
                  </span>
                </div>
              </div>

              <dl class="meta-dl">
                <div>
                  <dt>Identificador da reavaliação</dt>
                  <dd class="mono">{{ r.reavaliacaoId }}</dd>
                </div>
                <div>
                  <dt>Versão dos critérios</dt>
                  <dd class="mono">{{ r.criteriosVersion }}</dd>
                </div>
                <div>
                  <dt>Versão da oferta</dt>
                  <dd class="mono">{{ r.ofertaVersion }}</dd>
                </div>
                <div>
                  <dt>Instante da captura</dt>
                  <dd class="mono">{{ r.instanteCaptura }}</dd>
                </div>
                <div>
                  <dt>Origem dos dados</dt>
                  <dd class="mono">{{ r.origemCaptura }}</dd>
                </div>
                <div>
                  <dt>Persistido em</dt>
                  <dd class="tnum">{{ formatarDataHoraCurta(r.persistidoEm) }}</dd>
                </div>
              </dl>
            </div>
          </TechnicalDetails>
        </article>
      </section>
    </div>
  </div>
</template>
