<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  Activity,
  ChevronDown,
  ChevronRight,
  ChevronsDown,
  ChevronsUp,
  Search,
  Table2,
  Terminal
} from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { useAppStore } from '@/stores/app'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { MibLookupResult, MibNode } from '@/types/api'

interface TreeRow {
  node: MibNode
  depth: number
}

type KindFilter = 'all' | 'scalar' | 'table' | 'column' | 'notification'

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
const expanding = ref(false)
const kindFilter = ref<KindFilter>('all')

const treeContainer = ref<HTMLDivElement | null>(null)
const pendingSuffix = ref('')

const KIND_CHIPS: Array<{ value: KindFilter; label: string }> = [
  { value: 'all', label: 'All' },
  { value: 'scalar', label: 'Scalars' },
  { value: 'table', label: 'Tables' },
  { value: 'column', label: 'Columns' },
  { value: 'notification', label: 'Traps' }
]

const filteredSearchResults = computed(() => {
  if (kindFilter.value === 'all') return searchResults.value
  return searchResults.value.filter((n) => (n.kind || '').toLowerCase() === kindFilter.value)
})

function kindTag(kind?: string): string {
  switch ((kind || '').toLowerCase()) {
    case 'scalar':
      return 'S'
    case 'table':
      return 'T'
    case 'row':
      return 'R'
    case 'column':
      return 'C'
    case 'notification':
      return 'N'
    default:
      return ''
  }
}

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

/**
 * Splits user input such as "ifInOctets.1" or "sysDescr.0" into base symbol and numeric suffix.
 * Keeps pure numeric OIDs (e.g. ".1.3.6.1.2.1.2.2.1.10.1") intact with leading dot stripped.
 */
function parseQueryInput(raw: string): { base: string; suffix: string; isNumeric: boolean } {
  const clean = raw.trim().replace(/^\.+/, '')
  const isNumeric = /^\d+(?:\.\d+)*$/.test(clean)
  if (isNumeric) {
    return { base: clean, suffix: '', isNumeric: true }
  }
  const dot = clean.indexOf('.')
  if (dot > 0) {
    const candidateSuffix = clean.slice(dot + 1)
    if (/^\d+(?:\.\d+)*$/.test(candidateSuffix)) {
      return { base: clean.slice(0, dot), suffix: candidateSuffix, isNumeric: false }
    }
  }
  return { base: clean, suffix: '', isNumeric: false }
}

async function ensureChildren(oid: string): Promise<MibNode[]> {
  if (childrenMap[oid]) return childrenMap[oid]
  loadingOid[oid] = true
  try {
    const res = await api.getMibTree(oid)
    childrenMap[oid] = res.nodes || []
    return childrenMap[oid]
  } finally {
    loadingOid[oid] = false
  }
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
  pendingSuffix.value = ''
  if (expanded[node.oid]) {
    expanded[node.oid] = false
    return
  }
  try {
    await ensureChildren(node.oid)
    expanded[node.oid] = true
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

/**
 * Expands every ancestor OID along the path from root to targetOid, selects it, and scrolls into view.
 */
async function revealInTree(targetOid: string, matchedNode?: MibNode): Promise<void> {
  const clean = targetOid.replace(/^\.+/, '')
  if (!clean) return

  if (rootNodes.value.length === 0) {
    await loadRoot()
  }

  const parts = clean.split('.')
  const ancestors: string[] = []
  for (let i = 1; i < parts.length; i++) {
    ancestors.push(parts.slice(0, i).join('.'))
  }

  expanding.value = true
  try {
    for (const anc of ancestors) {
      await ensureChildren(anc)
      expanded[anc] = true
    }
    searchResults.value = []
    if (matchedNode) {
      selected.value = matchedNode
    }
    await nextTick()
    const el = treeContainer.value?.querySelector<HTMLElement>(`[data-oid="${CSS.escape(clean)}"]`)
    el?.scrollIntoView({ behavior: 'smooth', block: 'center' })
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  } finally {
    expanding.value = false
  }
}

async function expandSelectedSubtree(): Promise<void> {
  const root = selected.value
  if (!root) {
    appStore.notify('Select a tree node first to expand its subtree', 'info')
    return
  }
  expanding.value = true
  const MAX_EXPANDED = 40
  let count = 0
  try {
    const queue: Array<{ oid: string; depth: number }> = [{ oid: root.oid, depth: 0 }]
    while (queue.length > 0 && count < MAX_EXPANDED) {
      const current = queue.shift()!
      const kids = await ensureChildren(current.oid)
      if (kids.length > 0) {
        expanded[current.oid] = true
        count++
        if (current.depth < 1) {
          for (const k of kids) {
            if (!k.children || k.children.length > 0) {
              queue.push({ oid: k.oid, depth: current.depth + 1 })
            }
          }
        }
      }
    }
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  } finally {
    expanding.value = false
  }
}

function collapseAll(): void {
  for (const k of Object.keys(expanded)) {
    expanded[k] = false
  }
}

async function runSearch(): Promise<void> {
  const raw = searchQuery.value.trim()
  if (!raw) {
    searchResults.value = []
    pendingSuffix.value = ''
    return
  }

  const parsed = parseQueryInput(raw)
  searching.value = true
  try {
    // If input has an instance suffix (e.g. ifInOctets.1, sysDescr.0) or is a full numeric OID,
    // resolve directly and auto-expand the tree to that exact node.
    if (parsed.isNumeric || parsed.suffix) {
      try {
        const res = await api.lookupMib(parsed.base)
        const fullOid = parsed.suffix ? `${res.matchedOid}.${parsed.suffix}` : res.requestedOid
        const fullName = parsed.suffix ? `${res.fullName}.${parsed.suffix}` : res.fullName
        lookupResult.value = {
          requestedOid: fullOid,
          matchedOid: res.matchedOid,
          fullName,
          suffix: parsed.suffix || res.suffix,
          node: res.node
        }
        pendingSuffix.value = parsed.suffix || res.suffix || ''
        await revealInTree(res.node.oid, res.node)
        return
      } catch {
        // Fall back to substring search if exact lookup didn't match
      }
    }

    const res = await api.searchMib(parsed.base, 50)
    const nodes = res.nodes || []
    searchResults.value = nodes
    pendingSuffix.value = parsed.suffix

    // Exact single hit -> jump straight to the node inside the tree
    if (nodes.length === 1) {
      const only = nodes[0]
      lookupResult.value = parsed.suffix
        ? {
            requestedOid: `${only.oid}.${parsed.suffix}`,
            matchedOid: only.oid,
            fullName: `${only.name}.${parsed.suffix}`,
            suffix: parsed.suffix,
            node: only
          }
        : null
      await revealInTree(only.oid, only)
    } else if (nodes.length === 0) {
      appStore.notify(`No MIB symbols found for "${raw}"`, 'info')
    }
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  } finally {
    searching.value = false
  }
}

async function runLookup(): Promise<void> {
  const raw = lookupInput.value.trim()
  if (!raw) return
  const parsed = parseQueryInput(raw)
  try {
    const res = await api.lookupMib(parsed.base)
    const fullOid = parsed.suffix ? `${res.matchedOid}.${parsed.suffix}` : res.requestedOid
    const fullName = parsed.suffix ? `${res.fullName}.${parsed.suffix}` : res.fullName
    lookupResult.value = {
      requestedOid: fullOid,
      matchedOid: res.matchedOid,
      fullName,
      suffix: parsed.suffix || res.suffix,
      node: res.node
    }
    pendingSuffix.value = parsed.suffix || res.suffix || ''
    await revealInTree(res.node.oid, res.node)
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function selectSearchResult(node: MibNode): Promise<void> {
  lookupResult.value = pendingSuffix.value
    ? {
        requestedOid: `${node.oid}.${pendingSuffix.value}`,
        matchedOid: node.oid,
        fullName: `${node.name}.${pendingSuffix.value}`,
        suffix: pendingSuffix.value,
        node
      }
    : null
  await revealInTree(node.oid, node)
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
        <p class="page-subtitle">
          Search symbols with optional instance suffix (e.g. ifInOctets.1) to auto-expand the OID tree
        </p>
      </div>
      <div class="header-actions">
        <form class="lookup-form" @submit.prevent="runLookup">
          <input
            v-model="lookupInput"
            class="input mono"
            placeholder="Lookup OID or symbol (e.g. ifInOctets.1)"
          />
          <button class="btn btn-primary" type="submit" :disabled="expanding">Lookup</button>
        </form>
      </div>
    </div>

    <div class="explorer-grid">
      <section class="card tree-card">
        <div class="card-header tree-header">
          <form class="search-form" @submit.prevent="runSearch">
            <Search :size="14" class="muted" />
            <input
              v-model="searchQuery"
              class="input"
              placeholder="Search text or ifInOctets.1..."
            />
            <button class="btn btn-sm" type="submit" :disabled="searching || expanding">
              {{ searching ? '...' : 'Go' }}
            </button>
          </form>

          <div class="tree-tools">
            <div class="chip-row">
              <button
                v-for="chip in KIND_CHIPS"
                :key="chip.value"
                type="button"
                class="chip"
                :class="{ active: kindFilter === chip.value }"
                @click="kindFilter = chip.value"
              >
                {{ chip.label }}
              </button>
            </div>
            <div class="row-actions">
              <button
                class="btn btn-ghost btn-sm"
                type="button"
                title="Expand selected subtree (2 levels)"
                :disabled="!selected || expanding"
                @click="expandSelectedSubtree"
              >
                <ChevronsDown :size="13" />
              </button>
              <button
                class="btn btn-ghost btn-sm"
                type="button"
                title="Collapse all"
                @click="collapseAll"
              >
                <ChevronsUp :size="13" />
              </button>
            </div>
          </div>
        </div>

        <div v-if="searchResults.length > 0" class="search-panel">
          <div class="panel-sub">
            <span>
              Matches: {{ filteredSearchResults.length }}
              <template v-if="kindFilter !== 'all'"> ({{ kindFilter }})</template>
            </span>
            <button class="btn btn-ghost btn-sm" type="button" @click="searchResults = []">Back to Tree</button>
          </div>
          <div v-if="filteredSearchResults.length === 0" class="card-body">
            <EmptyState
              :title="`No ${kindFilter} nodes in search results`"
              description="Switch the kind filter back to All."
            />
          </div>
          <div
            v-for="n in filteredSearchResults"
            :key="n.oid"
            class="tree-row"
            :class="{ selected: selected?.oid === n.oid }"
            @click="selectSearchResult(n)"
          >
            <span v-if="kindTag(n.kind)" class="kind-dot" :class="`k-${(n.kind || '').toLowerCase()}`">
              {{ kindTag(n.kind) }}
            </span>
            <span class="node-name">{{ n.name }}</span>
            <span class="mono muted node-oid">{{ n.oid }}</span>
          </div>
        </div>

        <div v-else ref="treeContainer" class="tree-scroll">
          <div
            v-for="row in flattenedRows()"
            :key="row.node.oid"
            :data-oid="row.node.oid"
            class="tree-row"
            :class="{ selected: selected?.oid === row.node.oid }"
            :style="{ paddingLeft: `${12 + row.depth * 18}px` }"
            @click="toggleNode(row.node)"
          >
            <span class="caret">
              <ChevronDown v-if="expanded[row.node.oid]" :size="13" />
              <ChevronRight v-else-if="!row.node.children || row.node.children.length > 0" :size="13" />
            </span>
            <span v-if="kindTag(row.node.kind)" class="kind-dot" :class="`k-${(row.node.kind || '').toLowerCase()}`">
              {{ kindTag(row.node.kind) }}
            </span>
            <span class="node-name">{{ row.node.name }}</span>
            <span class="mono muted node-oid">{{ loadingOid[row.node.oid] ? '...' : row.node.oid }}</span>
          </div>
        </div>
      </section>

      <section class="card">
        <div class="card-header">
          <h2 class="card-title">Node Inspector</h2>
          <div v-if="selected" class="row-actions" style="flex-wrap: wrap">
            <button class="btn btn-sm" type="button" :disabled="expanding" @click="revealInTree(selected.oid, selected)">
              Show in Tree
            </button>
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
          <EmptyState
            title="Select an OID node"
            description="Click any node in the tree, search text, or lookup an instance OID like ifInOctets.1."
          />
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
  grid-template-columns: minmax(340px, 460px) minmax(0, 1fr);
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

.tree-header {
  flex-direction: column;
  align-items: stretch;
  gap: 8px;
}

.search-form {
  display: flex;
  align-items: center;
  gap: 6px;
  width: 100%;
}

.tree-tools {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
}

.chip-row {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}

.chip {
  padding: 2px 8px;
  border-radius: 999px;
  border: 1px solid var(--border-subtle);
  background: var(--bg-input);
  color: var(--text-muted);
  font-size: 11px;
  cursor: pointer;
  transition: background 0.14s, color 0.14s, border-color 0.14s;
}

.chip:hover {
  color: var(--text-primary);
  border-color: var(--border-strong);
}

.chip.active {
  background: var(--btn-primary);
  border-color: var(--accent);
  color: #fff;
}

.tree-scroll,
.search-panel {
  overflow-y: auto;
  padding: 6px 0;
  max-height: calc(100vh - 270px);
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
  border-left-color: var(--accent);
}

.caret {
  width: 14px;
  display: inline-flex;
  color: var(--text-muted);
  flex-shrink: 0;
}

.kind-dot {
  width: 16px;
  height: 16px;
  border-radius: 4px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 9.5px;
  font-weight: 700;
  flex-shrink: 0;
  background: rgba(138, 138, 146, 0.18);
  color: var(--text-secondary);
}

.kind-dot.k-scalar {
  background: rgba(241, 116, 99, 0.18);
  color: #f17463;
}

.kind-dot.k-table {
  background: rgba(245, 158, 11, 0.2);
  color: #fbbf24;
}

.kind-dot.k-column {
  background: rgba(196, 196, 201, 0.16);
  color: #e4e4e7;
}

.kind-dot.k-notification {
  background: rgba(179, 91, 79, 0.28);
  color: #f8a296;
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
  color: var(--accent);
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
