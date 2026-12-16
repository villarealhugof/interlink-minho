<script setup>
import { ref } from 'vue';
const props = defineProps({ relatorio: { type: Object, required: true } });
const aberto = ref('');
const num = n => n == null ? '—' : n.toLocaleString('pt-PT');
</script>

<template>
  <div class="ficheiros">
    <p v-if="props.relatorio.referencia">Referência · {{ relatorio.referencia.slice(0, 17) }}</p>
    <p v-if="relatorio.inicio">
      {{ relatorio.inicioAnterior }} — {{ relatorio.fimAnterior }} → <strong>{{ relatorio.inicio }} — {{ relatorio.fim }}</strong>
      · {{ relatorio.calendario }} · {{ relatorio.cobreHoje ? 'Cobre hoje' : 'Sem cobertura hoje' }}
    </p>
    <p v-if="relatorio.inicio && !relatorio.erros.length" class="igual">Validação concluída. A oferta ativa não foi alterada.</p>
    <p v-for="e in relatorio.erros" :key="e" class="erro">{{ e }}</p>
    <div class="scroll">
      <table>
        <thead><tr><th>Ficheiro</th><th>Estado</th><th>Referência</th><th>Comparado</th><th>Adicionados</th><th>Removidos</th><th>Alterados</th></tr></thead>
        <tbody>
          <template v-for="f in relatorio.ficheiros" :key="f.nome">
            <tr>
              <td><button type="button" :aria-expanded="aberto === f.nome" @click="aberto = aberto === f.nome ? '' : f.nome">
                {{ aberto === f.nome ? '−' : '+' }} {{ f.nome }}
              </button></td>
              <td :class="{ igual: f.estado === 'Igual', erro: ['Em falta','Inválido'].includes(f.estado) }">{{ f.estado }}</td>
              <td>{{ num(f.antes) }}</td><td>{{ num(f.depois) }}</td>
              <td>{{ num(f.adicionados) }}</td><td>{{ num(f.eliminados) }}</td><td>{{ num(f.alterados) }}</td>
            </tr>
            <tr v-if="aberto === f.nome"><td colspan="7" class="detalhe">
              <p>Chave · {{ f.chave || '—' }}</p>
              <p>Colunas · {{ f.atributos?.join(', ') || '—' }}</p>
              <p v-if="f.novos?.length">Colunas novas · {{ f.novos.join(', ') }}</p>
              <p v-if="f.removidos?.length">Colunas removidas · {{ f.removidos.join(', ') }}</p>
              <p v-for="(n,k) in f.campos" :key="k">{{ k }} · {{ num(n) }} alterações</p>
              <p v-for="(v,i) in f.exemplos" :key="i">{{ v.id }} · {{ v.campo }} · {{ v.antes }} → {{ v.depois }}</p>
              <p v-if="f.dataFicheiro">Data do ficheiro comparado · {{ new Date(f.dataFicheiro).toLocaleString('pt-PT') }}</p>
              <p>SHA-256 de referência · <code>{{ f.hashAntes || '—' }}</code></p>
              <p>SHA-256 comparado · <code>{{ f.hashDepois || '—' }}</code></p>
            </td></tr>
          </template>
        </tbody>
      </table>
    </div>
    <p>Seleciona um ficheiro para consultar chaves, colunas e assinaturas. A data interna do ficheiro é indicativa.</p>
  </div>
</template>

<style scoped>
.ficheiros { min-width: 0; font-size: .86rem; }
.scroll { overflow: auto; margin: .8rem 0; }
table { width: 100%; border-collapse: collapse; font-variant-numeric: tabular-nums; }
th, td { padding: .65rem; border-bottom: 1px solid var(--c-border); text-align: right; white-space: nowrap; }
th { background: var(--c-primary-tint); color: var(--c-primary-text); }
th:nth-child(-n+2), td:nth-child(-n+2) { text-align: left; }
button { cursor: pointer; color: var(--c-primary); background: transparent; border: 0; padding: 0; font-weight: 600; }
.igual { color: var(--c-viable); }
.erro { color: var(--c-danger-text); }
.detalhe { background: var(--c-surface-subtle); white-space: normal; overflow-wrap: anywhere; max-width: 40rem; }
p { margin: .4rem 0; }
</style>
