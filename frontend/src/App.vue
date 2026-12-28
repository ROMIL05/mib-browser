<script setup lang="ts">
import AppShell from '@/components/layout/AppShell.vue'
import ToastContainer from '@/components/common/ToastContainer.vue'
</script>

<template>
  <AppShell>
    <router-view />
  </AppShell>
  <ToastContainer />
</template>
