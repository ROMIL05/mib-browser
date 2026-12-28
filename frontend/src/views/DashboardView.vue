<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Activity, Bell, FileCode2, Radar, RefreshCw, Server } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { useAppStore } from '@/stores/app'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { PollingSession, ReceivedTrap, ScanJobSummary } from '@/types/api'

const appStore = useAppStore()
const loading = ref(false)
const deviceCount = ref(0)
const mibCount = ref(0)
const sessions = ref<PollingSession[]>([])
const jobs = ref<ScanJobSummary[]>([])
const recentTraps = ref<ReceivedTrap[]>([])

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    await appStore.refreshStatus()
    const [connRes, mibRes, pollRes, jobRes, trapRes] = await Promise.allSettled([
      api.listConnections(),
      api.listMibModules(),
      api.listPollingSessions(),
      api.listScanJobs(),
      api.listTraps({ limit: 8, offset: 0 })
    ])
    if (connRes.status === 'fulfilled') deviceCount.value = connRes.value.total ?? connRes.value.profiles.length
    if (mibRes.status === 'fulfilled') mibCount.value = mibRes.value.count ?? mibRes.value.modules.length
    if (pollRes.status === 'fulfilled') sessions.value = pollRes.value.sessions || []
    if (jobRes.status === 'fulfilled') jobs.value = (jobRes.value.jobs || []).slice(0, 6)
    if (trapRes.status === 'fulfilled') recentTraps.value = trapRes.value.traps || []
  } finally {
    loading.value = false
  }
}

function severityTone(sev?: string) {
  if (sev === 'CRITICAL') return 'danger'
  if (sev === 'WARNING') return 'warning'
  return 'info'
}

function fmtTime(iso?: string | null): string {
  if (!iso) return '—'
  const d = new Date(iso)
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleTimeString()
}

onMounted(loadAll)
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">Operations Dashboard</h1>
        <p class="page-subtitle">Live status pulled directly from Vert.x backend APIs</p>
      </div>
      <div class="header-actions">
        <button class="btn" type="button" :disabled="loading" @click="loadAll">
          <RefreshCw :size="14" />
          <span>{{ loading ? 'Refreshing...' : 'Refresh' }}</span>
        </button>
      </div>
    </div>

    <div class="kpi-grid">
      <div class="kpi-card">
        <div class="kpi-top">
          <span>Saved Devices</span>
          <Server :size="15" />
        </div>
        <div class="kpi-value">{{ deviceCount }}</div>
        <div class="kpi-meta">Connection Manager profiles</div>
      </div>

      <div class="kpi-card">
        <div class="kpi-top">
          <span>MIB Modules</span>
          <FileCode2 :size="15" />
        </div>
        <div class="kpi-value">{{ mibCount }}</div>
        <div class="kpi-meta">Embedded + custom uploaded</div>
      </div>

      <div class="kpi-card">
        <div class="kpi-top">
          <span>Polling Sessions</span>
          <Activity :size="15" />
        </div>
        <div class="kpi-value">{{ sessions.length }}</div>
        <div class="kpi-meta">Active periodic graph streams</div>
      </div>

      <div class="kpi-card">
        <div class="kpi-top">
          <span>Traps Received</span>
          <Bell :size="15" />
        </div>
        <div class="kpi-value">{{ appStore.trapStatus?.receivedCount ?? 0 }}</div>
        <div class="kpi-meta">
          Dropped: {{ appStore.trapStatus?.droppedUnregisteredCount ?? 0 }} · Forwarded:
          {{ appStore.trapStatus?.forwardedCount ?? 0 }}
        </div>
      </div>

      <div class="kpi-card">
        <div class="kpi-top">
          <span>Scan Jobs</span>
          <Radar :size="15" />
        </div>
        <div class="kpi-value">{{ jobs.length }}</div>
        <div class="kpi-meta">Recent discovery executions</div>
      </div>
    </div>

    <div class="split-2">
      <section class="card">
        <div class="card-header">
          <h2 class="card-title"><Bell :size="15" /> Recent Traps</h2>
          <router-link to="/traps" class="btn btn-ghost btn-sm">View All</router-link>
        </div>
        <div v-if="recentTraps.length === 0" class="card-body">
          <EmptyState title="No traps received yet" description="Incoming SNMP traps and informs appear here." />
        </div>
        <div v-else class="table-wrap">
          <table class="table">
            <thead>
              <tr>
                <th>Time</th>
                <th>Severity</th>
                <th>Source</th>
                <th>Trap</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="t in recentTraps" :key="t.id">
                <td class="mono muted">{{ fmtTime(t.receivedAt) }}</td>
                <td><StatusBadge :label="t.severity || 'INFO'" :tone="severityTone(t.severity)" /></td>
                <td class="mono">{{ t.deviceName ? `${t.deviceName} (${t.sourceIp})` : t.sourceIp }}</td>
                <td class="mono">{{ t.trapName || t.trapOid || '—' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="card">
        <div class="card-header">
          <h2 class="card-title"><Radar :size="15" /> Recent Discovery Jobs</h2>
          <router-link to="/scanner" class="btn btn-ghost btn-sm">Open Scanner</router-link>
        </div>
        <div v-if="jobs.length === 0" class="card-body">
          <EmptyState title="No scan jobs yet" description="Run a MIB scan, range ping, or credential check." />
        </div>
        <div v-else class="table-wrap">
          <table class="table">
            <thead>
              <tr>
                <th>Type</th>
                <th>IP Range</th>
                <th>Status</th>
                <th>Duration</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="j in jobs" :key="j.jobId">
                <td><StatusBadge :label="j.type" tone="info" /></td>
                <td class="mono">{{ j.ipRange }}</td>
                <td>
                  <StatusBadge
                    :label="j.status"
                    :tone="j.status === 'COMPLETED' ? 'success' : j.status === 'FAILED' ? 'danger' : 'warning'"
                  />
                </td>
                <td class="mono muted">{{ j.summary?.durationMs ?? '—' }} ms</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </div>

    <section class="card">
      <div class="card-header">
        <h2 class="card-title"><Activity :size="15" /> Active Polling Sessions</h2>
        <router-link to="/graphing" class="btn btn-ghost btn-sm">Open Live Graphing</router-link>
      </div>
      <div v-if="sessions.length === 0" class="card-body">
        <EmptyState title="No active polling sessions" description="Start a periodic graph stream (min 5s interval)." />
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
            </tr>
          </thead>
          <tbody>
            <tr v-for="s in sessions" :key="s.sessionId">
              <td class="mono muted">{{ s.sessionId }}</td>
              <td class="mono">{{ s.targetHost }}:{{ s.targetPort }}</td>
              <td class="mono">{{ s.oids.join(', ') }}</td>
              <td class="mono">{{ (s.pollIntervalMs / 1000).toFixed(0) }}s</td>
              <td>{{ s.subscriberCount }}</td>
              <td>{{ s.bufferedSamples ?? s.samples?.length ?? 0 }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>
