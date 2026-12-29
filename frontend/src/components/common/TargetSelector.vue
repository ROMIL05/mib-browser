<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useConnectionsStore } from '@/stores/connections'
import type { SnmpTarget, SnmpVersion } from '@/types/api'

export interface TargetSelection {
  mode: 'profile' | 'adhoc'
  profileId: number | string
  target: SnmpTarget
}

const model = defineModel<TargetSelection>({ required: true })
const store = useConnectionsStore()
const securityLevel = ref<'NoAuthNoPriv' | 'AuthNoPriv' | 'AuthPriv'>('AuthPriv')

onMounted(async () => {
  await store.fetchProfiles().catch(() => undefined)
  if (store.profiles.length > 0 && !model.value.profileId && model.value.mode === 'profile') {
    model.value.profileId = store.profiles[0].id
  }
})

watch(
  () => model.value.target.version,
  (v: SnmpVersion) => {
    if (v === 'v3' && !model.value.target.v3) {
      model.value.target.v3 = {
        securityName: '',
        securityLevel: securityLevel.value,
        authProtocol: 'SHA256',
        authPassword: '',
        privProtocol: 'AES',
        privPassword: ''
      }
    }
  }
)
</script>

<template>
  <div class="target-selector">
    <div class="tabs">
      <button
        type="button"
        class="tab-btn"
        :class="{ active: model.mode === 'profile' }"
        @click="model.mode = 'profile'"
      >
        Saved Profile
      </button>
      <button
        type="button"
        class="tab-btn"
        :class="{ active: model.mode === 'adhoc' }"
        @click="model.mode = 'adhoc'"
      >
        Ad-hoc Target
      </button>
    </div>

    <div v-if="model.mode === 'profile'" class="form-grid">
      <div class="field">
        <label>Device Profile</label>
        <select v-model="model.profileId" class="select">
          <option value="" disabled>Select a saved device...</option>
          <option v-for="p in store.profiles" :key="p.id" :value="p.id">
            {{ p.name }} — {{ p.host }}:{{ p.port }} ({{ p.version }})
          </option>
        </select>
      </div>
    </div>

    <div v-else class="adhoc-fields">
      <div class="form-grid">
        <div class="field">
          <label>Host / IP</label>
          <input v-model="model.target.host" class="input mono" placeholder="127.0.0.1" />
        </div>
        <div class="field">
          <label>Port</label>
          <input v-model.number="model.target.port" type="number" class="input mono" min="1" max="65535" />
        </div>
        <div class="field">
          <label>SNMP Version</label>
          <select v-model="model.target.version" class="select">
            <option value="v1">v1</option>
            <option value="v2c">v2c</option>
            <option value="v3">v3</option>
          </select>
        </div>
        <div v-if="model.target.version !== 'v3'" class="field">
          <label>Community</label>
          <input v-model="model.target.community" type="password" class="input mono" placeholder="public" />
        </div>
      </div>

      <div v-if="model.target.version === 'v3' && model.target.v3" class="form-grid v3-grid">
        <div class="field">
          <label>Security Name</label>
          <input v-model="model.target.v3.securityName" class="input" placeholder="snmpuser" />
        </div>
        <div class="field">
          <label>Security Level</label>
          <select v-model="model.target.v3.securityLevel" class="select">
            <option value="NoAuthNoPriv">NoAuthNoPriv</option>
            <option value="AuthNoPriv">AuthNoPriv</option>
            <option value="AuthPriv">AuthPriv</option>
          </select>
        </div>
        <template v-if="model.target.v3.securityLevel !== 'NoAuthNoPriv'">
          <div class="field">
            <label>Auth Protocol</label>
            <select v-model="model.target.v3.authProtocol" class="select">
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
            <input v-model="model.target.v3.authPassword" type="password" class="input" />
          </div>
        </template>
        <template v-if="model.target.v3.securityLevel === 'AuthPriv'">
          <div class="field">
            <label>Priv Protocol</label>
            <select v-model="model.target.v3.privProtocol" class="select">
              <option value="DES">DES</option>
              <option value="AES">AES</option>
              <option value="AES192">AES192</option>
              <option value="AES256">AES256</option>
            </select>
          </div>
          <div class="field">
            <label>Priv Password</label>
            <input v-model="model.target.v3.privPassword" type="password" class="input" />
          </div>
        </template>
      </div>
    </div>
  </div>
</template>

<style scoped>
.target-selector {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.adhoc-fields {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.v3-grid {
  padding-top: 8px;
  border-top: 1px dashed var(--border-subtle);
}
</style>
