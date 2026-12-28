<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{
  label: string
  tone?: 'success' | 'warning' | 'danger' | 'info' | 'purple' | 'neutral'
}>()

const cls = computed(() => `badge badge-${props.tone || 'neutral'}`)
</script>

<template>
  <span :class="cls">{{ label }}</span>
</template>

<style scoped>
.badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.02em;
  white-space: nowrap;
  border: 1px solid transparent;
}

.badge-success {
  background: var(--success-soft);
  color: #4ade80;
  border-color: rgba(34, 197, 94, 0.3);
}

.badge-warning {
  background: var(--warning-soft);
  color: #fbbf24;
  border-color: rgba(245, 158, 11, 0.3);
}

.badge-danger {
  background: var(--danger-soft);
  color: #f17463;
  border-color: rgba(179, 91, 79, 0.5);
}

.badge-info {
  background: var(--info-soft);
  color: #f8a296;
  border-color: rgba(241, 116, 99, 0.32);
}

.badge-purple {
  background: var(--purple-soft);
  color: #f5f5f6;
  border-color: rgba(179, 91, 79, 0.45);
}

.badge-neutral {
  background: rgba(138, 138, 146, 0.14);
  color: var(--text-secondary);
  border-color: rgba(138, 138, 146, 0.28);
}
</style>
