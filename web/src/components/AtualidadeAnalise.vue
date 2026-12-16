<script setup>
import { ref, onMounted, onUnmounted } from 'vue';
import { api } from '../api.js';

const props = defineProps({ id: String });
const emit = defineEmits(['abrir']);
const atual = ref(null);
const nova = ref(null);
const pedido = ref('');
const ocupado = ref(false);
const erro = ref('');
const erroConsulta = ref('');
let timer;
let fim = false;
let consultando = false;

async function consultar() {
  if (consultando) return;
  consultando = true;
  try {
    atual.value = await api.atualidadeAnalise(props.id);
    erroConsulta.value = '';
    if (pedido.value && !nova.value) {
      const detalhe = await api.obterDetalheAnalise(pedido.value);
      if (detalhe.resultado) nova.value = await api.atualidadeAnalise(pedido.value);
      else if (detalhe.analise.terminal) {
        pedido.value = '';
        erro.value = 'A nova análise terminou sem resultado.';
      }
    }
  } catch (e) {
    atual.value = null;
    erroConsulta.value = e.message;
  } finally {
    consultando = false;
    if (!fim) timer = setTimeout(consultar, pedido.value && !nova.value ? 2500 : 15000);
  }
}
async function reavaliar() {
  ocupado.value = true;
  erro.value = '';
  try {
    const resposta = await api.reavaliarOferta(props.id);
    pedido.value = resposta.analise.analysisId;
    clearTimeout(timer);
    await consultar();
  } catch (e) {
    erro.value = e.message;
  } finally {
    ocupado.value = false;
  }
}
onMounted(consultar);
onUnmounted(() => { fim = true; clearTimeout(timer); });
</script>

<template>
  <div class="atualidade" aria-live="polite">
    <p v-if="erroConsulta || erro">{{ erroConsulta || erro }}</p>
    <template v-if="atual">
      <p v-if="atual.versao !== atual.ativa && !atual.novaOferta">Esta análise usa uma oferta histórica. A oferta ativa não cobre o pedido.</p>
      <div v-if="atual.novaOferta && !pedido" class="inline-wrap">
        <strong>Existe outra oferta ativa compatível com esta análise.</strong>
        <button class="btn btn-secondary btn-sm" :disabled="ocupado" @click="reavaliar">
          {{ ocupado ? 'A verificar…' : 'Reavaliar com a oferta atual' }}
        </button>
      </div>
      <p v-if="pedido && !nova">A processar a nova análise · {{ pedido }}</p>
      <div v-if="nova" class="comparacao">
        <strong>Comparação com os mesmos critérios</strong>
        <p>Original · {{ atual.versao.slice(0,17) }} · {{ atual.alternativas }} alternativas · {{ atual.viaveis }} viáveis</p>
        <p>Nova · {{ nova.versao.slice(0,17) }} · {{ nova.alternativas }} alternativas · {{ nova.viaveis }} viáveis</p>
        <button class="btn btn-secondary btn-sm" @click="emit('abrir', pedido)">Abrir nova análise</button>
      </div>
      <p><strong>Trip Updates · {{ atual.realtime.estado }}</strong>
        {{ atual.aviso || (atual.previsoes.length ? '' : 'Mantém-se a avaliação planeada.') }}</p>
      <details v-if="atual.previsoes.length">
        <summary>Ver alterações e previsões por transbordo ({{ atual.previsoes.length }})</summary>
        <p>Captura de {{ new Date(atual.realtime.captura).toLocaleString('pt-PT') }}</p>
        <p v-for="tr in atual.previsoes" :key="tr.transbordo">
          <strong>{{ tr.alternativa }} · {{ tr.transbordo }}</strong> · {{ tr.planeado }} → {{ tr.previsto }}
          {{ tr.tempoPrevistoSeg != null ? '(' + tr.tempoPrevistoSeg + ' s)' : '' }} · {{ tr.motivo }}
        </p>
      </details>
    </template>
  </div>
</template>

<style scoped>
.atualidade { background: var(--c-primary-tint); color: var(--c-primary-text); padding: .8rem 1rem; font-size: .88rem; border-radius: .5rem; margin-top: 1rem; overflow-wrap: anywhere; }
p { margin: .4rem 0; }
details { max-height: 16rem; overflow: auto; }
summary { cursor: pointer; }
.comparacao { margin-bottom: .8rem; }
</style>
