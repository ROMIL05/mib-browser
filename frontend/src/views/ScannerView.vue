<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { AlertTriangle, Play, RefreshCw } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { useAppStore } from '@/stores/app'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { ScanJobDetail, ScanJobSummary, SnmpError, SnmpVersion } from '@/types/api'

type ScanMode = 'scan' | 'ping' | 'credentials'

const MAX_SCAN_HOSTS = 4096

const appStore = useAppStore()
const mode = ref<ScanMode>('scan')

const ipRange = ref('127.0.0.1')
const port = ref(161)
const version = ref<SnmpVersion>('v2c')
const community = ref('public')
const oidsText = ref('1.3.6.1.2.1.1.1.0, 1.3.6.1.2.1.1.5.0')
const communitiesText = ref('public, private, monitor')
const reachableOnly = ref(false)

const running = ref(false)
const activeJob = ref<ScanJobDetail | null>(null)
const jobs = ref<ScanJobSummary[]>([])
const errorMsg = ref('')

function isJobError(job: ScanJobDetail | ScanJobSummary | null): boolean {
  if (!job) return false
  const status = (job.status || '').toUpperCase()
  if (status === 'ERROR' || status === 'FAILED') return true
  if ('result' in job && job.result?.status === 'ERROR') return true
  return false
}

function statusTone(status?: string): 'success' | 'danger' | 'warning' {
  const s = (status || '').toUpperCase()
  if (s === 'COMPLETED' || s === 'SUCCESS') return 'success'
  if (s === 'FAILED' || s === 'ERROR') return 'danger'
  return 'warning'
}

function extractJobError(job: ScanJobDetail | null): SnmpError | null {
  if (!job) return null
  if (job.error) {
    if (typeof job.error === 'string') {
      return { code: 'SCAN_ERROR', message: job.error }
    }
    return job.error
  }
  if (job.result?.error) {
    return job.result.error
  }
  if (isJobError(job)) {
    return { code: 'SCAN_ERROR', message: 'Discovery job failed.' }
  }
  return null
}

function isHostLimitError(err: SnmpError | null): boolean {
  if (!err) return false
  const haystack = `${err.message} ${err.details || ''}`.toLowerCase()
  return (
    haystack.includes(String(MAX_SCAN_HOSTS)) ||
    haystack.includes('exceeds maximum') ||
    haystack.includes('max allowed')
  )
}

function formatErrorAlert(err: SnmpError): string {
  const base = err.message || 'Discovery job failed'
  if (isHostLimitError(err)) {
    return `${base}. Please narrow the IP range to ${MAX_SCAN_HOSTS} hosts or fewer (e.g. a /20 CIDR or smaller /24 subnets).`
  }
  return err.details ? `${base} — ${err.details}` : base
}

const activeJobError = computed(() => extractJobError(activeJob.value))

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
    const job = await api.getScanJob(jobId)
    activeJob.value = job
    const jobErr = extractJobError(job)
    errorMsg.value = jobErr ? formatErrorAlert(jobErr) : ''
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
      version: version.value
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
    if (isJobError(res)) {
      const jobErr = extractJobError(res)
      const friendly = jobErr ? formatErrorAlert(jobErr) : `Job ${res.jobId} failed`
      errorMsg.value = friendly
      appStore.notify(jobErr?.message || `Job ${res.jobId}: ${res.status}`, 'error')
    } else if (res.deduplicated) {
      appStore.notify('Joined active in-flight identical scan job', 'info')
    } else {
      appStore.notify(`Job ${res.jobId}: ${res.status}`, 'success')
    }
    await loadJobs()
  } catch (err) {
    const msg = (err as Error).message
    errorMsg.value = msg
    appStore.notify(msg, 'error')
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
            <span class="field-hint">Max {{ MAX_SCAN_HOSTS.toLocaleString() }} hosts per scan (e.g. /20 or smaller)</span>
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
          <button class="btn btn-primary" type="button" :disabled="running" @click="runScan">
            <Play :size="14" />
            <span>{{ running ? 'Running...' : 'Start Discovery' }}</span>
          </button>
        </div>
      </div>
    </section>

    <div v-if="errorMsg" class="error-banner alert-row" role="alert">
      <AlertTriangle :size="16" class="alert-icon" />
      <span>{{ errorMsg }}</span>
    </div>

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
                  <StatusBadge :label="j.status" :tone="statusTone(j.status)" />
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
            <StatusBadge :label="activeJob.status" :tone="statusTone(activeJob.status)" />
            <StatusBadge v-if="activeJob.deduplicated" label="DEDUPLICATED" tone="purple" />
          </div>
        </div>
        <div v-if="!activeJob" class="card-body">
          <EmptyState title="No job selected" description="Run a discovery job or click any row in history." />
        </div>
        <div v-else-if="activeJobError" class="card-body job-error-panel">
          <div class="job-error-box" role="alert">
            <div class="job-error-head">
              <AlertTriangle :size="16" class="alert-icon" />
              <strong>{{ isHostLimitError(activeJobError) ? 'IP Range Limit Exceeded' : 'Discovery Failed' }}</strong>
              <StatusBadge :label="activeJobError.code" tone="danger" />
            </div>
            <p class="job-error-message">{{ activeJobError.message }}</p>
            <p v-if="isHostLimitError(activeJobError)" class="job-error-hint">
              A single scan supports up to {{ MAX_SCAN_HOSTS.toLocaleString() }} IPv4 hosts. Narrow the range (for example,
              <code class="mono">/20</code> or multiple <code class="mono">/24</code> subnets) and run again.
            </p>
            <p v-else-if="activeJobError.details" class="job-error-hint">{{ activeJobError.details }}</p>
            <p class="job-error-meta mono">Job ID: {{ activeJob.jobId }}</p>
          </div>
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

.field-hint {
  font-size: 11px;
  color: var(--text-muted);
}

.alert-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
}

.alert-icon {
  flex-shrink: 0;
  margin-top: 1px;
  color: var(--danger);
}

.job-error-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.job-error-box {
  background: var(--danger-soft);
  border: 1px solid rgba(179, 91, 79, 0.55);
  border-radius: var(--radius-md);
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.job-error-head {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #f8a296;
  font-size: 13.5px;
  flex-wrap: wrap;
}

.job-error-message {
  margin: 0;
  color: var(--text-primary);
  font-size: 13px;
  line-height: 1.5;
}

.job-error-hint {
  margin: 0;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.5;
}

.job-error-meta {
  margin: 2px 0 0;
  color: var(--text-muted);
  font-size: 11px;
}

.click-row {
  cursor: pointer;
}

.click-row.active {
  background: var(--accent-soft);
}
</style>
