<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Pencil, Play, Plus, RefreshCw, Trash2 } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { useAppStore } from '@/stores/app'
import { useConnectionsStore } from '@/stores/connections'
import BaseModal from '@/components/common/BaseModal.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import type { DeviceProfile, EngineEnvelope, SnmpVersion } from '@/types/api'

const appStore = useAppStore()
const store = useConnectionsStore()

const modalOpen = ref(false)
const editingId = ref<number | null>(null)
const saving = ref(false)
const testingId = ref<number | 'adhoc' | null>(null)
const testResult = ref<EngineEnvelope | null>(null)
const testModalOpen = ref(false)

const form = reactive({
  name: '',
  host: '',
  port: 161,
  version: 'v2c' as SnmpVersion,
  community: '',
  timeoutMs: 3000,
  retries: 1,
  v3: {
    securityName: '',
    securityLevel: 'AuthPriv' as 'NoAuthNoPriv' | 'AuthNoPriv' | 'AuthPriv',
    authProtocol: 'SHA256' as 'MD5' | 'SHA' | 'SHA224' | 'SHA256' | 'SHA384' | 'SHA512',
    authPassword: '',
    privProtocol: 'AES' as 'DES' | 'AES' | 'AES192' | 'AES256',
    privPassword: '',
    contextName: '',
    engineId: ''
  }
})

function resetForm(): void {
  editingId.value = null
  form.name = ''
  form.host = ''
  form.port = 161
  form.version = 'v2c'
  form.community = ''
  form.timeoutMs = 3000
  form.retries = 1
  form.v3.securityName = ''
  form.v3.securityLevel = 'AuthPriv'
  form.v3.authProtocol = 'SHA256'
  form.v3.authPassword = ''
  form.v3.privProtocol = 'AES'
  form.v3.privPassword = ''
  form.v3.contextName = ''
  form.v3.engineId = ''
}

function openCreate(): void {
  resetForm()
  modalOpen.value = true
}

function openEdit(p: DeviceProfile): void {
  resetForm()
  editingId.value = p.id
  form.name = p.name
  form.host = p.host
  form.port = p.port
  form.version = p.version
  form.community = p.community || ''
  form.timeoutMs = p.timeoutMs || 3000
  form.retries = p.retries ?? 1
  if (p.v3) {
    Object.assign(form.v3, {
      securityName: p.v3.securityName || '',
      securityLevel: p.v3.securityLevel || 'AuthPriv',
      authProtocol: p.v3.authProtocol || 'SHA256',
      authPassword: p.v3.authPassword || '',
      privProtocol: p.v3.privProtocol || 'AES',
      privPassword: p.v3.privPassword || '',
      contextName: p.v3.contextName || '',
      engineId: p.v3.engineId || ''
    })
  }
  modalOpen.value = true
}

function buildPayload(): Partial<DeviceProfile> {
  const payload: Partial<DeviceProfile> = {
    name: form.name.trim(),
    host: form.host.trim(),
    port: Number(form.port) || 161,
    version: form.version,
    timeoutMs: Number(form.timeoutMs) || 3000,
    retries: Number(form.retries)
  }
  if (form.version === 'v3') {
    payload.v3 = { ...form.v3 }
  } else {
    payload.community = form.community
  }
  return payload
}

async function saveProfile(): Promise<void> {
  if (!form.name.trim() || !form.host.trim()) {
    appStore.notify('Name and host are required', 'error')
    return
  }
  saving.value = true
  try {
    const payload = buildPayload()
    if (editingId.value) {
      await api.updateConnection(editingId.value, payload)
      appStore.notify('Connection profile updated', 'success')
    } else {
      await api.createConnection(payload)
      appStore.notify('Connection profile created', 'success')
    }
    modalOpen.value = false
    await store.fetchProfiles(true)
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  } finally {
    saving.value = false
  }
}

async function deleteProfile(p: DeviceProfile): Promise<void> {
  if (!window.confirm(`Delete connection profile "${p.name}" (${p.host})?`)) return
  try {
    await api.deleteConnection(p.id)
    appStore.notify(`Deleted ${p.name}`, 'success')
    await store.fetchProfiles(true)
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function testSaved(p: DeviceProfile): Promise<void> {
  testingId.value = p.id
  try {
    testResult.value = await api.testSavedConnection(p.id)
    testModalOpen.value = true
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  } finally {
    testingId.value = null
  }
}

async function testAdhoc(): Promise<void> {
  if (!form.host.trim()) {
    appStore.notify('Host is required to test', 'error')
    return
  }
  testingId.value = 'adhoc'
  try {
    testResult.value = await api.testAdhocConnection(buildPayload())
    testModalOpen.value = true
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  } finally {
    testingId.value = null
  }
}

onMounted(() => store.fetchProfiles(true).catch((e: Error) => appStore.notify(e.message, 'error')))
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">Connection Manager</h1>
        <p class="page-subtitle">Encrypted SNMPv1, v2c, and v3 device credential profiles</p>
      </div>
      <div class="header-actions">
        <button class="btn" type="button" @click="store.fetchProfiles(true)">
          <RefreshCw :size="14" />
          <span>Refresh</span>
        </button>
        <button class="btn btn-primary" type="button" @click="openCreate">
          <Plus :size="14" />
          <span>Add Connection</span>
        </button>
      </div>
    </div>

    <section class="card">
      <div v-if="store.profiles.length === 0 && !store.loading" class="card-body">
        <EmptyState
          title="No device profiles configured"
          description="Add SNMPv1/v2c/v3 targets for quick reuse and allowOnlyRegisteredDevices trap filtering."
        >
          <button class="btn btn-primary" type="button" @click="openCreate">
            <Plus :size="14" />
            <span>Add First Device</span>
          </button>
        </EmptyState>
      </div>
      <div v-else class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>Name</th>
              <th>Host : Port</th>
              <th>Version</th>
              <th>Credentials</th>
              <th>Timeout / Retries</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="p in store.profiles" :key="p.id">
              <td><strong>{{ p.name }}</strong></td>
              <td class="mono">{{ p.host }}:{{ p.port }}</td>
              <td>
                <StatusBadge :label="p.version.toUpperCase()" :tone="p.version === 'v3' ? 'purple' : 'info'" />
              </td>
              <td class="mono muted">
                <template v-if="p.version === 'v3'">
                  {{ p.v3?.securityName || '—' }} ({{ p.v3?.securityLevel || '—' }})
                </template>
                <template v-else>{{ p.community || '—' }}</template>
              </td>
              <td class="mono muted">{{ p.timeoutMs }}ms / {{ p.retries }}</td>
              <td>
                <div class="row-actions">
                  <button
                    class="btn btn-success btn-sm"
                    type="button"
                    :disabled="testingId === p.id"
                    @click="testSaved(p)"
                  >
                    <Play :size="12" />
                    <span>{{ testingId === p.id ? 'Testing...' : 'Test' }}</span>
                  </button>
                  <button class="btn btn-sm" type="button" @click="openEdit(p)">
                    <Pencil :size="12" />
                  </button>
                  <button class="btn btn-danger btn-sm" type="button" @click="deleteProfile(p)">
                    <Trash2 :size="12" />
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <BaseModal
      :open="modalOpen"
      :title="editingId ? 'Edit Connection Profile' : 'Add Connection Profile'"
      width="680px"
      @close="modalOpen = false"
    >
      <div class="form-grid">
        <div class="field">
          <label>Profile Name</label>
          <input v-model="form.name" class="input" placeholder="Core-Switch-01" />
        </div>
        <div class="field">
          <label>Host / IP</label>
          <input v-model="form.host" class="input mono" placeholder="192.168.1.10" />
        </div>
        <div class="field">
          <label>Port</label>
          <input v-model.number="form.port" type="number" class="input mono" min="1" max="65535" />
        </div>
        <div class="field">
          <label>SNMP Version</label>
          <select v-model="form.version" class="select">
            <option value="v1">v1</option>
            <option value="v2c">v2c</option>
            <option value="v3">v3</option>
          </select>
        </div>
        <div v-if="form.version !== 'v3'" class="field">
          <label>Community String</label>
          <input v-model="form.community" type="password" class="input mono" placeholder="public" />
        </div>
        <div class="field">
          <label>Timeout (ms)</label>
          <input v-model.number="form.timeoutMs" type="number" class="input mono" min="100" max="60000" />
        </div>
        <div class="field">
          <label>Retries</label>
          <input v-model.number="form.retries" type="number" class="input mono" min="0" max="5" />
        </div>
      </div>

      <div v-if="form.version === 'v3'" class="v3-box">
        <div class="v3-title">SNMPv3 USM Security</div>
        <div class="form-grid">
          <div class="field">
            <label>Security Name</label>
            <input v-model="form.v3.securityName" class="input" />
          </div>
          <div class="field">
            <label>Security Level</label>
            <select v-model="form.v3.securityLevel" class="select">
              <option value="NoAuthNoPriv">NoAuthNoPriv</option>
              <option value="AuthNoPriv">AuthNoPriv</option>
              <option value="AuthPriv">AuthPriv</option>
            </select>
          </div>
          <template v-if="form.v3.securityLevel !== 'NoAuthNoPriv'">
            <div class="field">
              <label>Auth Protocol</label>
              <select v-model="form.v3.authProtocol" class="select">
                <option value="MD5">MD5</option>
                <option value="SHA">SHA</option>
                <option value="SHA224">SHA224</option>
                <option value="SHA256">SHA256</option>
                <option value="SHA384">SHA384</option>
                <option value="SHA512">SHA512</option>
              </select>
            </div>
            <div class="field">
              <label>Auth Password</label>
              <input v-model="form.v3.authPassword" type="password" class="input" />
            </div>
          </template>
          <template v-if="form.v3.securityLevel === 'AuthPriv'">
            <div class="field">
              <label>Priv Protocol</label>
              <select v-model="form.v3.privProtocol" class="select">
                <option value="DES">DES</option>
                <option value="AES">AES</option>
                <option value="AES192">AES192</option>
                <option value="AES256">AES256</option>
              </select>
            </div>
            <div class="field">
              <label>Priv Password</label>
              <input v-model="form.v3.privPassword" type="password" class="input" />
            </div>
          </template>
          <div class="field">
            <label>Context Name (Optional)</label>
            <input v-model="form.v3.contextName" class="input mono" />
          </div>
          <div class="field">
            <label>Engine ID (Optional)</label>
            <input v-model="form.v3.engineId" class="input mono" />
          </div>
        </div>
      </div>

      <template #footer>
        <button class="btn btn-success" type="button" :disabled="testingId === 'adhoc'" @click="testAdhoc">
          <Play :size="13" />
          <span>{{ testingId === 'adhoc' ? 'Testing...' : 'Test Ad-hoc' }}</span>
        </button>
        <button class="btn" type="button" @click="modalOpen = false">Cancel</button>
        <button class="btn btn-primary" type="button" :disabled="saving" @click="saveProfile">
          {{ saving ? 'Saving...' : 'Save Profile' }}
        </button>
      </template>
    </BaseModal>

    <BaseModal :open="testModalOpen" title="Connection Test Result" width="560px" @close="testModalOpen = false">
      <div v-if="testResult" class="test-summary">
        <div class="row-actions" style="margin-bottom: 12px">
          <StatusBadge :label="testResult.status" :tone="testResult.status === 'SUCCESS' ? 'success' : 'danger'" />
          <span class="mono muted">{{ testResult.executionTimeMs }} ms</span>
        </div>
        <pre class="code-block">{{ JSON.stringify(testResult, null, 2) }}</pre>
      </div>
    </BaseModal>
  </div>
</template>

<style scoped>
.v3-box {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--border-subtle);
}

.v3-title {
  font-size: 11px;
  font-weight: 700;
  text-transform: uppercase;
  letter-spacing: 0.05em;
  color: var(--accent-cyan);
  margin-bottom: 10px;
}
</style>
