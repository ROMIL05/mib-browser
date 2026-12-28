<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { FileUp, RefreshCw, Search, Trash2 } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { useAppStore } from '@/stores/app'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { MibModule } from '@/types/api'

const appStore = useAppStore()
const modules = ref<MibModule[]>([])
const loading = ref(false)
const uploading = ref(false)
const search = ref('')
const kindFilter = ref<'all' | 'builtin' | 'custom'>('all')
const fileInput = ref<HTMLInputElement | null>(null)
const dragOver = ref(false)

const filtered = computed(() => {
  const q = search.value.trim().toLowerCase()
  return modules.value.filter((m) => {
    if (kindFilter.value === 'builtin' && !m.builtIn) return false
    if (kindFilter.value === 'custom' && m.builtIn) return false
    if (!q) return true
    return (
      (m.name || '').toLowerCase().includes(q) ||
      (m.fileName || '').toLowerCase().includes(q) ||
      (m.oid || '').toLowerCase().includes(q)
    )
  })
})

async function loadModules(): Promise<void> {
  loading.value = true
  try {
    const res = await api.listMibModules()
    modules.value = res.modules || []
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  } finally {
    loading.value = false
  }
}

async function handleFile(file: File): Promise<void> {
  uploading.value = true
  try {
    const res = await api.uploadMibFile(file)
    appStore.notify(`Uploaded MIB module: ${res.module.name} (${res.module.nodeCount} nodes)`, 'success')
    await loadModules()
  } catch (err) {
    appStore.notify((err as Error).message, 'error', 5500)
  } finally {
    uploading.value = false
    if (fileInput.value) fileInput.value.value = ''
  }
}

function onFileChange(evt: Event): void {
  const input = evt.target as HTMLInputElement
  const f = input.files?.[0]
  if (f) handleFile(f)
}

function onDrop(evt: DragEvent): void {
  dragOver.value = false
  const f = evt.dataTransfer?.files?.[0]
  if (f) handleFile(f)
}

async function removeModule(m: MibModule): Promise<void> {
  if (!m.id || m.builtIn) return
  if (!window.confirm(`Delete custom MIB module "${m.name}"?`)) return
  try {
    await api.deleteMibModule(m.id)
    appStore.notify(`Deleted ${m.name}`, 'success')
    await loadModules()
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

onMounted(loadModules)
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">MIB File Manager</h1>
        <p class="page-subtitle">Manage embedded RFC MIBs and upload custom enterprise MIB definitions</p>
      </div>
      <div class="header-actions">
        <button class="btn" type="button" :disabled="loading" @click="loadModules">
          <RefreshCw :size="14" />
          <span>Refresh</span>
        </button>
      </div>
    </div>

    <section
      class="upload-zone"
      :class="{ active: dragOver }"
      @dragover.prevent="dragOver = true"
      @dragleave.prevent="dragOver = false"
      @drop.prevent="onDrop"
    >
      <FileUp :size="24" class="upload-icon" />
      <div class="upload-title">
        {{ uploading ? 'Parsing and storing MIB file...' : 'Drop a .mib / .my / .txt file here to upload' }}
      </div>
      <div class="muted">Validated via Go gomib parser and persisted to PostgreSQL</div>
      <input ref="fileInput" type="file" hidden @change="onFileChange" />
      <button class="btn btn-primary" type="button" :disabled="uploading" @click="fileInput?.click()">
        Choose File
      </button>
    </section>

    <section class="card">
      <div class="card-header">
        <div class="row-actions" style="flex-wrap: wrap">
          <div class="search-box">
            <Search :size="14" class="muted" />
            <input v-model="search" class="input" placeholder="Filter modules by name or OID..." />
          </div>
          <div class="tabs">
            <button type="button" class="tab-btn" :class="{ active: kindFilter === 'all' }" @click="kindFilter = 'all'">
              All ({{ modules.length }})
            </button>
            <button
              type="button"
              class="tab-btn"
              :class="{ active: kindFilter === 'builtin' }"
              @click="kindFilter = 'builtin'"
            >
              Built-in
            </button>
            <button
              type="button"
              class="tab-btn"
              :class="{ active: kindFilter === 'custom' }"
              @click="kindFilter = 'custom'"
            >
              Custom
            </button>
          </div>
        </div>
      </div>

      <div v-if="filtered.length === 0" class="card-body">
        <EmptyState title="No MIB modules matched" description="Try another filter or upload a custom MIB file." />
      </div>
      <div v-else class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>Module</th>
              <th>Root OID</th>
              <th>Source</th>
              <th>Nodes</th>
              <th>Organization</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="m in filtered" :key="m.id || m.name">
              <td>
                <strong>{{ m.name }}</strong>
                <div v-if="m.fileName" class="muted mono" style="font-size: 11px">{{ m.fileName }}</div>
              </td>
              <td class="mono">{{ m.oid || '—' }}</td>
              <td>
                <StatusBadge :label="m.builtIn ? 'BUILT-IN' : 'CUSTOM'" :tone="m.builtIn ? 'info' : 'purple'" />
              </td>
              <td class="mono">{{ m.nodeCount }}</td>
              <td class="muted">{{ m.organization || '—' }}</td>
              <td>
                <button
                  v-if="!m.builtIn && m.id"
                  class="btn btn-danger btn-sm"
                  type="button"
                  @click="removeModule(m)"
                >
                  <Trash2 :size="12" />
                  <span>Delete</span>
                </button>
                <span v-else class="muted" style="font-size: 11.5px">Embedded</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<style scoped>
.upload-zone {
  background: var(--bg-surface);
  border: 1px dashed var(--border-strong);
  border-radius: var(--radius-lg);
  padding: 24px 16px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  text-align: center;
  transition: border-color 0.15s, background 0.15s;
}

.upload-zone.active {
  border-color: var(--accent-cyan);
  background: var(--accent-cyan-soft);
}

.upload-icon {
  color: var(--accent-cyan);
}

.upload-title {
  font-weight: 600;
  color: var(--text-primary);
}

.search-box {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 260px;
}
</style>
