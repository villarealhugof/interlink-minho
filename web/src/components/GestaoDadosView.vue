<script setup>
import { ref, watch } from 'vue';
import { Download } from 'lucide-vue-next';
import { api } from '../api.js';
import { exportarGestaoCsv, exportarGestaoPdf } from '../exportacao.js';

import ComparacaoFicheiros from './ComparacaoFicheiros.vue';

const props = defineProps({ estado: Object });
const dados = ref(null);
const erro = ref('');
const comparar = ref('');
const campos = { paragens: 'Paragens', linhas: 'Linhas', viagens: 'Viagens', horarios: 'Horários' };
const mudancas = {
  novasParagens: 'Paragens adicionadas', paragensRemovidas: 'Paragens removidas',
  novasLinhas: 'Linhas adicionadas', linhasRemovidas: 'Linhas removidas',
  viagensAlteradas: 'Viagens com horários ou paragens alterados'
};
const data = iso => iso ? new Date(iso).toLocaleString('pt-PT', { timeZone: 'Europe/Lisbon' }) : '—';
const curto = id => id?.slice(0, 17);
const numero = valor => valor.toLocaleString('pt-PT');
const rotuloGravidade = g => ({ CRITICA: 'Crítica', AVISO: 'Aviso', INFORMATIVA: 'Informativa' })[g] || g;
const classeGravidade = g => ({ CRITICA: 'sev-critica', AVISO: 'sev-aviso', INFORMATIVA: 'sev-info' })[g] || 'sev-info';
function exportarCsv() { exportarGestaoCsv(dados.value, props.estado); }
function exportarPdf() { exportarGestaoPdf(dados.value, props.estado); }
let pedido = 0;
async function atualizar() {
  const atual = ++pedido;
  try {
    const resp = await api.gestaoGtfs(comparar.value);
    if (atual !== pedido) return;
    dados.value = resp;
    erro.value = '';
  } catch (e) {
    if (atual === pedido) erro.value = e.message;
  }
}
watch(() => props.estado?.gtfs?.tentativa, () => {
  comparar.value = '';
  atualizar();
}, { immediate: true });
</script>

<template>
  <div class="stack-lg gestao">
    <p v-if="erro" class="notice notice-danger">{{ erro }}</p>
    <template v-if="dados">
      <section class="panel" aria-labelledby="titulo-alertas-qualidade">
        <div class="gestao-header">
          <div>
            <h2 id="titulo-alertas-qualidade" class="mb-0">Alertas de qualidade dos dados</h2>
            <p class="sub-info" v-if="dados.resumoAlertas">
              {{ dados.resumoAlertas.criticas }} crítica(s) · {{ dados.resumoAlertas.avisos }} aviso(s) · {{ dados.resumoAlertas.informativas }} informativa(s)
            </p>
          </div>
          <div class="inline-wrap">
            <button type="button" class="btn btn-secondary btn-sm" @click="exportarCsv">
              <Download :size="15" :stroke-width="1.8" aria-hidden="true" />
              <span>Exportar CSV</span>
            </button>
            <button type="button" class="btn btn-secondary btn-sm" @click="exportarPdf">
              <Download :size="15" :stroke-width="1.8" aria-hidden="true" />
              <span>Exportar PDF</span>
            </button>
          </div>
        </div>
        <p v-if="!dados.alertasQualidade?.length" class="alertas-ok">
          Sem alertas ativos. O calendário, as fontes e os indicadores de qualidade encontram-se regulares.
        </p>
        <ul v-else class="lista-alertas">
          <li v-for="al in dados.alertasQualidade" :key="al.codigo" class="alerta-item" :class="classeGravidade(al.gravidade)">
            <span class="sev-pill" :class="classeGravidade(al.gravidade)">{{ rotuloGravidade(al.gravidade) }}</span>
            <div class="alerta-corpo">
              <strong>{{ al.titulo }}</strong>
              <p>{{ al.descricao }}</p>
              <p v-if="al.detalhe" class="alerta-detalhe">{{ al.detalhe }}</p>
            </div>
          </li>
        </ul>
      </section>

      <section class="panel">
        <h2>Transportes Urbanos de Braga</h2>
        <div class="fontes">
          <div>
            <h3>Horários · {{ dados.gtfs.fonte }}</h3>
            <p>{{ dados.gtfs.recurso || 'Oferta local' }} · <span :title="dados.ativa.versao">{{ curto(dados.ativa.versao) }}</span></p>
            <p>Publicação ou última modificação · {{ data(dados.gtfs.publicacao) }}</p>
            <ul v-if="dados.gtfs.fontes" class="origens">
              <li v-for="(situacao, origem) in dados.gtfs.fontes" :key="origem">
                <strong>{{ origem }}</strong> · {{ situacao }}
              </li>
            </ul>
            <p>Última tentativa · {{ data(dados.gtfs.tentativa) }}</p>
            <p>Último sucesso · {{ data(dados.gtfs.verificacao) }}</p>
            <p v-if="!dados.gtfs.cobreHoje" class="alerta">O calendário não cobre o dia de hoje.</p>
          </div>
          <div v-if="estado?.realtime">
            <h3>Trip Updates · {{ estado.realtime.estado }}</h3>
            <p>{{ estado.realtime.recurso || 'Previsões da TUB' }}</p>
            <p>Captura · {{ data(estado.realtime.captura) }}</p>
            <p>Último sucesso · {{ data(estado.realtime.verificacao) }}</p>
            <p>Limite de idade · {{ estado.realtime.limiteSeg }} s</p>
            <p v-if="!estado.realtime.utilizavel" class="alerta">{{ estado.realtime.erro || 'Mantém-se a avaliação planeada.' }}</p>
          </div>
        </div>
      </section>
      <section class="panel">
        <h2>Comparar ofertas</h2>
        <label v-if="dados.anterior">Comparar a versão ativa com
          <select class="field-select" :value="dados.anterior.versao" @change="comparar = $event.target.value; atualizar()">
            <option v-for="id in dados.versoes" :key="id" :value="id">{{ curto(id) }}</option>
          </select>
        </label>
        <p v-else>Ainda só existe uma versão disponível.</p>
        <div class="tabela"><table>
          <thead><tr><th>Indicador</th><th v-if="dados.anterior">Referência</th><th>Ativa</th><th v-if="dados.anterior">Diferença</th></tr></thead>
          <tbody>
            <tr v-for="(rotulo, k) in campos" :key="k">
              <td>{{ rotulo }}</td><td v-if="dados.anterior">{{ numero(dados.anterior[k]) }}</td>
              <td><strong>{{ numero(dados.ativa[k]) }}</strong></td>
              <td v-if="dados.anterior">{{ dados.ativa[k] > dados.anterior[k] ? '+' : '' }}{{ numero(dados.ativa[k] - dados.anterior[k]) }}</td>
            </tr>
            <tr><td>Calendário</td><td v-if="dados.anterior">{{ dados.anterior.inicio }} — {{ dados.anterior.fim }}</td>
              <td>{{ dados.ativa.inicio }} — {{ dados.ativa.fim }}</td><td v-if="dados.anterior"></td></tr>
          </tbody>
        </table></div>
        <details v-if="dados.comparacao">
          <summary>Diferenças por ficheiro · referência → oferta ativa</summary>
          <ComparacaoFicheiros :relatorio="dados.comparacao" />
        </details>
        <template v-if="dados.anterior">
          <details v-for="(rotulo, k) in mudancas" :key="k">
            <summary>{{ rotulo }} · {{ dados[k].length }}</summary>
            <p>{{ dados[k].join(', ') || 'Sem alterações.' }}</p>
          </details>
        </template>
      </section>
      <section class="panel">
        <h2>Histórico de verificações dos horários</h2>
        <p v-if="dados.aviso">{{ dados.aviso }}</p>
        <p v-if="!dados.historico.length">Ainda não há verificações registadas.</p>
        <div v-else class="tabela"><table>
          <thead><tr><th>Data · Lisboa</th><th>Resultado</th><th>Versão mantida ou publicada</th><th>Recurso ou motivo</th></tr></thead>
          <tbody><tr v-for="(h,i) in dados.historico" :key="i">
            <td>{{ data(h.instante) }}</td><td>{{ ({ ATUALIZADA:'Atualizada', SEM_ALTERACOES:'Sem alterações', FALHA:'Falha' })[h.resultado] }}</td>
            <td :title="h.versao">{{ curto(h.versao) }}</td><td>{{ [h.recurso, h.motivo].filter(Boolean).join(' · ') }}</td>
          </tr></tbody>
        </table></div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.gestao, .panel { min-width: 0; }
.fontes { display: grid; grid-template-columns: repeat(auto-fit,minmax(min(100%,290px),1fr)); gap: 1rem; }
.origens { list-style: none; padding: 0; font-size: .85rem; }
.origens li { padding: .4rem 0; border-top: 1px solid var(--c-border); }
.fontes > div { background: var(--c-surface-subtle); padding: 1rem; border-left: 3px solid var(--c-primary); }
h2 { margin: 0 0 1rem; font-size: 1.15rem; }
h3 { margin: 0 0 .75rem; font-size: 1rem; color: var(--c-primary-text); }
p, label, details { font-size: .9rem; margin: .45rem 0; overflow-wrap: anywhere; }
.alerta { color: var(--c-warning-text); background: var(--c-warning-tint); padding: .5rem; }
.tabela { overflow: auto; max-height: 24rem; margin: 1rem 0; }
table { width: 100%; border-collapse: collapse; font-size: .875rem; font-variant-numeric: tabular-nums; }
th, td { padding: .7rem; border-bottom: 1px solid var(--c-border); text-align: left; white-space: nowrap; }
th { background: var(--c-primary-tint); color: var(--c-primary-text); }
summary { cursor: pointer; }
select { width: auto; max-width: 100%; }
.gestao-header { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: flex-start; gap: .75rem; margin-bottom: .75rem; }
.mb-0 { margin-bottom: 0; }
.sub-info { margin: .25rem 0 0; font-size: .84rem; color: var(--c-text-muted); }
.alertas-ok { padding: .65rem .85rem; border-radius: .45rem; background: var(--c-viable-tint); color: var(--c-viable); border: 1px solid var(--c-viable-border); }
.lista-alertas { list-style: none; padding: 0; margin: .5rem 0 0; display: flex; flex-direction: column; gap: .6rem; }
.alerta-item { display: flex; align-items: flex-start; gap: .75rem; padding: .7rem .85rem; border-radius: .45rem; border-left: 4px solid var(--c-border); background: var(--c-surface-subtle); }
.alerta-item.sev-critica { border-left-color: #c62828; background: #fef2f2; }
.alerta-item.sev-aviso { border-left-color: #d97706; background: var(--c-warning-tint); }
.alerta-item.sev-info { border-left-color: #0f5ea8; background: var(--c-primary-tint); }
.sev-pill { font-size: .74rem; font-weight: 700; padding: .2rem .55rem; border-radius: 999px; white-space: nowrap; }
.sev-pill.sev-critica { background: #c62828; color: #fff; }
.sev-pill.sev-aviso { background: #d97706; color: #fff; }
.sev-pill.sev-info { background: #0f5ea8; color: #fff; }
.alerta-corpo p { margin: .2rem 0 0; }
.alerta-detalhe { font-size: .82rem; color: var(--c-text-muted); }
</style>
