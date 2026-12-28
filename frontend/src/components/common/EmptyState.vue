<script setup lang="ts">
defineProps<{
  title: string
  description?: string
}>()
</script>

<template>
  <div class="empty">
    <div class="empty-title">{{ title }}</div>
    <div v-if="description" class="empty-desc">{{ description }}</div>
    <div v-if="$slots.default" class="empty-action">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.empty {
  padding: 36px 20px;
  text-align: center;
  color: var(--text-muted);
}

.empty-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--text-secondary);
}

.empty-desc {
  margin-top: 4px;
  font-size: 12px;
}

.empty-action {
  margin-top: 12px;
}
</style>
