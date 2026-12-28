<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { Play, RefreshCw, Trash2 } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { ManagedWebSocket } from '@/api/ws'
import { useAppStore } from '@/stores/app'
import TargetSelector, { type TargetSelection } from '@/components/common/TargetSelector.vue'
import MetricChart, { type ChartSeries } from '@/components/common/MetricChart.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { MetricFrame, PollingSession } from '@/types/api'

const route = useRoute()
const appStore = useAppStore()

const target = ref<TargetSelection>({
  mode: 'profile',
  profileId: '',
  target: { host: '127.0.0.1', port: 161, version: 'v2c', community: 'public' }
})

const oidsText = ref('1.3.6.1.2.1.1.3.0')
const pollIntervalMs = ref(10000)
const metricMode = ref<'numericValue' | 'ratePerSec'>('numericValue')

const sessions = ref<PollingSession[]>([])
const activeSessionId = ref('')
const wsState = ref<'connecting' | 'open' | 'closed'>('closed')
const starting = ref(false)
const errorMsg = ref('')
const seriesMap = reactive<Record<string, { label: string; points: Array<[number, number]> }>>({})
const observedTypes = reactive<Record<string, string>>({})

let socket: ManagedWebSocket | null = null
const MAX_POINTS = 120

const observedTypeList = computed(() => Array.from(new Set(Object.values(observedTypes))))
const hasCounterTypes = computed(() =>
  observedTypeList.value.some((t) => t === 'Counter32' || t === 'Counter64')
)
const rateUnsupported = computed(
  () =>
    metricMode.value === 'ratePerSec' &&
    observedTypeList.value.length > 0 &&
    !hasCounterTypes.value
)

const isWaitingSamples = computed(
  () =>
    starting.value ||
    (Boolean(activeSessionId.value) && chartSeries.value.length === 0 && !rateUnsupported.value)
)

const chartSeries = computed<ChartSeries[]>(() =>
  Object.values(seriesMap).map((s) => ({
    name: s.label,
    data: s.points
  }))
)

function clearSeries(): void {
  for (const k of Object.keys(seriesMap)) {
    delete seriesMap[k]
  }
}

function clearObservedTypes(): void {
  for (const k of Object.keys(observedTypes)) {
    delete observedTypes[k]
  }
}

function ingestFrame(frame: MetricFrame): void {
  if (frame.streamType === 'ERROR') {
    appStore.notify(frame.error?.message || 'Polling tick error', 'error')
    return
  }
  if (frame.streamType !== 'METRIC' || !frame.oid) return
  if (frame.type) {
    observedTypes[frame.oid] = frame.type
  }

  const val = metricMode.value === 'ratePerSec' ? frame.ratePerSec : frame.numericValue
  if (val === undefined || val === null || Number.isNaN(Number(val))) return

  const key = frame.oid
  if (!seriesMap[key]) {
    seriesMap[key] = { label: frame.name || frame.oid, points: [] }
  }
  seriesMap[key].points.push([frame.timestamp, Number(val)])
  if (seriesMap[key].points.length > MAX_POINTS) {
    seriesMap[key].points.shift()
  }
}

function attachSession(sessionId: string, initialSamples?: MetricFrame[]): void {
  disconnectWs()
  clearSeries()
  clearObservedTypes()
  activeSessionId.value = sessionId
  metricMode.value = 'numericValue'

  // Plot initial validated probe samples immediately without waiting for WS handshake
  if (initialSamples && initialSamples.length > 0) {
    for (const s of initialSamples) {
      ingestFrame(s)
    }
  }

  socket = new ManagedWebSocket({
    path: `/ws/polling?sessionId=${encodeURIComponent(sessionId)}`,
    onStateChange: (s) => {
      wsState.value = s
    },
    onMessage: (msg) => {
      if (msg.type === 'HISTORY' && Array.isArray(msg.samples)) {
        // Avoid duplicating points already seeded from initialSamples
        if (chartSeries.value.length === 0) {
          for (const s of msg.samples) {
            ingestFrame(s as unknown as MetricFrame)
          }
        }
      } else if (msg.streamType === 'METRIC' || msg.streamType === 'ERROR') {
        ingestFrame(msg as unknown as MetricFrame)
      }
    }
  })
  socket.connect()
}

function disconnectWs(): void {
  socket?.close()
  socket = null
}

async function reloadMode(): Promise<void> {
  if (!activeSessionId.value) return
  clearSeries()
  try {
    const res = await api.getPollingSamples(activeSessionId.value)
    for (const s of res.samples || []) {
      ingestFrame(s)
    }
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function loadSessions(): Promise<void> {
  try {
    const res = await api.listPollingSessions()
    sessions.value = res.sessions || []
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function startSession(): Promise<void> {
  if (pollIntervalMs.value < 5000) {
    appStore.notify('Minimum polling interval is 5000ms (5s)', 'error')
    return
  }
  if (target.value.mode === 'profile' && !target.value.profileId) {
    appStore.notify('Select a saved device profile or switch to Ad-hoc Target', 'error')
    return
  }
  const oids = oidsText.value
    .split(/[\n,]/)
    .map((s) => s.trim())
    .filter(Boolean)
  if (oids.length === 0) {
    appStore.notify('Enter at least one OID to graph', 'error')
    return
  }

  starting.value = true
  errorMsg.value = ''
  try {
    const created = await api.createPollingSession({
      ...(target.value.mode === 'profile'
        ? { profileId: target.value.profileId }
        : { target: { ...target.value.target } }),
      oids,
      pollIntervalMs: Number(pollIntervalMs.value)
    })
    appStore.notify(`Polling session ready (${created.sessionId})`, 'success')
    await loadSessions()
    attachSession(created.sessionId, created.samples)
  } catch (err) {
    errorMsg.value = (err as Error).message
    appStore.notify(errorMsg.value, 'error', 5500)
  } finally {
    starting.value = false
  }
}

async function stopSession(id: string): Promise<void> {
  try {
    await api.deletePollingSession(id)
    if (activeSessionId.value === id) {
      disconnectWs()
      clearSeries()
      clearObservedTypes()
      activeSessionId.value = ''
    }
    appStore.notify('Polling session stopped', 'info')
    await loadSessions()
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

onMounted(() => {
  if (route.query.oid) oidsText.value = String(route.query.oid)
  loadSessions()
})

onBeforeUnmount(disconnectWs)
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">Live SNMP Graphing</h1>
        <p class="page-subtitle">
          Vert.x periodic SNMP_GET polling (min 5s interval, 120-sample ring buffer) streamed via /ws/polling
        </p>
      </div>
      <div class="header-actions">
        <StatusBadge
          :label="`WS: ${wsState.toUpperCase()}`"
          :tone="wsState === 'open' ? 'success' : wsState === 'connecting' ? 'warning' : 'neutral'"
        />
        <button class="btn" type="button" @click="loadSessions">
          <RefreshCw :size="14" /> Refresh Sessions
        </button>
      </div>
    </div>

    <section class="card">
      <div class="card-body form-stack">
        <TargetSelector v-model="target" />

        <div class="form-grid">
          <div class="field" style="grid-column: span 2">
            <label>Numeric OIDs / Symbols (comma or newline separated)</label>
            <input v-model="oidsText" class="input mono" placeholder="ifInOctets.1, ifOutOctets.1" />
          </div>
          <div class="field">
            <label>Poll Interval (ms, min 5000)</label>
            <input
              v-model.number="pollIntervalMs"
              type="number"
              class="input mono"
              min="5000"
              max="300000"
              step="1000"
            />
          </div>
        </div>

        <div class="row-actions">
          <button class="btn btn-primary" type="button" :disabled="starting" @click="startSession">
            <Play :size="14" />
            <span>{{ starting ? 'Validating & Starting...' : 'Start / Join Session' }}</span>
          </button>
        </div>
      </div>
    </section>

    <div v-if="errorMsg" class="error-banner">{{ errorMsg }}</div>

    <section class="card">
      <div class="card-header">
        <h2 class="card-title">
          Telemetry Chart
          <span v-if="activeSessionId" class="mono muted" style="font-weight: 400">{{ activeSessionId }}</span>
        </h2>
        <div class="tabs">
          <button
            type="button"
            class="tab-btn"
            :class="{ active: metricMode === 'numericValue' }"
            @click="
              metricMode = 'numericValue';
              reloadMode()
            "
          >
            Raw Value
          </button>
          <button
            type="button"
            class="tab-btn"
            :class="{ active: metricMode === 'ratePerSec' }"
            @click="
              metricMode = 'ratePerSec';
              reloadMode()
            "
          >
            Counter Rate / sec
          </button>
        </div>
      </div>
      <div class="card-body">
        <MetricChart
          v-if="chartSeries.length > 0"
          :series="chartSeries"
          :y-axis-label="metricMode === 'ratePerSec' ? 'units/s' : 'value'"
          height="340px"
        />
        <EmptyState
          v-else-if="rateUnsupported"
          :title="`Counter Rate / sec not available for ${observedTypeList.join(', ')}`"
          description="Delta rate/sec is only computed for monotonic Counter32 and Counter64 OIDs (e.g. ifInOctets.1)."
        >
          <button
            class="btn btn-primary btn-sm"
            type="button"
            @click="
              metricMode = 'numericValue';
              reloadMode()
            "
          >
            Switch to Raw Value
          </button>
        </EmptyState>
        <div v-else-if="isWaitingSamples" class="chart-loading">
          <div class="spinner"></div>
          <div class="loading-title">
            {{
              starting
                ? 'Validating OID & probing device...'
                : metricMode === 'ratePerSec'
                  ? 'Waiting for counter delta rate...'
                  : 'Waiting for first telemetry sample...'
            }}
          </div>
          <div class="muted">
            {{
              starting
                ? 'Executing initial SNMP GET before starting periodic session'
                : metricMode === 'ratePerSec'
                  ? 'Counter32/Counter64 rate requires at least 2 poll ticks (Integer/Gauge OIDs use Raw Value mode)'
                  : `Stream connected (${wsState}) — chart will render automatically when the first sample arrives`
            }}
          </div>
        </div>
        <EmptyState
          v-else
          title="No samples plotted yet"
          description="Start a new polling session or click Watch on an active session below."
        />
      </div>
    </section>

    <section class="card">
      <div class="card-header">
        <h2 class="card-title">Active Sessions ({{ sessions.length }})</h2>
      </div>
      <div v-if="sessions.length === 0" class="card-body">
        <EmptyState title="No active polling sessions" description="Create one above to start periodic telemetry." />
      </div>
      <div v-else class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>Session ID</th>
              <th>Target</th>
              <th>OIDs</th>
              <th>Interval</th>
              <th>Subscribers</th>
              <th>Samples</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="s in sessions" :key="s.sessionId">
              <td class="mono muted">{{ s.sessionId }}</td>
              <td class="mono">{{ s.targetHost }}:{{ s.targetPort }}</td>
              <td class="mono">{{ s.oids.join(', ') }}</td>
              <td class="mono">{{ (s.pollIntervalMs / 1000).toFixed(0) }}s</td>
              <td>{{ s.subscriberCount }}</td>
              <td class="mono">{{ s.bufferedSamples ?? 0 }}</td>
              <td>
                <div class="row-actions">
                  <button class="btn btn-sm" type="button" @click="attachSession(s.sessionId)">Watch</button>
                  <button class="btn btn-danger btn-sm" type="button" @click="stopSession(s.sessionId)">
                    <Trash2 :size="12" /> Stop
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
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

.chart-loading {
  height: 340px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  text-align: center;
}

.loading-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
}

.spinner {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  border: 2.5px solid var(--border-strong);
  border-top-color: var(--accent);
  animation: spin 0.8s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
