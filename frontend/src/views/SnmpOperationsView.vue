<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { Play } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { useAppStore } from '@/stores/app'
import TargetSelector, { type TargetSelection } from '@/components/common/TargetSelector.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { EngineEnvelope, SnmpMetric, SnmpQueryRequest } from '@/types/api'

type OpMode = 'get' | 'getnext' | 'getbulk' | 'walk' | 'set' | 'ping'

const route = useRoute()
const appStore = useAppStore()

const mode = ref<OpMode>('get')
const target = ref<TargetSelection>({
  mode: 'profile',
  profileId: '',
  target: { host: '127.0.0.1', port: 161, version: 'v2c', community: 'public' }
})

const oidsText = ref('1.3.6.1.2.1.1.1.0\n1.3.6.1.2.1.1.3.0')
const nonRepeaters = ref(0)
const maxRepetitions = ref(10)
const setOid = ref('')
const setType = ref('OctetString')
const setValue = ref('')

const running = ref(false)
const response = ref<EngineEnvelope<{ results?: SnmpMetric[] }> | null>(null)
const errorMsg = ref('')

const EXCEPTION_TYPES = new Set(['NoSuchInstance', 'NoSuchObject', 'EndOfMibView'])

const missingScalarSuffixOids = computed(() => {
  if (mode.value !== 'get' || !response.value?.data?.results) return []
  return response.value.data.results
    .filter((r) => r.type === 'NoSuchInstance' && !r.oid.endsWith('.0'))
    .map((r) => r.oid)
})

function typeTone(t: string): 'warning' | 'neutral' {
  return EXCEPTION_TYPES.has(t) ? 'warning' : 'neutral'
}

function retryWithZeroSuffix(): void {
  const fixed = (response.value?.data?.results || []).map((r) =>
    r.type === 'NoSuchInstance' && !r.oid.endsWith('.0') ? `${r.oid}.0` : r.oid
  )
  if (fixed.length > 0) {
    oidsText.value = fixed.join('\n')
    execute()
  }
}

onMounted(() => {
  const qMode = String(route.query.mode || '').toLowerCase()
  if (['get', 'getnext', 'getbulk', 'walk', 'set', 'ping'].includes(qMode)) {
    mode.value = qMode as OpMode
  }
  if (route.query.oid) {
    oidsText.value = String(route.query.oid)
    setOid.value = String(route.query.oid)
  }
})

function buildBaseRequest(): SnmpQueryRequest {
  if (target.value.mode === 'profile') {
    return { profileId: target.value.profileId }
  }
  return { target: { ...target.value.target } }
}

async function execute(): Promise<void> {
  errorMsg.value = ''
  response.value = null
  const req = buildBaseRequest()
  if (target.value.mode === 'profile' && !req.profileId) {
    appStore.notify('Select a saved device profile or switch to Ad-hoc Target', 'error')
    return
  }

  const oids = oidsText.value
    .split(/[\n,]/)
    .map((s) => s.trim())
    .filter(Boolean)

  running.value = true
  try {
    switch (mode.value) {
      case 'get':
        req.oids = oids
        response.value = await api.snmpGet(req)
        break
      case 'getnext':
        req.oids = oids
        response.value = await api.snmpGetNext(req)
        break
      case 'getbulk':
        req.oids = oids
        req.nonRepeaters = Number(nonRepeaters.value)
        req.maxRepetitions = Number(maxRepetitions.value)
        response.value = await api.snmpGetBulk(req)
        break
      case 'walk':
        req.oids = oids
        response.value = await api.snmpWalk(req)
        break
      case 'set':
        if (!setOid.value.trim()) {
          appStore.notify('OID is required for SNMP SET', 'error')
          return
        }
        req.setVariables = [
          {
            oid: setOid.value.trim(),
            type: setType.value,
            value: setType.value === 'Integer' ? Number(setValue.value) : setValue.value
          }
        ]
        response.value = await api.snmpSet(req)
        break
      case 'ping':
        response.value = await api.snmpPing(req)
        break
    }
  } catch (err) {
    errorMsg.value = (err as Error).message
  } finally {
    running.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">SNMP Operations</h1>
        <p class="page-subtitle">Execute GET, GETNEXT, GETBULK, WALK, SET, and single-target SNMP PING</p>
      </div>
      <div class="tabs">
        <button
          v-for="m in (['get', 'getnext', 'getbulk', 'walk', 'set', 'ping'] as OpMode[])"
          :key="m"
          type="button"
          class="tab-btn"
          :class="{ active: mode === m }"
          @click="mode = m"
        >
          {{ m.toUpperCase() }}
        </button>
      </div>
    </div>

    <section class="card">
      <div class="card-body op-form">
        <TargetSelector v-model="target" />

        <div v-if="mode !== 'ping' && mode !== 'set'" class="field">
          <label>OIDs (one per line or comma-separated)</label>
          <textarea v-model="oidsText" class="textarea mono" placeholder="1.3.6.1.2.1.1.1.0"></textarea>
        </div>

        <div v-if="mode === 'getbulk'" class="form-grid" style="max-width: 420px">
          <div class="field">
            <label>Non-Repeaters</label>
            <input v-model.number="nonRepeaters" type="number" class="input mono" min="0" />
          </div>
          <div class="field">
            <label>Max Repetitions</label>
            <input v-model.number="maxRepetitions" type="number" class="input mono" min="1" max="100" />
          </div>
        </div>

        <div v-if="mode === 'set'" class="form-grid">
          <div class="field">
            <label>OID</label>
            <input v-model="setOid" class="input mono" placeholder="1.3.6.1.2.1.1.4.0" />
          </div>
          <div class="field">
            <label>ASN.1 Type</label>
            <select v-model="setType" class="select">
              <option value="OctetString">OctetString</option>
              <option value="Integer">Integer</option>
              <option value="ObjectIdentifier">ObjectIdentifier</option>
              <option value="IPAddress">IPAddress</option>
            </select>
          </div>
          <div class="field">
            <label>Value</label>
            <input v-model="setValue" class="input mono" placeholder="New value" />
          </div>
        </div>

        <div class="row-actions">
          <button class="btn btn-primary" type="button" :disabled="running" @click="execute">
            <Play :size="14" />
            <span>{{ running ? 'Executing...' : `Execute ${mode.toUpperCase()}` }}</span>
          </button>
        </div>
      </div>
    </section>

    <div v-if="errorMsg" class="error-banner">{{ errorMsg }}</div>

    <section class="card">
      <div class="card-header">
        <h2 class="card-title">Execution Output</h2>
        <div v-if="response" class="row-actions">
          <StatusBadge :label="response.status" :tone="response.status === 'SUCCESS' ? 'success' : 'danger'" />
          <span class="mono muted">{{ response.executionTimeMs }} ms</span>
        </div>
      </div>

      <div v-if="!response" class="card-body">
        <EmptyState title="No output yet" description="Choose a target, enter OIDs, and execute an operation." />
      </div>
      <div v-else-if="response.data?.results && response.data.results.length > 0">
        <div v-if="missingScalarSuffixOids.length > 0" class="hint-banner">
          <span>
            SNMP returned <strong>NoSuchInstance</strong>. Scalar OIDs require the <code>.0</code> instance suffix
            (e.g. <code>1.3.6.1.2.1.1.1.0</code>), or use <strong>GETNEXT / WALK</strong>.
          </span>
          <button class="btn btn-primary btn-sm" type="button" :disabled="running" @click="retryWithZeroSuffix">
            Retry with .0
          </button>
        </div>
        <div class="table-wrap">
          <table class="table">
            <thead>
              <tr>
                <th>OID</th>
                <th>Name</th>
                <th>Type</th>
                <th>Value</th>
                <th>Formatted</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(r, idx) in response.data.results" :key="`${r.oid}-${idx}`">
                <td class="mono">{{ r.oid }}</td>
                <td class="mono accent">{{ r.name || '—' }}</td>
                <td><StatusBadge :label="r.type" :tone="typeTone(r.type)" /></td>
                <td class="mono">{{ r.value !== undefined && r.value !== null && r.value !== '' ? r.value : '—' }}</td>
                <td class="text-secondary">{{ r.formattedValue || '—' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
      <div v-else class="card-body">
        <pre class="code-block">{{ JSON.stringify(response, null, 2) }}</pre>
      </div>
    </section>
  </div>
</template>

<style scoped>
.op-form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.accent {
  color: var(--accent-cyan);
}

.hint-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 10px 14px;
  background: var(--warning-soft);
  border-bottom: 1px solid rgba(245, 158, 11, 0.3);
  color: #fcd34d;
  font-size: 12.5px;
}

.hint-banner code {
  font-family: var(--font-mono);
  color: #fef3c7;
}
</style>
