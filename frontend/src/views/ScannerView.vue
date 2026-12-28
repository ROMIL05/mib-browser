<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { Play, RefreshCw } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { useAppStore } from '@/stores/app'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { ScanJobDetail, ScanJobSummary, SnmpVersion } from '@/types/api'

type ScanMode = 'scan' | 'ping' | 'credentials'

const appStore = useAppStore()
const mode = ref<ScanMode>('scan')

const ipRange = ref('127.0.0.1')
const port = ref(161)
const version = ref<SnmpVersion>('v2c')
const community = ref('public')
const oidsText = ref('1.3.6.1.2.1.1.1.0, 1.3.6.1.2.1.1.5.0')
const communitiesText = ref('public, private, monitor')
const reachableOnly = ref(false)
const asyncMode = ref(false)

const running = ref(false)
const activeJob = ref<ScanJobDetail | null>(null)
const jobs = ref<ScanJobSummary[]>([])
const errorMsg = ref('')

async function loadJobs(): Promise<void> {
  try {
    const res = await api.listScanJobs()
    jobs.value = res.jobs || []
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function openJob(jobId: string): Promise<void> {
  try {
    activeJob.value = await api.getScanJob(jobId)
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function runScan(): Promise<void> {
  if (!ipRange.value.trim()) {
    appStore.notify('ipRange is required (IP, range, or CIDR)', 'error')
    return
  }
  errorMsg.value = ''
  running.value = true
  try {
    const common = {
      ipRange: ipRange.value.trim(),
      port: Number(port.value) || 161,
      version: version.value,
      async: asyncMode.value
    }

    let res: ScanJobDetail
    if (mode.value === 'scan') {
      const oids = oidsText.value
        .split(/[\n,]/)
        .map((s) => s.trim())
        .filter(Boolean)
      if (oids.length === 0) {
        appStore.notify('At least one OID is required for MIB Scanner', 'error')
        return
      }
      res = await api.scanRange({
        ...common,
        community: community.value,
        oids,
        reachableOnly: reachableOnly.value
      })
    } else if (mode.value === 'ping') {
      res = await api.pingRange({
        ...common,
        community: community.value,
        reachableOnly: reachableOnly.value
      })
    } else {
      const communities = communitiesText.value
        .split(/[\n,]/)
        .map((s) => s.trim())
        .filter(Boolean)
      if (communities.length === 0) {
        appStore.notify('Provide at least one community string', 'error')
        return
      }
      res = await api.checkCredentials({
        ...common,
        communities
      })
    }

    activeJob.value = res
    if (res.deduplicated) {
      appStore.notify('Joined active in-flight identical scan job', 'info')
    } else {
      appStore.notify(`Job ${res.jobId}: ${res.status}`, res.status === 'FAILED' ? 'error' : 'success')
    }
    await loadJobs()
  } catch (err) {
    errorMsg.value = (err as Error).message
  } finally {
    running.value = false
  }
}

onMounted(loadJobs)
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">Scanner & Discovery</h1>
        <p class="page-subtitle">
          MIB Scanner, SNMP Range Ping, and Credential Checker with backend dynamic concurrency planning
        </p>
      </div>
      <div class="tabs">
        <button type="button" class="tab-btn" :class="{ active: mode === 'scan' }" @click="mode = 'scan'">
          MIB Scanner
        </button>
        <button type="button" class="tab-btn" :class="{ active: mode === 'ping' }" @click="mode = 'ping'">
          Range Ping
        </button>
        <button
          type="button"
          class="tab-btn"
          :class="{ active: mode === 'credentials' }"
          @click="mode = 'credentials'"
        >
          Credential Checker
        </button>
      </div>
    </div>

    <section class="card">
      <div class="card-body form-stack">
        <div class="form-grid">
          <div class="field">
            <label>IP / CIDR / Range</label>
            <input v-model="ipRange" class="input mono" placeholder="192.168.1.0/24 or 127.0.0.1" />
          </div>
          <div class="field" style="max-width: 120px">
            <label>Port</label>
            <input v-model.number="port" type="number" class="input mono" min="1" max="65535" />
          </div>
          <div class="field" style="max-width: 130px">
            <label>Version</label>
            <select v-model="version" class="select">
              <option value="v1">v1</option>
              <option value="v2c">v2c</option>
            </select>
          </div>
          <div v-if="mode !== 'credentials'" class="field">
            <label>Community</label>
            <input v-model="community" type="password" class="input mono" />
          </div>
        </div>

        <div v-if="mode === 'scan'" class="field">
          <label>Selected OIDs / Symbols (comma or newline separated)</label>
          <input v-model="oidsText" class="input mono" placeholder="sysDescr.0, sysName.0" />
        </div>

        <div v-if="mode === 'credentials'" class="field">
          <label>Communities to Test (comma or newline separated)</label>
          <input v-model="communitiesText" class="input mono" placeholder="public, private, monitor" />
        </div>

        <div class="row-actions" style="gap: 18px; flex-wrap: wrap">
          <label v-if="mode !== 'credentials'" class="checkbox-row">
            <input v-model="reachableOnly" type="checkbox" />
            <span>Reachable hosts only</span>
          </label>
          <label class="checkbox-row">
            <input v-model="asyncMode" type="checkbox" />
            <span>Run asynchronously (HTTP 202)</span>
          </label>
          <button class="btn btn-primary" type="button" :disabled="running" @click="runScan">
            <Play :size="14" />
            <span>{{ running ? 'Running...' : 'Start Discovery' }}</span>
          </button>
        </div>
      </div>
    </section>

    <div v-if="errorMsg" class="error-banner">{{ errorMsg }}</div>

    <div class="split-2">
      <section class="card">
        <div class="card-header">
          <h2 class="card-title">Scan Jobs History ({{ jobs.length }})</h2>
          <button class="btn btn-ghost btn-sm" type="button" @click="loadJobs">
            <RefreshCw :size="13" />
          </button>
        </div>
        <div v-if="jobs.length === 0" class="card-body">
          <EmptyState title="No jobs recorded" description="Execute a scan to inspect job history and status." />
        </div>
        <div v-else class="table-wrap" style="max-height: 440px">
          <table class="table">
            <thead>
              <tr>
                <th>Type</th>
                <th>Range</th>
                <th>Status</th>
                <th>Duration</th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="j in jobs"
                :key="j.jobId"
                class="click-row"
                :class="{ active: activeJob?.jobId === j.jobId }"
                @click="openJob(j.jobId)"
              >
                <td><StatusBadge :label="j.type" tone="info" /></td>
                <td class="mono">{{ j.ipRange }}</td>
                <td>
                  <StatusBadge
                    :label="j.status"
                    :tone="j.status === 'COMPLETED' ? 'success' : j.status === 'FAILED' ? 'danger' : 'warning'"
                  />
                </td>
                <td class="mono muted">{{ j.summary?.durationMs ?? '—' }}ms</td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <section class="card">
        <div class="card-header">
          <h2 class="card-title">Job Output</h2>
          <div v-if="activeJob" class="row-actions">
            <StatusBadge
              :label="activeJob.status"
              :tone="activeJob.status === 'COMPLETED' ? 'success' : activeJob.status === 'FAILED' ? 'danger' : 'warning'"
            />
            <StatusBadge v-if="activeJob.deduplicated" label="DEDUPLICATED" tone="purple" />
          </div>
        </div>
        <div v-if="!activeJob" class="card-body">
          <EmptyState title="No job selected" description="Run a discovery job or click any row in history." />
        </div>
        <div v-else class="card-body" style="max-height: 440px; overflow-y: auto">
          <pre class="code-block">{{ JSON.stringify(activeJob, null, 2) }}</pre>
        </div>
      </section>
    </div>
  </div>
</template>

<style scoped>
.form-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.click-row {
  cursor: pointer;
}

.click-row.active {
  background: var(--accent-soft);
}
</style>
