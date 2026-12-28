<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Activity, ChevronDown, ChevronRight, Search, Table2, Terminal } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { useAppStore } from '@/stores/app'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { MibLookupResult, MibNode } from '@/types/api'

interface TreeRow {
  node: MibNode
  depth: number
}

const router = useRouter()
const appStore = useAppStore()

const rootNodes = ref<MibNode[]>([])
const childrenMap = reactive<Record<string, MibNode[]>>({})
const expanded = reactive<Record<string, boolean>>({})
const loadingOid = reactive<Record<string, boolean>>({})

const selected = ref<MibNode | null>(null)
const lookupInput = ref('')
const lookupResult = ref<MibLookupResult | null>(null)
const searchQuery = ref('')
const searchResults = ref<MibNode[]>([])
const searching = ref(false)

function flattenedRows(): TreeRow[] {
  const out: TreeRow[] = []
  const visit = (nodes: MibNode[], depth: number) => {
    for (const n of nodes) {
      out.push({ node: n, depth })
      if (expanded[n.oid] && childrenMap[n.oid]) {
        visit(childrenMap[n.oid], depth + 1)
      }
    }
  }
  visit(rootNodes.value, 0)
  return out
}

async function loadRoot(): Promise<void> {
  try {
    const res = await api.getMibTree('')
    rootNodes.value = res.nodes || []
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function toggleNode(node: MibNode): Promise<void> {
  selected.value = node
  lookupResult.value = null
  if (expanded[node.oid]) {
    expanded[node.oid] = false
    return
  }
  if (!childrenMap[node.oid]) {
    loadingOid[node.oid] = true
    try {
      const res = await api.getMibTree(node.oid)
      childrenMap[node.oid] = res.nodes || []
    } catch (err) {
      appStore.notify((err as Error).message, 'error')
    } finally {
      loadingOid[node.oid] = false
    }
  }
  expanded[node.oid] = true
}

async function runSearch(): Promise<void> {
  const q = searchQuery.value.trim()
  if (!q) {
    searchResults.value = []
    return
  }
  searching.value = true
  try {
    const res = await api.searchMib(q, 50)
    searchResults.value = res.nodes || []
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  } finally {
    searching.value = false
  }
}

async function runLookup(): Promise<void> {
  const q = lookupInput.value.trim()
  if (!q) return
  try {
    const res = await api.lookupMib(q)
    lookupResult.value = res
    selected.value = res.node
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

function isScalar(node: MibNode): boolean {
  return (node.kind || '').toLowerCase() === 'scalar'
}

function getInstanceOid(node: MibNode): string {
  const base = lookupResult.value?.requestedOid || node.oid
  if (isScalar(node) && !lookupResult.value?.suffix && !base.endsWith('.0')) {
    return `${base}.0`
  }
  return base
}

function sendToOps(mode: 'get' | 'walk'): void {
  if (!selected.value) return
  const oid = mode === 'get' ? getInstanceOid(selected.value) : selected.value.oid
  router.push({ path: '/operations', query: { mode, oid } })
}

function sendToTable(): void {
  if (!selected.value) return
  router.push({ path: '/tables', query: { oid: selected.value.oid } })
}

function sendToGraph(): void {
  if (!selected.value) return
  router.push({ path: '/graphing', query: { oid: getInstanceOid(selected.value) } })
}

onMounted(loadRoot)
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">MIB Explorer / OID Browser</h1>
        <p class="page-subtitle">Browse embedded and custom OID hierarchies, search symbols, and inspect definitions</p>
      </div>
      <div class="header-actions">
        <form class="lookup-form" @submit.prevent="runLookup">
          <input v-model="lookupInput" class="input mono" placeholder="Lookup OID or symbol (e.g. sysDescr)" />
          <button class="btn btn-primary" type="submit">Lookup</button>
        </form>
      </div>
    </div>

    <div class="explorer-grid">
      <section class="card tree-card">
        <div class="card-header">
          <form class="search-form" @submit.prevent="runSearch">
            <Search :size="14" class="muted" />
            <input v-model="searchQuery" class="input" placeholder="Search MIB symbols..." />
            <button class="btn btn-sm" type="submit" :disabled="searching">Go</button>
          </form>
        </div>

        <div v-if="searchResults.length > 0" class="search-panel">
          <div class="panel-sub">
            <span>Search Results ({{ searchResults.length }})</span>
            <button class="btn btn-ghost btn-sm" type="button" @click="searchResults = []">Clear</button>
          </div>
          <div
            v-for="n in searchResults"
            :key="n.oid"
            class="tree-row"
            :class="{ selected: selected?.oid === n.oid }"
            @click="selected = n"
          >
            <div class="node-name">{{ n.name }}</div>
            <div class="mono muted node-oid">{{ n.oid }}</div>
          </div>
        </div>

        <div v-else class="tree-scroll">
          <div
            v-for="row in flattenedRows()"
            :key="row.node.oid"
            class="tree-row"
            :class="{ selected: selected?.oid === row.node.oid }"
            :style="{ paddingLeft: `${12 + row.depth * 18}px` }"
            @click="toggleNode(row.node)"
          >
            <span class="caret">
              <ChevronDown v-if="expanded[row.node.oid]" :size="13" />
              <ChevronRight v-else-if="!row.node.children || row.node.children.length > 0" :size="13" />
            </span>
            <span class="node-name">{{ row.node.name }}</span>
            <span class="mono muted node-oid">{{ loadingOid[row.node.oid] ? '...' : row.node.oid }}</span>
          </div>
        </div>
      </section>

      <section class="card">
        <div class="card-header">
          <h2 class="card-title">Node Inspector</h2>
          <div v-if="selected" class="row-actions">
            <button class="btn btn-sm" type="button" @click="sendToOps('get')">
              <Terminal :size="12" /> GET
            </button>
            <button class="btn btn-sm" type="button" @click="sendToOps('walk')">
              <Terminal :size="12" /> WALK
            </button>
            <button class="btn btn-sm" type="button" @click="sendToTable">
              <Table2 :size="12" /> Table
            </button>
            <button class="btn btn-primary btn-sm" type="button" @click="sendToGraph">
              <Activity :size="12" /> Graph
            </button>
          </div>
        </div>

        <div v-if="!selected" class="card-body">
          <EmptyState title="Select an OID node" description="Click any node in the tree or run a symbol lookup." />
        </div>
        <div v-else class="card-body detail-stack">
          <div class="detail-head">
            <div class="detail-name">{{ lookupResult?.fullName || selected.name }}</div>
            <div class="mono accent-oid">{{ lookupResult?.requestedOid || selected.oid }}</div>
          </div>

          <div class="meta-grid">
            <div class="meta-item">
              <span class="meta-k">Module</span>
              <span class="meta-v">{{ selected.module || '—' }}</span>
            </div>
            <div class="meta-item">
              <span class="meta-k">Kind</span>
              <StatusBadge :label="selected.kind || 'NODE'" tone="info" />
            </div>
            <div class="meta-item">
              <span class="meta-k">Syntax</span>
              <span class="mono meta-v">{{ selected.syntax || '—' }}</span>
            </div>
            <div v-if="selected.units" class="meta-item">
              <span class="meta-k">Units</span>
              <span class="meta-v">{{ selected.units }}</span>
            </div>
            <div v-if="selected.hint" class="meta-item">
              <span class="meta-k">Display Hint</span>
              <span class="mono meta-v">{{ selected.hint }}</span>
            </div>
            <div class="meta-item">
              <span class="meta-k">Access</span>
              <span class="meta-v">{{ selected.access || '—' }}</span>
            </div>
            <div class="meta-item">
              <span class="meta-k">Status</span>
              <span class="meta-v">{{ selected.status || '—' }}</span>
            </div>
            <div class="meta-item">
              <span class="meta-k">Parent OID</span>
              <span class="mono meta-v">{{ selected.parentOid || '—' }}</span>
            </div>
          </div>

          <div v-if="selected.description" class="desc-box">
            <div class="meta-k">Description</div>
            <p class="desc-text">{{ selected.description }}</p>
          </div>

          <div v-if="selected.enums && Object.keys(selected.enums).length > 0">
            <div class="meta-k" style="margin-bottom: 6px">Enum Values</div>
            <pre class="code-block">{{ JSON.stringify(selected.enums, null, 2) }}</pre>
          </div>

          <div v-if="selected.indexes && selected.indexes.length > 0">
            <div class="meta-k" style="margin-bottom: 6px">Table Indexes</div>
            <div class="mono">{{ selected.indexes.join(', ') }}</div>
          </div>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.lookup-form {
  display: flex;
  gap: 8px;
  min-width: 340px;
}

.explorer-grid {
  display: grid;
  grid-template-columns: minmax(320px, 430px) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

@media (max-width: 980px) {
  .explorer-grid {
    grid-template-columns: 1fr;
  }
}

.tree-card {
  display: flex;
  flex-direction: column;
  max-height: calc(100vh - 170px);
}

.search-form {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
}

.tree-scroll,
.search-panel {
  overflow-y: auto;
  padding: 6px 0;
  max-height: calc(100vh - 230px);
}

.panel-sub {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 4px 12px 8px;
  font-size: 11px;
  font-weight: 600;
  color: var(--text-muted);
  border-bottom: 1px solid var(--border-subtle);
}

.tree-row {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 12px;
  cursor: pointer;
  border-left: 2px solid transparent;
}

.tree-row:hover {
  background: rgba(255, 255, 255, 0.05);
}

.tree-row.selected {
  background: var(--accent-soft);
  border-left-color: var(--accent-cyan);
}

.caret {
  width: 14px;
  display: inline-flex;
  color: var(--text-muted);
  flex-shrink: 0;
}

.node-name {
  font-weight: 500;
  color: var(--text-primary);
  white-space: nowrap;
}

.node-oid {
  font-size: 11px;
  margin-left: auto;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.detail-stack {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.detail-name {
  font-size: 18px;
  font-weight: 700;
}

.accent-oid {
  color: var(--accent-cyan);
  margin-top: 2px;
}

.meta-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 12px;
}

.meta-item {
  background: var(--bg-input);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-md);
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.meta-k {
  font-size: 10.5px;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.05em;
  color: var(--text-muted);
}

.meta-v {
  color: var(--text-primary);
  word-break: break-word;
}

.desc-text {
  margin: 6px 0 0;
  color: var(--text-secondary);
  white-space: pre-wrap;
}
</style>
