<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ArrowDown, ArrowUp, ChevronLeft, ChevronRight, Play } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { useAppStore } from '@/stores/app'
import TargetSelector, { type TargetSelection } from '@/components/common/TargetSelector.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { EngineEnvelope, TableData } from '@/types/api'

const route = useRoute()
const appStore = useAppStore()

const target = ref<TargetSelection>({
  mode: 'profile',
  profileId: '',
  target: { host: '127.0.0.1', port: 161, version: 'v2c', community: 'public' }
})

const tableOid = ref('1.3.6.1.2.1.2.2')
const search = ref('')
const filterText = ref('')
const sortBy = ref('')
const sortOrder = ref<'asc' | 'desc'>('asc')
const limit = ref(25)
const offset = ref(0)

const loading = ref(false)
const response = ref<EngineEnvelope<TableData> | null>(null)
const errorMsg = ref('')

const columns = computed(() => response.value?.data?.columns || [])
const rows = computed(() => response.value?.data?.rows || [])
const totalRows = computed(() => response.value?.data?.totalRows ?? 0)
const filteredRows = computed(() => response.value?.data?.filteredRows ?? 0)

function parseFilters(): Record<string, string> | undefined {
  const out: Record<string, string> = {}
  for (const part of filterText.value.split(',')) {
    const idx = part.indexOf('=')
    if (idx > 0) {
      const k = part.slice(0, idx).trim()
      const v = part.slice(idx + 1).trim()
      if (k && v) out[k] = v
    }
  }
  return Object.keys(out).length > 0 ? out : undefined
}

function cellValue(row: { cells?: Record<string, unknown>; [k: string]: unknown }, colName: string): string {
  const src = row.cells && typeof row.cells === 'object' ? row.cells : row
  const v = src[colName]
  if (v === undefined || v === null) return '—'
  if (typeof v === 'object' && 'formattedValue' in (v as Record<string, unknown>)) {
    return String((v as Record<string, unknown>).formattedValue ?? (v as Record<string, unknown>).value ?? '—')
  }
  if (typeof v === 'object' && 'value' in (v as Record<string, unknown>)) {
    return String((v as Record<string, unknown>).value ?? '—')
  }
  return String(v)
}

async function fetchTable(resetOffset = false): Promise<void> {
  if (resetOffset) offset.value = 0
  if (target.value.mode === 'profile' && !target.value.profileId) {
    appStore.notify('Select a saved device profile or switch to Ad-hoc Target', 'error')
    return
  }
  if (!tableOid.value.trim()) {
    appStore.notify('Table OID or symbol is required (e.g. ifTable or 1.3.6.1.2.1.2.2)', 'error')
    return
  }

  loading.value = true
  errorMsg.value = ''
  try {
    response.value = await api.snmpTable({
      ...(target.value.mode === 'profile'
        ? { profileId: target.value.profileId }
        : { target: { ...target.value.target } }),
      tableOid: tableOid.value.trim(),
      search: search.value.trim() || undefined,
      filters: parseFilters(),
      sortBy: sortBy.value || undefined,
      sortOrder: sortOrder.value,
      limit: Number(limit.value) || 25,
      offset: offset.value
    })
  } catch (err) {
    errorMsg.value = (err as Error).message
  } finally {
    loading.value = false
  }
}

function toggleSort(col: string): void {
  if (sortBy.value === col) {
    sortOrder.value = sortOrder.value === 'asc' ? 'desc' : 'asc'
  } else {
    sortBy.value = col
    sortOrder.value = 'asc'
  }
  fetchTable(true)
}

function prevPage(): void {
  offset.value = Math.max(0, offset.value - limit.value)
  fetchTable(false)
}

function nextPage(): void {
  if (offset.value + limit.value < filteredRows.value) {
    offset.value += limit.value
    fetchTable(false)
  }
}

onMounted(() => {
  if (route.query.oid) tableOid.value = String(route.query.oid)
})
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">SNMP Table Viewer</h1>
        <p class="page-subtitle">Structured 2D table rendering with server-side filters, search, sort, and pagination</p>
      </div>
    </div>

    <section class="card">
      <div class="card-body form-stack">
        <TargetSelector v-model="target" />

        <div class="form-grid">
          <div class="field">
            <label>Table OID / Symbol</label>
            <input v-model="tableOid" class="input mono" placeholder="1.3.6.1.2.1.2.2 or ifTable" />
          </div>
          <div class="field">
            <label>Search (All Columns)</label>
            <input v-model="search" class="input" placeholder="e.g. eth0 or up" />
          </div>
          <div class="field">
            <label>Column Filters (col=val, ...)</label>
            <input v-model="filterText" class="input mono" placeholder="ifOperStatus=up(1)" />
          </div>
          <div class="field" style="max-width: 140px">
            <label>Page Size</label>
            <select v-model.number="limit" class="select">
              <option :value="10">10</option>
              <option :value="25">25</option>
              <option :value="50">50</option>
              <option :value="100">100</option>
            </select>
          </div>
        </div>

        <div class="row-actions">
          <button class="btn btn-primary" type="button" :disabled="loading" @click="fetchTable(true)">
            <Play :size="14" />
            <span>{{ loading ? 'Loading...' : 'Fetch Table' }}</span>
          </button>
        </div>
      </div>
    </section>

    <div v-if="errorMsg" class="error-banner">{{ errorMsg }}</div>

    <section class="card">
      <div class="card-header">
        <h2 class="card-title">
          {{ response?.data?.tableName || 'Table Results' }}
          <span v-if="response?.data?.tableOid" class="mono muted" style="font-weight: 400">
            {{ response.data.tableOid }}
          </span>
        </h2>
        <div v-if="response" class="row-actions">
          <StatusBadge :label="response.status" :tone="response.status === 'SUCCESS' ? 'success' : 'danger'" />
          <span class="mono muted">
            {{ rows.length }} / {{ filteredRows }} filtered ({{ totalRows }} total) · {{ response.executionTimeMs }}ms
          </span>
        </div>
      </div>

      <div v-if="!response" class="card-body">
        <EmptyState title="No table loaded" description="Select a device and enter a table OID (e.g. ifTable)." />
      </div>
      <div v-else-if="rows.length === 0" class="card-body">
        <EmptyState title="No matching rows" description="Adjust search or column filters and fetch again." />
      </div>
      <div v-else class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>Index</th>
              <th v-for="col in columns" :key="col.oid" class="sortable" @click="toggleSort(col.name)">
                <span>{{ col.name }}</span>
                <ArrowUp v-if="sortBy === col.name && sortOrder === 'asc'" :size="12" class="sort-ic" />
                <ArrowDown v-if="sortBy === col.name && sortOrder === 'desc'" :size="12" class="sort-ic" />
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.index">
              <td class="mono muted">{{ row.index }}</td>
              <td v-for="col in columns" :key="col.oid" class="mono">
                {{ cellValue(row, col.name) }}
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div v-if="filteredRows > limit" class="pager">
        <button class="btn btn-sm" type="button" :disabled="offset === 0 || loading" @click="prevPage">
          <ChevronLeft :size="14" /> Prev
        </button>
        <span class="mono muted">
          Rows {{ offset + 1 }}–{{ Math.min(offset + limit, filteredRows) }} of {{ filteredRows }}
        </span>
        <button
          class="btn btn-sm"
          type="button"
          :disabled="offset + limit >= filteredRows || loading"
          @click="nextPage"
        >
          Next <ChevronRight :size="14" />
        </button>
      </div>
    </section>
  </div>
</template>

<style scoped>
.form-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.sortable {
  cursor: pointer;
  user-select: none;
}

.sortable:hover {
  color: var(--text-primary);
}

.sort-ic {
  vertical-align: middle;
  margin-left: 4px;
  color: var(--accent-cyan);
}

.pager {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 16px;
  border-top: 1px solid var(--border-subtle);
}
</style>
