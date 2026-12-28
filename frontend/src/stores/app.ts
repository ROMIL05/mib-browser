import { defineStore } from 'pinia'
import { ref } from 'vue'
import { api } from '@/api/endpoints'
import type { TrapListenerStatus } from '@/types/api'

export interface ToastItem {
  id: number
  kind: 'success' | 'error' | 'info'
  message: string
}

export const useAppStore = defineStore('app', () => {
  const apiUp = ref<boolean | null>(null)
  const trapStatus = ref<TrapListenerStatus | null>(null)
  const toasts = ref<ToastItem[]>([])
  let nextToastId = 1

  function notify(message: string, kind: ToastItem['kind'] = 'info', durationMs = 3500): void {
    const id = nextToastId++
    toasts.value.push({ id, kind, message })
    window.setTimeout(() => {
      dismissToast(id)
    }, durationMs)
  }

  function dismissToast(id: number): void {
    toasts.value = toasts.value.filter((t) => t.id !== id)
  }

  async function refreshStatus(): Promise<void> {
    try {
      await api.health()
      apiUp.value = true
    } catch {
      apiUp.value = false
    }
    try {
      trapStatus.value = await api.getTrapListenerStatus()
    } catch {
      trapStatus.value = null
    }
  }

  return {
    apiUp,
    trapStatus,
    toasts,
    notify,
    dismissToast,
    refreshStatus
  }
})
