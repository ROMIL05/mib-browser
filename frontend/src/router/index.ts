import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      name: 'dashboard',
      meta: { title: 'Dashboard', section: 'Overview' },
      component: () => import('@/views/DashboardView.vue')
    },
    {
      path: '/connections',
      name: 'connections',
      meta: { title: 'Connections', section: 'Administration' },
      component: () => import('@/views/ConnectionsView.vue')
    },
    {
      path: '/mib-manager',
      name: 'mib-manager',
      meta: { title: 'MIB Manager', section: 'Administration' },
      component: () => import('@/views/MibManagerView.vue')
    },
    {
      path: '/mib-explorer',
      name: 'mib-explorer',
      meta: { title: 'MIB Explorer', section: 'SNMP Tools' },
      component: () => import('@/views/MibExplorerView.vue')
    },
    {
      path: '/operations',
      name: 'operations',
      meta: { title: 'SNMP Operations', section: 'SNMP Tools' },
      component: () => import('@/views/SnmpOperationsView.vue')
    },
    {
      path: '/tables',
      name: 'tables',
      meta: { title: 'Table Viewer', section: 'SNMP Tools' },
      component: () => import('@/views/TableViewerView.vue')
    },
    {
      path: '/graphing',
      name: 'graphing',
      meta: { title: 'Live Graphing', section: 'SNMP Tools' },
      component: () => import('@/views/LiveGraphingView.vue')
    },
    {
      path: '/scanner',
      name: 'scanner',
      meta: { title: 'Scanner & Discovery', section: 'Discovery' },
      component: () => import('@/views/ScannerView.vue')
    },
    {
      path: '/traps',
      name: 'traps',
      meta: { title: 'Trap Viewer', section: 'Trap Center' },
      component: () => import('@/views/TrapViewerView.vue')
    },
    {
      path: '/trap-config',
      name: 'trap-config',
      meta: { title: 'Trap Profiles & Forwarder', section: 'Trap Center' },
      component: () => import('@/views/TrapConfigView.vue')
    }
  ]
})

export default router
