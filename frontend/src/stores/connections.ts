import { defineStore } from 'pinia'
import { ref } from 'vue'
import { api } from '@/api/endpoints'
import type { DeviceProfile } from '@/types/api'

export const useConnectionsStore = defineStore('connections', () => {
  const profiles = ref<DeviceProfile[]>([])
  const loading = ref(false)
  const loaded = ref(false)

  async function fetchProfiles(force = false): Promise<DeviceProfile[]> {
    if (loaded.value && !force) return profiles.value
    loading.value = true
    try {
      const res = await api.listConnections()
      profiles.value = res.profiles || []
      loaded.value = true
      return profiles.value
    } finally {
      loading.value = false
    }
  }

  return { profiles, loading, loaded, fetchProfiles }
})
