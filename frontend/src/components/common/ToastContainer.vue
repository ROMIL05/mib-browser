<script setup lang="ts">
import { X } from 'lucide-vue-next'
import { useAppStore } from '@/stores/app'

const appStore = useAppStore()
</script>

<template>
  <div class="toast-stack">
    <div v-for="t in appStore.toasts" :key="t.id" class="toast" :class="`toast-${t.kind}`">
      <span class="toast-msg">{{ t.message }}</span>
      <button class="toast-close" type="button" @click="appStore.dismissToast(t.id)">
        <X :size="14" />
      </button>
    </div>
  </div>
</template>

<style scoped>
.toast-stack {
  position: fixed;
  right: 18px;
  bottom: 18px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  z-index: 2000;
  max-width: 380px;
}

.toast {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 14px;
  border-radius: var(--radius-md);
  background: var(--bg-surface-elevated);
  border: 1px solid var(--border-strong);
  box-shadow: var(--shadow-lg);
  font-size: 12.5px;
}

.toast-success {
  border-color: rgba(34, 197, 94, 0.45);
  color: #86efac;
}

.toast-error {
  border-color: rgba(217, 95, 79, 0.65);
  color: #f8a296;
}

.toast-info {
  border-color: rgba(179, 91, 79, 0.55);
  color: #f5f5f6;
}

.toast-close {
  border: none;
  background: transparent;
  color: inherit;
  opacity: 0.7;
  cursor: pointer;
  padding: 2px;
  display: flex;
}

.toast-close:hover {
  opacity: 1;
}
</style>
