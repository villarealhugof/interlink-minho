<script setup>
import { ref, computed, onMounted } from 'vue';
import { api, classeClassificacao, formatarDuracaoSeg, formatarDataHoraCurta } from '../api.js';

const emit = defineEmits(['realtime-atualizado']);

const dadosRt = ref(null);
const carregando = ref(false);
const executandoCenario = ref('');
const erro = ref('');
const mostrarApenasMaisRecentePorPar = ref(true);

function identificarEtiquetaCenario(r) {
  const id = String(r.reavaliacaoId || '').toUpperCase();
  const trips = `${r.tripChegadaId}->${r.tripPartidaId}`;
  if (id.includes('RT01') || (trips === '19_79->87_534' && r.dadosOperacionaisSuficientes)) {
    return { codigo: 'RT01', titulo: 'Previsões disponíveis para ambas as viagens' };
  }
  if (id.includes('RT02A') || (trips === '19_79->87_534' && !r.dadosOperacionaisSuficientes)) {
    return { codigo: 'RT02a', titulo: 'Previsão de partida em falta (RB09)' };
  }
  if (id.includes('RT02B') || trips === '24_172->87_534') {
    return { codigo: 'RT02b', titulo: 'Correspondência ambígua na captura .pb (RB09)' };
  }
  if (id.includes('RT03A') || trips === '95_32->40_130') {
    return { codigo: 'RT03a', titulo: 'Intervalo previsto insuficiente (< 120 s)' };
  }
  if (id.includes('RT03B') || trips === '85_27->90_260') {
    return { codigo: 'RT03b', titulo: 'Intervalo negativo / Perda de ligação' };
  }
  return { codigo: 'RT', titulo: 'Reavaliação Operacional' };
}

const resultadosVisiveis = computed(() => {
  const lista = dadosRt.value?.resultadosPersistidos || [];
  if (!mostrarApenasMaisRecentePorPar.value) return lista;

  const vistos = new Set();
  const filtrados = [];
  for (const item of lista) {
    const et = identificarEtiquetaCenario(item);
    const chave = `${et.codigo}:${item.tripChegadaId}->${item.tripPartidaId}`;
    if (!vistos.has(chave)) {
      vistos.add(chave);
      filtrados.push(item);
    }
  }
  const ordem = { RT01: 1, RT02a: 2, RT02b: 3, RT03a: 4, RT03b: 5, RT: 9 };
  return filtrados.sort(
    (a, b) => (ordem[identificarEtiquetaCenario(a).codigo] || 9) - (ordem[identificarEtiquetaCenario(b).codigo] || 9)
  );
});

function classePainelPrevisto(r) {
  if (!r.dadosOperacionaisSuficientes) return 'predicted-rb09';
  if (r.classificacaoPrevista === 'INVIAVEL' || (r.tempoPrevistoSeg !== null && r.tempoPrevistoSeg < 0)) {
    return 'predicted-danger';
  }
  return 'predicted-viable';
}

async function carregarDados() {
  carregando.value = true;
  erro.value = '';
  try {
    dadosRt.value = await api.obterRealtime();
  } catch (e) {
    erro.value = e.message || 'Falha ao obter estado da reprodução Realtime.';
  } finally {
    carregando.value = false;
  }
}

async function correrCenario(codigo) {
  executandoCenario.value = codigo;
  erro.value = '';
  try {
    await api.reavaliarRealtime(codigo);
    await carregarDados();
    emit('realtime-atualizado');
  } catch (e) {
    erro.value = e.message || `Falha ao executar cenário ${codigo}.`;
  } finally {
    executandoCenario.value = '';
  }
}

onMounted(carregarDados);
</script>

<template>
  <div style="display: flex; flex-direction: column; gap: 20px">
    <!-- Banner Obrigatório de Reprodução Offline de Captura Real (2026-10-19 17:27:08 WEST) -->
    <section class="rt-capture-banner">
      <div style="max-width: 720px">
        <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 8px">
          <span class="badge badge-warning-solid">
            ● REPRODUÇÃO OFFLINE DE CAPTURA REAL
          </span>
          <span class="badge" style="background: rgba(255,255,255,0.14); color: #FFFFFF; border-color: rgba(255,255,255,0.25)">
            GTFS-Realtime v{{ dadosRt?.captura?.versaoGtfsRealtime || '2.0' }} · Sem Rede Externa
          </span>
        </div>
        <h2 style="color: #FFFFFF; font-size: 18.5px">
          Captura Operacional TUB · 2026-10-19 17:27:08 WEST
          <span class="mono" style="font-size: 13.5px; opacity: 0.78">(2026-10-19T16:27:08Z)</span>
        </h2>
        <p style="font-size: 12.5px; opacity: 0.86; margin-top: 6px">
          Ficheiro local <code>{{ dadosRt?.captura?.ficheiro || 'dados/realtime/trip_updates (2).pb' }}</code>
          com <strong>{{ dadosRt?.captura?.totalAtualizacoesViagem ?? 70 }} atualizações de viagem</strong>
          ({{ dadosRt?.captura?.ocorrenciasParagem275 ?? 19 }} previsões na paragem central <code>#275</code>),
          cruzado com a oferta estática <code>{{ dadosRt?.captura?.ofertaOutubroVersion || 'TUB-2026-v1-amostra-20261019' }}</code>
          e a mesma versão de critérios <code>v{{ dadosRt?.captura?.criteriosVersion || '1.0' }}</code>.
          O ficheiro <code>vehicle_positions (2).pb</code> é tratado apenas como complemento opcional fora do cálculo temporal.
        </p>
      </div>

      <div style="display: flex; flex-direction: column; align-items: flex-end; gap: 10px">
        <button
          type="button"
          class="btn btn-primary"
          style="padding: 11px 18px"
          :disabled="!!executandoCenario"
          @click="correrCenario('TODOS')"
        >
          {{
            executandoCenario === 'TODOS'
              ? 'A reavaliar e persistir RT01–RT03…'
              : '▶ Executar Todos os Cenários (RT01 – RT03)'
          }}
        </button>
        <span style="font-size: 11px; opacity: 0.75">
          Persiste resultados auditáveis em <code>resultados_realtime</code> (COMP06)
        </span>
      </div>
    </section>

    <!-- Barra de Cenários Individuais do Incremento 2 -->
    <section class="card">
      <div class="card-header" style="margin-bottom: 12px">
        <div>
          <h3 class="card-title">Cenários de Validação do Incremento 2 (RT01, RT02 e RT03)</h3>
          <p class="card-subtitle">
            Execute individualmente ou em bloco para comparar a avaliação planeada com a reavaliação operacional
          </p>
        </div>

        <label style="display: inline-flex; align-items: center; gap: 7px; font-size: 12px; cursor: pointer">
          <input v-model="mostrarApenasMaisRecentePorPar" type="checkbox" />
          <span>Agrupar última execução por cenário</span>
        </label>
      </div>

      <div style="display: grid; grid-template-columns: repeat(auto-fit, minmax(230px, 1fr)); gap: 10px">
        <div
          v-for="cen in dadosRt?.cenariosDisponiveis || []"
          :key="cen.codigo"
          style="
            border: 1px solid var(--c-border);
            background: var(--c-surface-alt);
            border-radius: 11px;
            padding: 12px 14px;
            display: flex;
            flex-direction: column;
            justify-content: space-between;
            gap: 10px;
          "
        >
          <div>
            <div style="display: flex; align-items: center; justify-content: space-between; gap: 6px; margin-bottom: 5px">
              <span class="badge badge-primary mono">{{ cen.codigo }}</span>
              <span class="mono" style="font-size: 11px; color: var(--c-muted)">
                {{ cen.tripChegadaId }} → {{ cen.tripPartidaId }}
              </span>
            </div>
            <div style="font-weight: 700; font-size: 12.5px; color: var(--c-heading)">
              {{ cen.titulo }}
            </div>
            <p style="font-size: 11.5px; color: var(--c-muted); margin-top: 4px">
              {{ cen.descricao }}
            </p>
          </div>

          <button
            type="button"
            class="btn btn-outline btn-sm"
            :disabled="!!executandoCenario"
            @click="correrCenario(cen.codigo)"
          >
            {{ executandoCenario === cen.codigo ? 'A executar…' : `Reavaliar ${cen.codigo}` }}
          </button>
        </div>
      </div>
    </section>

    <div v-if="erro" class="alert-banner error">{{ erro }}</div>

    <!-- Estado Vazio -->
    <section
      v-if="!carregando && resultadosVisiveis.length === 0"
      class="card"
      style="text-align: center; padding: 40px 24px"
    >
      <h3 class="card-title" style="font-size: 17px">Nenhuma reavaliação Realtime persistida</h3>
      <p style="color: var(--c-muted); max-width: 560px; margin: 8px auto 18px">
        Clique em <strong>Executar Todos os Cenários (RT01 – RT03)</strong> para processar a captura
        <code>trip_updates (2).pb</code> de <code>2026-10-19</code> através de B3, B4 e COMP06.
      </p>
      <button type="button" class="btn btn-primary" @click="correrCenario('TODOS')">
        ▶ Executar Reprodução Offline (RT01 – RT03)
      </button>
    </section>

    <!-- Cartões Lado a Lado: Planeado vs. Previsto -->
    <section style="display: flex; flex-direction: column; gap: 18px">
      <article
        v-for="r in resultadosVisiveis"
        :key="r.reavaliacaoId"
        class="card"
        style="display: flex; flex-direction: column; gap: 14px"
      >
        <!-- Cabeçalho do Cartão Comparativo -->
        <div style="display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap">
          <div style="display: flex; align-items: center; gap: 10px; flex-wrap: wrap">
            <span class="badge badge-primary mono" style="font-size: 12.5px">
              {{ identificarEtiquetaCenario(r).codigo }}
            </span>
            <h3 style="font-size: 15px; font-weight: 800">
              {{ identificarEtiquetaCenario(r).titulo }}
            </h3>
            <span class="badge badge-neutral mono">
              {{ r.tripChegadaId }}{{ r.linhaChegadaCurta ? ` (L${r.linhaChegadaCurta})` : '' }}
              →
              {{ r.tripPartidaId }}{{ r.linhaPartidaCurta ? ` (L${r.linhaPartidaCurta})` : '' }}
            </span>
            <span class="badge badge-neutral">
              Paragem #{{ r.paragemChegadaId }}
              {{ r.paragemChegadaNome ? `· ${r.paragemChegadaNome}` : '' }}
            </span>
          </div>

          <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap">
            <span class="badge badge-neutral mono">Critérios v{{ r.criteriosVersion }}</span>
            <span
              v-if="r.dadosOperacionaisSuficientes"
              class="badge badge-viable"
            >
              ✓ Dados operacionais suficientes
            </span>
            <span v-else class="badge badge-warning-solid">
              ⚠ RB09 · Dados operacionais insuficientes / ambíguos
            </span>
          </div>
        </div>

        <!-- Comparação Lado a Lado: Planeado vs. Previsto -->
        <div class="rt-compare-grid">
          <!-- Lado Esquerdo: Horário Planeado (GTFS Estático) -->
          <div class="rt-pane">
            <div style="display: flex; align-items: center; justify-content: space-between; gap: 8px">
              <span style="font-size: 11.5px; font-weight: 800; text-transform: uppercase; color: var(--c-primary)">
                1. Referência Planeada (GTFS Estático)
              </span>
              <span
                class="badge"
                :class="classeClassificacao(r.classificacaoPlaneada, r.esperaProlongadaPlaneada)"
              >
                {{ r.classificacaoPlaneada }}
                <template v-if="r.esperaProlongadaPlaneada"> · ESPERA PROLONGADA</template>
              </span>
            </div>

            <div style="display: grid; grid-template-columns: 1fr 1fr 1fr; gap: 10px; margin-top: 4px">
              <div>
                <div style="font-size: 11px; color: var(--c-muted)">Chegada Planeada ({{ r.tripChegadaId }})</div>
                <div class="mono" style="font-size: 17px; font-weight: 800; color: var(--c-heading)">
                  {{ r.horaChegadaPlaneada }}
                </div>
              </div>
              <div>
                <div style="font-size: 11px; color: var(--c-muted)">Partida Planeada ({{ r.tripPartidaId }})</div>
                <div class="mono" style="font-size: 17px; font-weight: 800; color: var(--c-heading)">
                  {{ r.horaPartidaPlaneada }}
                </div>
              </div>
              <div>
                <div style="font-size: 11px; color: var(--c-muted)">Intervalo Planeado</div>
                <div class="mono" style="font-size: 17px; font-weight: 800; color: var(--c-primary)">
                  {{ r.tempoPlaneadoSeg >= 0 ? `+${r.tempoPlaneadoSeg}` : r.tempoPlaneadoSeg }} s
                </div>
              </div>
            </div>

            <div style="font-size: 12px; color: var(--c-muted)">
              Folga teórica: <strong>{{ formatarDuracaoSeg(r.tempoPlaneadoSeg) }}</strong>
              (mínimo exigido: {{ (r.tempoMinimoSeg || 120) + (r.tempoPedonalSeg || 0) }} s).
            </div>
          </div>

          <!-- Lado Direito: Reavaliação Operacional (GTFS-Realtime .pb) -->
          <div class="rt-pane" :class="classePainelPrevisto(r)">
            <div style="display: flex; align-items: center; justify-content: space-between; gap: 8px">
              <span style="font-size: 11.5px; font-weight: 800; text-transform: uppercase; color: var(--c-heading)">
                2. Reavaliação Previsto (Captura 17:27:08 WEST)
              </span>

              <span
                v-if="r.dadosOperacionaisSuficientes && r.classificacaoPrevista"
                class="badge"
                :class="
                  r.classificacaoPrevista === 'INVIAVEL'
                    ? 'badge-danger-solid'
                    : classeClassificacao(r.classificacaoPrevista, r.esperaProlongadaPrevista)
                "
              >
                {{ r.classificacaoPrevista }}
                <template v-if="r.tempoPrevistoSeg !== null && r.tempoPrevistoSeg < 0">
                  · PERDA DE LIGAÇÃO
                </template>
                <template v-else-if="r.esperaProlongadaPrevista"> · ESPERA PROLONGADA</template>
              </span>
              <span v-else class="badge badge-warning-solid">
                NÃO REAVALIÁVEL (RB09)
              </span>
            </div>

            <div style="display: grid; grid-template-columns: 1fr 1fr 1fr; gap: 10px; margin-top: 4px">
              <div>
                <div style="font-size: 11px; color: var(--c-muted)">Chegada Prevista</div>
                <div class="mono" style="font-size: 17px; font-weight: 800; color: var(--c-heading)">
                  {{ r.horaChegadaPrevista || '— (em falta)' }}
                </div>
              </div>
              <div>
                <div style="font-size: 11px; color: var(--c-muted)">Partida Prevista</div>
                <div class="mono" style="font-size: 17px; font-weight: 800; color: var(--c-heading)">
                  {{ r.horaPartidaPrevista || '— (em falta)' }}
                </div>
              </div>
              <div>
                <div style="font-size: 11px; color: var(--c-muted)">Intervalo Previsto</div>
                <div
                  v-if="r.tempoPrevistoSeg !== null && r.tempoPrevistoSeg !== undefined"
                  class="mono"
                  style="font-size: 17px; font-weight: 800"
                  :style="{
                    color: r.tempoPrevistoSeg < 120 ? 'var(--c-danger)' : 'var(--c-viable)'
                  }"
                >
                  {{ r.tempoPrevistoSeg >= 0 ? `+${r.tempoPrevistoSeg}` : r.tempoPrevistoSeg }} s
                </div>
                <div v-else class="mono" style="font-size: 14px; font-weight: 700; color: var(--c-warning-text)">
                  Não calculado
                </div>
              </div>
            </div>

            <!-- Destaque explícito de intervalo negativo (RT03b) -->
            <div
              v-if="r.tempoPrevistoSeg !== null && r.tempoPrevistoSeg < 0"
              style="
                background: var(--c-danger-soft);
                border: 1px solid var(--c-danger-border);
                color: var(--c-danger);
                border-radius: 8px;
                padding: 8px 11px;
                font-size: 12px;
                font-weight: 600;
              "
            >
              ✕ Intervalo negativo ({{ formatarDuracaoSeg(r.tempoPrevistoSeg) }}): a partida prevista de
              <code>{{ r.tripPartidaId }}</code> ({{ r.horaPartidaPrevista }}) antecede a chegada prevista de
              <code>{{ r.tripChegadaId }}</code> ({{ r.horaChegadaPrevista }}), provocando perda efetiva de transbordo.
            </div>

            <!-- Aviso explícito RB09 quando faltam previsões ou há correspondência ambígua (RT02a / RT02b) -->
            <div v-if="!r.dadosOperacionaisSuficientes" class="rb09-alert">
              <div style="font-weight: 800; margin-bottom: 3px">
                ⚠ Salvaguarda RB09 Ativada — Proibido mascarar horário planeado como previsão operacional
              </div>
              <div>
                A avaliação planeada (<strong>{{ r.classificacaoPlaneada }}</strong>,
                <code>+{{ r.tempoPlaneadoSeg }} s</code>) foi preservada integralmente, mas a classificação prevista
                permanece nula por indisponibilidade ou ambiguidade nos dados GTFS-Realtime:
              </div>
              <div style="display: flex; gap: 6px; flex-wrap: wrap; margin-top: 6px">
                <span
                  v-for="(mot, mIdx) in r.motivosIndisponibilidadeOperacional || []"
                  :key="mIdx"
                  class="badge badge-warning-solid mono"
                >
                  {{ mot }}
                </span>
              </div>
            </div>
          </div>
        </div>

        <!-- Explicação Comparativa B4 & Metadados Persistidos -->
        <div class="justificacao-box">
          <strong style="font-size: 11px; text-transform: uppercase; color: var(--c-primary); display: block; margin-bottom: 2px">
            Explicação Comparativa Persistida (COMP05/B4 → COMP06):
          </strong>
          {{ r.justificacaoComparativa }}
        </div>

        <div style="display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; font-size: 11.5px; color: var(--c-muted)">
          <span class="mono">
            ID: {{ r.reavaliacaoId }} · Captura: {{ r.instanteCaptura }} · Origem: {{ r.origemCaptura }}
          </span>
          <span>
            Persistido em PostgreSQL: <strong class="mono">{{ formatarDataHoraCurta(r.persistidoEm) }}</strong>
          </span>
        </div>
      </article>
    </section>
  </div>
</template>
