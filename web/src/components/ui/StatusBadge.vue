<script setup>
import { Check, TriangleAlert } from 'lucide-vue-next';

defineProps({
  variant: {
    type: String,
    default: 'neutral',
    validator: v => ['viable', 'warning', 'danger', 'primary', 'neutral'].includes(v)
  },
  label: {
    type: String,
    required: true
  },
  icon: {
    type: String,
    default: 'dot',
    validator: v => ['dot', 'check', 'alert', 'none'].includes(v)
  }
});
</script>

<template>
  <span class="status-badge" :class="`status-${variant}`">
    <Check v-if="icon === 'check'" :size="14" :stroke-width="2" aria-hidden="true" />
    <TriangleAlert v-else-if="icon === 'alert'" :size="14" :stroke-width="1.9" aria-hidden="true" />
    <span v-else-if="icon === 'dot'" class="status-dot-indicator" aria-hidden="true"></span>
    <span>{{ label }}</span>
  </span>
</template>
