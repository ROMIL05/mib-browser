<script setup lang="ts">
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { Play, RefreshCw, Square, Trash2 } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { ManagedWebSocket } from '@/api/ws'
import { useAppStore } from '@/stores/app'
import BaseModal from '@/components/common/BaseModal.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { ReceivedTrap } from '@/types/api'

const appStore = useAppStore()
const traps = ref<ReceivedTrap[]>([])
const loading = ref(false)
const wsState = ref<'connecting' | 'open' | 'closed'>('closed')
const selectedTrap = ref<ReceivedTrap | null>(null)
const detailOpen = ref(false)
const livePaused = ref(false)

const filters = reactive({
  severity: '',
  sourceIp: '',
  trapOid: '',
  q: ''
})

let socket: ManagedWebSocket | null = null
const MAX_LIVE_ROWS = 200

function severityTone(sev?: string) {
  if (sev === 'CRITICAL') return 'danger'
  if (sev === 'WARNING') return 'warning'
  return 'info'
}

function fmtTime(iso?: string): string {
  if (!iso) return '—'
  const d = new Date(iso)
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleString()
}

async function loadTraps(): Promise<void> {
  loading.value = true
  try {
    const res = await api.listTraps({
      severity: filters.severity || undefined,
      sourceIp: filters.sourceIp || undefined,
      trapOid: filters.trapOid || undefined,
      q: filters.q || undefined,
      limit: 100,
      offset: 0
    })
    traps.value = res.traps || []
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  } finally {
    loading.value = false
  }
}

function syncWsFilter(): void {
  socket?.send({
    action: 'FILTER',
    severity: filters.severity || '',
    sourceIp: filters.sourceIp || '',
    trapOid: filters.trapOid || ''
  })
}

function applyFilters(): void {
  loadTraps()
  syncWsFilter()
}

function connectWs(): void {
  socket?.close()
  socket = new ManagedWebSocket({
    path: '/ws/traps',
    onStateChange: (s) => {
      wsState.value = s
      if (s === 'open') syncWsFilter()
    },
    onMessage: (msg) => {
      if (livePaused.value) return
      if (msg.streamType === 'TRAP' && msg.id) {
        const incoming = msg as unknown as ReceivedTrap
        if (filters.q.trim()) {
          const needle = filters.q.trim().toLowerCase()
          const hit =
            (incoming.trapName || '').toLowerCase().includes(needle) ||
            (incoming.trapOid || '').toLowerCase().includes(needle) ||
            (incoming.deviceName || '').toLowerCase().includes(needle) ||
            (incoming.sourceIp || '').toLowerCase().includes(needle)
          if (!hit) return
        }
        traps.value.unshift(incoming)
        if (traps.value.length > MAX_LIVE_ROWS) traps.value.pop()
        if (appStore.trapStatus) {
          appStore.trapStatus.receivedCount += 1
          appStore.trapStatus.lastTrapAt = incoming.receivedAt
        }
      }
    }
  })
  socket.connect()
}

async function startListener(): Promise<void> {
  try {
    appStore.trapStatus = await api.startTrapListener()
    appStore.notify('Trap Listener started', 'success')
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function stopListener(): Promise<void> {
  try {
    appStore.trapStatus = await api.stopTrapListener()
    appStore.notify('Trap Listener stopped', 'info')
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function toggleRegisteredOnly(evt: Event): Promise<void> {
  const checked = (evt.target as HTMLInputElement).checked
  try {
    appStore.trapStatus = await api.updateTrapListenerConfig(checked)
    appStore.notify(`allowOnlyRegisteredDevices = ${checked}`, 'success')
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function clearAll(): Promise<void> {
  if (!window.confirm('Delete all persisted received traps from PostgreSQL?')) return
  try {
    const res = await api.clearTraps()
    traps.value = []
    appStore.notify(`Cleared ${res.deletedCount} traps`, 'info')
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function openDetail(t: ReceivedTrap): Promise<void> {
  selectedTrap.value = t
  detailOpen.value = true
  try {
    selectedTrap.value = await api.getTrap(t.id)
  } catch {
    // Keep live copy if not yet queryable
  }
}

onMounted(() => {
  appStore.refreshStatus()
  loadTraps()
  connectWs()
})

onBeforeUnmount(() => socket?.close())
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">SNMP Trap Viewer & Listener</h1>
        <p class="page-subtitle">Real-time /ws/traps feed with persistent Go LISTEN_TRAPS daemon controls</p>
      </div>
      <div class="header-actions">
        <StatusBadge
          :label="`WS: ${wsState.toUpperCase()}`"
          :tone="wsState === 'open' ? 'success' : wsState === 'connecting' ? 'warning' : 'neutral'"
        />
        <button class="btn" type="button" @click="livePaused = !livePaused">
          {{ livePaused ? 'Resume Live' : 'Pause Live' }}
        </button>
        <button class="btn btn-danger" type="button" @click="clearAll">
          <Trash2 :size="14" /> Clear All
        </button>
      </div>
    </div>

    <section class="card">
      <div class="card-body listener-bar">
        <div class="listener-stats">
          <StatusBadge
            :label="appStore.trapStatus?.running ? 'LISTENING' : 'STOPPED'"
            :tone="appStore.trapStatus?.running ? 'success' : 'warning'"
          />
          <span class="mono text-secondary">
            {{ appStore.trapStatus?.host ?? '0.0.0.0' }}:{{ appStore.trapStatus?.port ?? 10162 }}
          </span>
          <span v-if="appStore.trapStatus?.pid" class="mono muted">PID {{ appStore.trapStatus.pid }}</span>
          <span class="muted">
            Received: <strong class="mono">{{ appStore.trapStatus?.receivedCount ?? 0 }}</strong>
          </span>
          <span class="muted">
            Dropped (unregistered): <strong class="mono">{{ appStore.trapStatus?.droppedUnregisteredCount ?? 0 }}</strong>
          </span>
          <span class="muted">
            Forwarded: <strong class="mono">{{ appStore.trapStatus?.forwardedCount ?? 0 }}</strong>
          </span>
          <span class="muted">
            Restarts: <strong class="mono">{{ appStore.trapStatus?.restartCount ?? 0 }}</strong>
          </span>
        </div>

        <div class="row-actions" style="flex-wrap: wrap; gap: 12px">
          <label class="checkbox-row">
            <input
              type="checkbox"
              :checked="!!appStore.trapStatus?.allowOnlyRegisteredDevices"
              @change="toggleRegisteredOnly"
            />
            <span>Allow only registered devices</span>
          </label>
          <button
            v-if="!appStore.trapStatus?.running"
            class="btn btn-success btn-sm"
            type="button"
            @click="startListener"
          >
            <Play :size="12" /> Start
          </button>
          <button v-else class="btn btn-danger btn-sm" type="button" @click="stopListener">
            <Square :size="12" /> Stop
          </button>
        </div>
      </div>
    </section>

    <section class="card">
      <div class="card-body">
        <form class="form-grid" @submit.prevent="applyFilters">
          <div class="field">
            <label>Severity</label>
            <select v-model="filters.severity" class="select">
              <option value="">All</option>
              <option value="INFO">INFO</option>
              <option value="WARNING">WARNING</option>
              <option value="CRITICAL">CRITICAL</option>
            </select>
          </div>
          <div class="field">
            <label>Source IP</label>
            <input v-model="filters.sourceIp" class="input mono" placeholder="127.0.0.1" />
          </div>
          <div class="field">
            <label>Trap OID Prefix</label>
            <input v-model="filters.trapOid" class="input mono" placeholder="1.3.6.1.6.3.1.1.5" />
          </div>
          <div class="field">
            <label>Search</label>
            <input v-model="filters.q" class="input" placeholder="linkDown, Core-Switch..." />
          </div>
          <div class="field" style="justify-content: flex-end">
            <div class="row-actions">
              <button class="btn btn-primary" type="submit">Apply Filters</button>
              <button class="btn" type="button" :disabled="loading" @click="loadTraps">
                <RefreshCw :size="14" />
              </button>
            </div>
          </div>
        </form>
      </div>
    </section>

    <section class="card">
      <div v-if="traps.length === 0" class="card-body">
        <EmptyState
          title="No traps match your filters"
          description="Live traps arriving on UDP 10162 stream here automatically."
        />
      </div>
      <div v-else class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>Received At</th>
              <th>Severity</th>
              <th>Source / Device</th>
              <th>Version</th>
              <th>Trap</th>
              <th>Profile</th>
              <th>Forwarded</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="t in traps" :key="t.id" class="click-row" @click="openDetail(t)">
              <td class="mono muted">{{ fmtTime(t.receivedAt) }}</td>
              <td><StatusBadge :label="t.severity || 'INFO'" :tone="severityTone(t.severity)" /></td>
              <td class="mono">{{ t.deviceName ? `${t.deviceName} (${t.sourceIp})` : t.sourceIp }}</td>
              <td>
                <StatusBadge :label="t.isInform ? `${t.version} INFORM` : t.version" tone="purple" />
              </td>
              <td>
                <div class="mono">{{ t.trapName || '—' }}</div>
                <div class="mono muted" style="font-size: 11px">{{ t.trapOid || '—' }}</div>
              </td>
              <td class="muted">{{ t.matchedProfileName || '—' }}</td>
              <td class="mono">{{ t.forwardedCount ?? 0 }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <BaseModal :open="detailOpen" title="Trap Details" width="700px" @close="detailOpen = false">
      <div v-if="selectedTrap" class="detail-stack">
        <div class="row-actions" style="flex-wrap: wrap">
          <StatusBadge :label="selectedTrap.severity" :tone="severityTone(selectedTrap.severity)" />
          <StatusBadge :label="selectedTrap.isInform ? `${selectedTrap.version} INFORM` : selectedTrap.version" tone="purple" />
          <span class="mono muted">{{ selectedTrap.id }}</span>
        </div>
        <pre class="code-block">{{ JSON.stringify(selectedTrap, null, 2) }}</pre>
      </div>
    </BaseModal>
  </div>
</template>

<style scoped>
.listener-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
}

.listener-stats {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 12.5px;
}

.click-row {
  cursor: pointer;
}

.detail-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
</style>
