<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import {
  Activity,
  Bell,
  ChevronLeft,
  ChevronRight,
  Database,
  FileCode2,
  FolderTree,
  LayoutDashboard,
  Radar,
  RefreshCw,
  Server,
  SlidersHorizontal,
  Table2,
  Terminal
} from 'lucide-vue-next'
import { useAppStore } from '@/stores/app'

const route = useRoute()
const appStore = useAppStore()
const collapsed = ref(false)
let pollTimer: number | null = null

const navGroups = [
  {
    label: 'Overview',
    items: [{ to: '/', label: 'Dashboard', icon: LayoutDashboard }]
  },
  {
    label: 'SNMP Tools',
    items: [
      { to: '/mib-explorer', label: 'MIB Explorer', icon: FolderTree },
      { to: '/operations', label: 'SNMP Operations', icon: Terminal },
      { to: '/tables', label: 'Table Viewer', icon: Table2 },
      { to: '/graphing', label: 'Live Graphing', icon: Activity }
    ]
  },
  {
    label: 'Discovery',
    items: [{ to: '/scanner', label: 'Scanner & Ping', icon: Radar }]
  },
  {
    label: 'Trap Center',
    items: [
      { to: '/traps', label: 'Trap Viewer', icon: Bell },
      { to: '/trap-config', label: 'Profiles & Forwarder', icon: SlidersHorizontal }
    ]
  },
  {
    label: 'Administration',
    items: [
      { to: '/connections', label: 'Connections', icon: Server },
      { to: '/mib-manager', label: 'MIB Manager', icon: FileCode2 }
    ]
  }
]

const currentTitle = computed(() => String(route.meta.title || 'Dashboard'))
const currentSection = computed(() => String(route.meta.section || 'Overview'))

onMounted(() => {
  appStore.refreshStatus()
  pollTimer = window.setInterval(() => {
    appStore.refreshStatus()
  }, 15000)
})

onBeforeUnmount(() => {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
  }
})
</script>

<template>
  <div class="shell" :class="{ collapsed }">
    <aside class="sidebar">
      <div class="brand">
        <div class="brand-mark">
          <Database :size="16" />
        </div>
        <div v-if="!collapsed" class="brand-text">
          <div class="brand-name">MIB Browser</div>
          <div class="brand-sub">SNMP Console</div>
        </div>
      </div>

      <nav class="nav">
        <div v-for="group in navGroups" :key="group.label" class="nav-group">
          <div v-if="!collapsed" class="nav-label">{{ group.label }}</div>
          <router-link
            v-for="item in group.items"
            :key="item.to"
            :to="item.to"
            class="nav-item"
            :class="{ active: route.path === item.to }"
            :title="collapsed ? item.label : undefined"
          >
            <component :is="item.icon" :size="16" class="nav-icon" />
            <span v-if="!collapsed" class="nav-text">{{ item.label }}</span>
          </router-link>
        </div>
      </nav>

      <button class="collapse-btn" type="button" @click="collapsed = !collapsed">
        <ChevronRight v-if="collapsed" :size="15" />
        <ChevronLeft v-else :size="15" />
        <span v-if="!collapsed">Collapse</span>
      </button>
    </aside>

    <div class="main">
      <header class="topbar">
        <div class="breadcrumb">
          <span class="crumb-section">{{ currentSection }}</span>
          <span class="crumb-sep">/</span>
          <span class="crumb-page">{{ currentTitle }}</span>
        </div>

        <div class="topbar-right">
          <div class="status-pill" :class="appStore.apiUp ? 'ok' : appStore.apiUp === false ? 'err' : ''">
            <span class="dot"></span>
            <span>API {{ appStore.apiUp ? 'Online' : appStore.apiUp === false ? 'Offline' : 'Checking' }}</span>
          </div>

          <div
            class="status-pill"
            :class="appStore.trapStatus?.running ? 'ok' : appStore.trapStatus ? 'warn' : ''"
          >
            <span class="dot"></span>
            <span class="mono">
              Trap :{{ appStore.trapStatus?.port ?? 10162 }}
              {{ appStore.trapStatus?.running ? 'Listening' : appStore.trapStatus ? 'Stopped' : '—' }}
            </span>
          </div>

          <button class="btn btn-ghost btn-sm" type="button" title="Refresh status" @click="appStore.refreshStatus">
            <RefreshCw :size="14" />
          </button>
        </div>
      </header>

      <main class="content">
        <slot />
      </main>
    </div>
  </div>
</template>

<style scoped>
.shell {
  display: grid;
  grid-template-columns: var(--sidebar-width) minmax(0, 1fr);
  height: 100vh;
  overflow: hidden;
  transition: grid-template-columns 0.18s ease;
}

.shell.collapsed {
  grid-template-columns: var(--sidebar-collapsed) minmax(0, 1fr);
}

.sidebar {
  background: var(--bg-sidebar);
  border-right: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  height: 100vh;
  overflow-y: auto;
}

.brand {
  height: var(--topbar-height);
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 16px;
  border-bottom: 1px solid var(--border-subtle);
  flex-shrink: 0;
}

.brand-mark {
  width: 30px;
  height: 30px;
  border-radius: 7px;
  background: linear-gradient(135deg, #f17463, #d95f4f);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.brand-name {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--text-primary);
  line-height: 1.2;
}

.brand-sub {
  font-size: 10.5px;
  color: var(--accent-cyan);
  text-transform: uppercase;
  letter-spacing: 0.06em;
}

.nav {
  flex: 1;
  padding: 12px 10px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.nav-group {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.nav-label {
  padding: 0 10px 4px;
  font-size: 10px;
  font-weight: 700;
  color: var(--text-muted);
  text-transform: uppercase;
  letter-spacing: 0.08em;
}

.nav-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  color: var(--text-secondary);
  font-size: 12.5px;
  font-weight: 500;
  border-left: 2px solid transparent;
  transition: background 0.14s, color 0.14s, border-color 0.14s;
}

.shell.collapsed .nav-item {
  justify-content: center;
  padding: 9px 0;
}

.nav-item:hover {
  background: rgba(255, 255, 255, 0.05);
  color: var(--text-primary);
}

.nav-item.active {
  background: var(--accent-soft);
  color: #fff;
  border-left-color: var(--accent);
}

.nav-icon {
  flex-shrink: 0;
}

.collapse-btn {
  border: none;
  border-top: 1px solid var(--border-subtle);
  background: transparent;
  color: var(--text-muted);
  height: 40px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  font-size: 12px;
  cursor: pointer;
  flex-shrink: 0;
}

.collapse-btn:hover {
  background: var(--bg-surface-hover);
  color: var(--text-primary);
}

.main {
  display: flex;
  flex-direction: column;
  height: 100vh;
  min-width: 0;
  overflow: hidden;
}

.topbar {
  height: var(--topbar-height);
  background: var(--bg-topbar);
  border-bottom: 1px solid var(--border-subtle);
  padding: 0 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-shrink: 0;
}

.breadcrumb {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
}

.crumb-section {
  color: var(--text-muted);
}

.crumb-sep {
  color: var(--border-strong);
}

.crumb-page {
  font-weight: 600;
  color: var(--text-primary);
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border-radius: 999px;
  background: var(--bg-surface);
  border: 1px solid var(--border-subtle);
  font-size: 11.5px;
  color: var(--text-secondary);
}

.status-pill .dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--text-muted);
}

.status-pill.ok {
  border-color: rgba(34, 197, 94, 0.35);
  color: #86efac;
}

.status-pill.ok .dot {
  background: var(--success);
  box-shadow: 0 0 6px var(--success);
}

.status-pill.warn {
  border-color: rgba(245, 158, 11, 0.35);
  color: #fcd34d;
}

.status-pill.warn .dot {
  background: var(--warning);
}

.status-pill.err {
  border-color: rgba(179, 91, 79, 0.55);
  color: #f8a296;
}

.status-pill.err .dot {
  background: var(--danger);
}

.content {
  flex: 1;
  overflow-y: auto;
  padding: 20px;
  min-width: 0;
}
</style>
