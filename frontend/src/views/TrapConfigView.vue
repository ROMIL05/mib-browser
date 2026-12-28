<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Pencil, Plus, Trash2 } from 'lucide-vue-next'
import { api } from '@/api/endpoints'
import { useAppStore } from '@/stores/app'
import BaseModal from '@/components/common/BaseModal.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { TrapForwardTarget, TrapProfile, TrapSeverity } from '@/types/api'

const appStore = useAppStore()
const profiles = ref<TrapProfile[]>([])
const targets = ref<TrapForwardTarget[]>([])

// Profile Modal State
const profileModalOpen = ref(false)
const editingProfileId = ref<string | null>(null)
const profileForm = reactive({
  name: '',
  trapOid: '',
  severity: 'WARNING' as TrapSeverity,
  description: '',
  enabled: true,
  forwardTargetIds: [] as string[]
})

// Target Modal State
const targetModalOpen = ref(false)
const editingTargetId = ref<string | null>(null)
const targetForm = reactive({
  name: '',
  type: 'WEBHOOK' as 'WEBHOOK' | 'SYSLOG',
  endpoint: '',
  enabled: true,
  headersJson: ''
})

async function loadAll(): Promise<void> {
  try {
    const [pRes, tRes] = await Promise.all([api.listTrapProfiles(), api.listForwardTargets()])
    profiles.value = pRes.profiles || []
    targets.value = tRes.targets || []
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

function openNewProfile(): void {
  editingProfileId.value = null
  profileForm.name = ''
  profileForm.trapOid = '1.3.6.1.6.3.1.1.5.*'
  profileForm.severity = 'CRITICAL'
  profileForm.description = ''
  profileForm.enabled = true
  profileForm.forwardTargetIds = []
  profileModalOpen.value = true
}

function openEditProfile(p: TrapProfile): void {
  editingProfileId.value = p.id || null
  profileForm.name = p.name
  profileForm.trapOid = p.trapOid
  profileForm.severity = p.severity
  profileForm.description = p.description || ''
  profileForm.enabled = p.enabled
  profileForm.forwardTargetIds = [...(p.forwardTargetIds || [])]
  profileModalOpen.value = true
}

async function saveProfile(): Promise<void> {
  if (!profileForm.name.trim() || !profileForm.trapOid.trim()) {
    appStore.notify('Profile name and trapOid are required', 'error')
    return
  }
  const payload: TrapProfile = {
    name: profileForm.name.trim(),
    trapOid: profileForm.trapOid.trim(),
    severity: profileForm.severity,
    description: profileForm.description.trim() || undefined,
    enabled: profileForm.enabled,
    forwardTargetIds: profileForm.forwardTargetIds
  }
  try {
    if (editingProfileId.value) {
      await api.updateTrapProfile(editingProfileId.value, payload)
      appStore.notify('Trap profile updated', 'success')
    } else {
      await api.createTrapProfile(payload)
      appStore.notify('Trap profile created', 'success')
    }
    profileModalOpen.value = false
    await loadAll()
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function deleteProfile(p: TrapProfile): Promise<void> {
  if (!p.id || !window.confirm(`Delete trap profile "${p.name}"?`)) return
  try {
    await api.deleteTrapProfile(p.id)
    appStore.notify('Trap profile deleted', 'info')
    await loadAll()
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

function openNewTarget(): void {
  editingTargetId.value = null
  targetForm.name = ''
  targetForm.type = 'WEBHOOK'
  targetForm.endpoint = ''
  targetForm.enabled = true
  targetForm.headersJson = '{\n  "Authorization": "Bearer token"\n}'
  targetModalOpen.value = true
}

function openEditTarget(t: TrapForwardTarget): void {
  editingTargetId.value = t.id || null
  targetForm.name = t.name
  targetForm.type = t.type
  targetForm.endpoint = t.endpoint
  targetForm.enabled = t.enabled
  targetForm.headersJson = t.headers ? JSON.stringify(t.headers, null, 2) : ''
  targetModalOpen.value = true
}

async function saveTarget(): Promise<void> {
  if (!targetForm.name.trim() || !targetForm.endpoint.trim()) {
    appStore.notify('Target name and endpoint are required', 'error')
    return
  }
  let headers: Record<string, string> | undefined
  if (targetForm.type === 'WEBHOOK' && targetForm.headersJson.trim()) {
    try {
      headers = JSON.parse(targetForm.headersJson)
    } catch {
      appStore.notify('Headers must be valid JSON object', 'error')
      return
    }
  }
  const payload: TrapForwardTarget = {
    name: targetForm.name.trim(),
    type: targetForm.type,
    endpoint: targetForm.endpoint.trim(),
    enabled: targetForm.enabled,
    headers
  }
  try {
    if (editingTargetId.value) {
      await api.updateForwardTarget(editingTargetId.value, payload)
      appStore.notify('Forward target updated', 'success')
    } else {
      await api.createForwardTarget(payload)
      appStore.notify('Forward target created', 'success')
    }
    targetModalOpen.value = false
    await loadAll()
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

async function deleteTarget(t: TrapForwardTarget): Promise<void> {
  if (!t.id || !window.confirm(`Delete forward target "${t.name}"?`)) return
  try {
    await api.deleteForwardTarget(t.id)
    appStore.notify('Forward target deleted', 'info')
    await loadAll()
  } catch (err) {
    appStore.notify((err as Error).message, 'error')
  }
}

function severityTone(sev?: string) {
  if (sev === 'CRITICAL') return 'danger'
  if (sev === 'WARNING') return 'warning'
  return 'info'
}

onMounted(loadAll)
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">Trap Profiles & Forwarder</h1>
        <p class="page-subtitle">Configure exact/wildcard OID matching rules, severities, and WEBHOOK / SYSLOG targets</p>
      </div>
    </div>

    <section class="card">
      <div class="card-header">
        <h2 class="card-title">Trap Profiles ({{ profiles.length }})</h2>
        <button class="btn btn-primary btn-sm" type="button" @click="openNewProfile">
          <Plus :size="13" /> Add Profile
        </button>
      </div>
      <div v-if="profiles.length === 0" class="card-body">
        <EmptyState
          title="No trap profiles configured"
          description="Match exact OIDs or wildcard prefixes like 1.3.6.1.6.3.1.1.5.*."
        />
      </div>
      <div v-else class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>Name</th>
              <th>Trap OID Pattern</th>
              <th>Severity</th>
              <th>Status</th>
              <th>Forward Targets</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="p in profiles" :key="p.id">
              <td>
                <strong>{{ p.name }}</strong>
                <div v-if="p.description" class="muted" style="font-size: 11px">{{ p.description }}</div>
              </td>
              <td class="mono">{{ p.trapOid }}</td>
              <td><StatusBadge :label="p.severity" :tone="severityTone(p.severity)" /></td>
              <td><StatusBadge :label="p.enabled ? 'ENABLED' : 'DISABLED'" :tone="p.enabled ? 'success' : 'neutral'" /></td>
              <td class="mono muted">{{ p.forwardTargetIds?.length ?? 0 }}</td>
              <td>
                <div class="row-actions">
                  <button class="btn btn-sm" type="button" @click="openEditProfile(p)"><Pencil :size="12" /></button>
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

    <section class="card">
      <div class="card-header">
        <h2 class="card-title">Forward Targets ({{ targets.length }})</h2>
        <button class="btn btn-primary btn-sm" type="button" @click="openNewTarget">
          <Plus :size="13" /> Add Target
        </button>
      </div>
      <div v-if="targets.length === 0" class="card-body">
        <EmptyState
          title="No forward targets configured"
          description="Add WEBHOOK (HTTP POST JSON) or SYSLOG (UDP RFC 3164) destinations."
        />
      </div>
      <div v-else class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>Name</th>
              <th>Type</th>
              <th>Endpoint</th>
              <th>Status</th>
              <th>Headers (Masked)</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="t in targets" :key="t.id">
              <td><strong>{{ t.name }}</strong></td>
              <td><StatusBadge :label="t.type" :tone="t.type === 'WEBHOOK' ? 'purple' : 'info'" /></td>
              <td class="mono">{{ t.endpoint }}</td>
              <td><StatusBadge :label="t.enabled ? 'ENABLED' : 'DISABLED'" :tone="t.enabled ? 'success' : 'neutral'" /></td>
              <td class="mono muted" style="font-size: 11px">
                {{ t.headers ? JSON.stringify(t.headers) : '—' }}
              </td>
              <td>
                <div class="row-actions">
                  <button class="btn btn-sm" type="button" @click="openEditTarget(t)"><Pencil :size="12" /></button>
                  <button class="btn btn-danger btn-sm" type="button" @click="deleteTarget(t)">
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
      :open="profileModalOpen"
      :title="editingProfileId ? 'Edit Trap Profile' : 'Create Trap Profile'"
      width="600px"
      @close="profileModalOpen = false"
    >
      <div class="form-stack">
        <div class="form-grid">
          <div class="field">
            <label>Name</label>
            <input v-model="profileForm.name" class="input" placeholder="Link State Alerts" />
          </div>
          <div class="field">
            <label>Severity</label>
            <select v-model="profileForm.severity" class="select">
              <option value="INFO">INFO</option>
              <option value="WARNING">WARNING</option>
              <option value="CRITICAL">CRITICAL</option>
            </select>
          </div>
        </div>
        <div class="field">
          <label>Trap OID (exact or prefix.*)</label>
          <input v-model="profileForm.trapOid" class="input mono" placeholder="1.3.6.1.6.3.1.1.5.*" />
        </div>
        <div class="field">
          <label>Description</label>
          <textarea v-model="profileForm.description" class="textarea" placeholder="Alerts on linkDown/linkUp"></textarea>
        </div>
        <label class="checkbox-row">
          <input v-model="profileForm.enabled" type="checkbox" />
          <span>Enabled</span>
        </label>

        <div v-if="targets.length > 0" class="field">
          <label>Forward To Targets</label>
          <div class="check-list">
            <label v-for="t in targets" :key="t.id" class="checkbox-row">
              <input v-model="profileForm.forwardTargetIds" type="checkbox" :value="t.id" />
              <span>{{ t.name }} ({{ t.type }})</span>
            </label>
          </div>
        </div>
      </div>
      <template #footer>
        <button class="btn" type="button" @click="profileModalOpen = false">Cancel</button>
        <button class="btn btn-primary" type="button" @click="saveProfile">Save Profile</button>
      </template>
    </BaseModal>

    <BaseModal
      :open="targetModalOpen"
      :title="editingTargetId ? 'Edit Forward Target' : 'Create Forward Target'"
      width="560px"
      @close="targetModalOpen = false"
    >
      <div class="form-stack">
        <div class="form-grid">
          <div class="field">
            <label>Name</label>
            <input v-model="targetForm.name" class="input" placeholder="Ops Webhook" />
          </div>
          <div class="field">
            <label>Type</label>
            <select v-model="targetForm.type" class="select">
              <option value="WEBHOOK">WEBHOOK</option>
              <option value="SYSLOG">SYSLOG</option>
            </select>
          </div>
        </div>
        <div class="field">
          <label>{{ targetForm.type === 'WEBHOOK' ? 'HTTP(S) URL' : 'Syslog host:port (UDP)' }}</label>
          <input
            v-model="targetForm.endpoint"
            class="input mono"
            :placeholder="targetForm.type === 'WEBHOOK' ? 'http://localhost:9000/hooks/snmp' : '127.0.0.1:514'"
          />
        </div>
        <div v-if="targetForm.type === 'WEBHOOK'" class="field">
          <label>Custom Headers (JSON, optional)</label>
          <textarea v-model="targetForm.headersJson" class="textarea mono"></textarea>
        </div>
        <label class="checkbox-row">
          <input v-model="targetForm.enabled" type="checkbox" />
          <span>Enabled</span>
        </label>
      </div>
      <template #footer>
        <button class="btn" type="button" @click="targetModalOpen = false">Cancel</button>
        <button class="btn btn-primary" type="button" @click="saveTarget">Save Target</button>
      </template>
    </BaseModal>
  </div>
</template>

<style scoped>
.form-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.check-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  background: var(--bg-input);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
}
</style>
