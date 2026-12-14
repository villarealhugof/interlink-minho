<script setup>
import { ref, useId } from 'vue';
import { ChevronDown } from 'lucide-vue-next';

const props = defineProps({
  label: { type: String, required: true },
  openLabel: { type: String, default: '' },
  boxed: { type: Boolean, default: false },
  defaultOpen: { type: Boolean, default: false }
});

const open = ref(props.defaultOpen);
const panelId = useId();
</script>

<template>
  <div class="tech-details" :class="{ 'is-boxed': boxed }">
    <button
      type="button"
      class="tech-details-trigger"
      :aria-expanded="open"
      :aria-controls="panelId"
      @click="open = !open"
    >
      <span>{{ open && openLabel ? openLabel : label }}</span>
      <ChevronDown
        :size="18"
        :stroke-width="1.75"
        class="tech-details-chevron"
        :class="{ open }"
        aria-hidden="true"
      />
    </button>
    <div v-if="open" :id="panelId" class="tech-details-body">
      <slot />
    </div>
  </div>
</template>
