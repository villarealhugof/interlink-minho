<script setup>
import { ref, computed, watch, useId } from 'vue';
import { Search, X } from 'lucide-vue-next';
import { normalizarTextoPesquisa } from '../../api.js';

const props = defineProps({
  modelValue: { type: String, default: '' },
  paragens: { type: Array, default: () => [] },
  label: { type: String, required: true },
  placeholder: { type: String, default: 'Pesquisar por nome ou código' },
  catalogFailed: { type: Boolean, default: false },
  loadingCatalog: { type: Boolean, default: false },
  required: { type: Boolean, default: false }
});

const emit = defineEmits(['update:modelValue']);

const inputId = useId();
const listboxId = useId();

const query = ref('');
const open = ref(false);
const activeIndex = ref(-1);
const invalidSelectionWarning = ref(false);

const mapaParagens = computed(() => {
  const m = new Map();
  for (const p of props.paragens) {
    m.set(String(p.stopId), p);
  }
  return m;
});

function formatarOpcaoSelecionada(paragem) {
  if (!paragem) return '';
  return `${paragem.nome} (${paragem.stopId})`;
}

const modoManual = computed(() => props.catalogFailed || (!props.loadingCatalog && props.paragens.length === 0));

const opcoesFiltradas = computed(() => {
  if (modoManual.value) return [];
  const termo = normalizarTextoPesquisa(query.value);
  if (!termo) {
    return props.paragens.slice(0, 40);
  }

  const exatas = [];
  const prefixo = [];
  const contem = [];

  for (const p of props.paragens) {
    const idStr = String(p.stopId);
    const idNorm = idStr.toLowerCase();
    const nomeNorm = normalizarTextoPesquisa(p.nome);

    if (idNorm === termo || nomeNorm === termo) {
      exatas.push(p);
    } else if (idNorm.startsWith(termo) || nomeNorm.startsWith(termo)) {
      prefixo.push(p);
    } else if (nomeNorm.includes(termo) || idNorm.includes(termo)) {
      contem.push(p);
    }
    if (exatas.length + prefixo.length + contem.length >= 60) break;
  }
  return [...exatas, ...prefixo, ...contem].slice(0, 40);
});

const activeOptionId = computed(() => {
  if (!open.value || activeIndex.value < 0 || activeIndex.value >= opcoesFiltradas.value.length) {
    return undefined;
  }
  return `${listboxId}-opt-${opcoesFiltradas.value[activeIndex.value].stopId}`;
});

function sincronizarTextoDeModel(val) {
  const str = String(val || '').trim();
  if (!str) {
    query.value = '';
    invalidSelectionWarning.value = false;
    return;
  }
  const encontrada = mapaParagens.value.get(str);
  if (encontrada) {
    query.value = formatarOpcaoSelecionada(encontrada);
    invalidSelectionWarning.value = false;
  } else {
    query.value = str;
  }
}

watch(
  () => [props.modelValue, props.paragens.length],
  ([novoVal]) => {
    const str = String(novoVal || '').trim();
    if (!open.value) {
      sincronizarTextoDeModel(str);
    } else if (str) {
      const encontrada = mapaParagens.value.get(str);
      if (encontrada) {
        query.value = formatarOpcaoSelecionada(encontrada);
      }
    }
  },
  { immediate: true }
);

function aoEscrever(event) {
  const texto = event.target.value;
  query.value = texto;
  invalidSelectionWarning.value = false;

  if (modoManual.value) {
    emit('update:modelValue', texto.trim());
    return;
  }

  open.value = true;
  activeIndex.value = 0;

  // Ao editar livremente uma seleção, invalida imediatamente o ID antigo até nova escolha válida
  const textoLimpo = texto.trim();
  if (!textoLimpo) {
    emit('update:modelValue', '');
    return;
  }

  const correspondenteExata = mapaParagens.value.get(textoLimpo);
  if (correspondenteExata && query.value === formatarOpcaoSelecionada(correspondenteExata)) {
    emit('update:modelValue', String(correspondenteExata.stopId));
  } else if (props.modelValue !== '') {
    emit('update:modelValue', '');
  }
}

function selecionarParagem(paragem) {
  const id = String(paragem.stopId);
  query.value = formatarOpcaoSelecionada(paragem);
  invalidSelectionWarning.value = false;
  open.value = false;
  activeIndex.value = -1;
  emit('update:modelValue', id);
}

function limparSelecao() {
  query.value = '';
  invalidSelectionWarning.value = false;
  emit('update:modelValue', '');
  if (!modoManual.value) {
    open.value = true;
    activeIndex.value = 0;
  }
}

function aoFocar() {
  if (!modoManual.value) {
    open.value = true;
    activeIndex.value = opcoesFiltradas.value.length > 0 ? 0 : -1;
  }
}

function aoPerderFoco() {
  setTimeout(() => {
    open.value = false;
    activeIndex.value = -1;
    if (modoManual.value) return;

    const textoLimpo = query.value.trim();
    if (!textoLimpo) {
      emit('update:modelValue', '');
      invalidSelectionWarning.value = false;
      return;
    }

    if (props.modelValue) {
      const atual = mapaParagens.value.get(String(props.modelValue));
      if (atual && textoLimpo === formatarOpcaoSelecionada(atual)) {
        invalidSelectionWarning.value = false;
        return;
      }
    }

    // Se o utilizador escreveu um código exato de paragem do catálogo, resolve-o de forma segura
    const porIdExato = mapaParagens.value.get(textoLimpo);
    if (porIdExato) {
      selecionarParagem(porIdExato);
      return;
    }

    // Caso contrário, mantém ID invalidado e avisa para selecionar uma paragem válida
    emit('update:modelValue', '');
    invalidSelectionWarning.value = true;
  }, 140);
}

function aoTeclar(event) {
  if (modoManual.value) return;

  if (event.key === 'ArrowDown') {
    event.preventDefault();
    if (!open.value) {
      open.value = true;
      activeIndex.value = 0;
    } else if (opcoesFiltradas.value.length > 0) {
      activeIndex.value = (activeIndex.value + 1) % opcoesFiltradas.value.length;
    }
  } else if (event.key === 'ArrowUp') {
    event.preventDefault();
    if (open.value && opcoesFiltradas.value.length > 0) {
      activeIndex.value = (activeIndex.value - 1 + opcoesFiltradas.value.length) % opcoesFiltradas.value.length;
    }
  } else if (event.key === 'Enter' && open.value) {
    if (activeIndex.value >= 0 && activeIndex.value < opcoesFiltradas.value.length) {
      event.preventDefault();
      selecionarParagem(opcoesFiltradas.value[activeIndex.value]);
    }
  } else if (event.key === 'Escape') {
    open.value = false;
    activeIndex.value = -1;
  }
}
</script>

<template>
  <div class="field">
    <label class="field-label" :for="inputId">{{ label }}</label>
    <div class="combobox">
      <div class="combobox-input-wrap">
        <Search :size="16" :stroke-width="1.75" class="combobox-search-icon" aria-hidden="true" />
        <input
          :id="inputId"
          type="text"
          class="field-input combobox-input"
          :class="{ mono: modoManual }"
          :value="query"
          :placeholder="modoManual ? 'Introduza o código da paragem (ex.: 186)' : placeholder"
          :required="required"
          autocomplete="off"
          :role="modoManual ? undefined : 'combobox'"
          :aria-expanded="modoManual ? undefined : open"
          :aria-controls="modoManual ? undefined : listboxId"
          :aria-activedescendant="modoManual ? undefined : activeOptionId"
          :aria-autocomplete="modoManual ? undefined : 'list'"
          @input="aoEscrever"
          @focus="aoFocar"
          @blur="aoPerderFoco"
          @keydown="aoTeclar"
        />
        <button
          v-if="query"
          type="button"
          class="combobox-clear"
          :aria-label="`Limpar ${label.toLowerCase()}`"
          @mousedown.prevent="limparSelecao"
        >
          <X :size="15" :stroke-width="1.9" aria-hidden="true" />
        </button>
      </div>

      <div
        v-if="!modoManual && open"
        :id="listboxId"
        role="listbox"
        class="combobox-dropdown"
        :aria-label="`Sugestões para ${label}`"
      >
        <div v-if="opcoesFiltradas.length === 0" class="combobox-empty">
          Nenhuma paragem encontrada para «{{ query.trim() }}».
        </div>
        <div
          v-for="(p, idx) in opcoesFiltradas"
          :id="`${listboxId}-opt-${p.stopId}`"
          :key="p.stopId"
          role="option"
          :aria-selected="String(modelValue) === String(p.stopId)"
          class="combobox-option"
          :class="{
            active: idx === activeIndex,
            selected: String(modelValue) === String(p.stopId)
          }"
          @mousedown.prevent="selecionarParagem(p)"
          @mouseenter="activeIndex = idx"
        >
          <span>{{ p.nome }}</span>
          <span class="combobox-option-id">{{ p.stopId }}</span>
        </div>
      </div>
    </div>

    <span v-if="modoManual" class="field-help is-warning">
      Catálogo de paragens indisponível. Introduza o código da paragem manualmente.
    </span>
    <span v-else-if="invalidSelectionWarning" class="field-help is-danger">
      Selecione uma paragem da lista ou introduza um código válido do catálogo.
    </span>
  </div>
</template>
