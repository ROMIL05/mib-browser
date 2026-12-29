import { apiRequest, buildQuery } from './http'
import type {
  DeviceProfile,
  EngineEnvelope,
  HealthResponse,
  MibLookupResult,
  MibModule,
  MibNode,
  PollingSession,
  ReceivedTrap,
  ScanJobDetail,
  ScanJobSummary,
  ScannerRequest,
  SnmpMetric,
  SnmpQueryRequest,
  SnmpTableRequest,
  TableData,
  TrapForwardTarget,
  TrapListenerStatus,
  TrapProfile
} from '@/types/api'

export const api = {
  // System Health
  health: () => apiRequest<HealthResponse>('/api/v1/health'),

  // 1. Connection Manager
  listConnections: () => apiRequest<{ profiles: DeviceProfile[]; total: number }>('/api/v1/connections'),
  getConnection: (id: number | string) => apiRequest<DeviceProfile>(`/api/v1/connections/${encodeURIComponent(String(id))}`),
  createConnection: (body: Partial<DeviceProfile>) =>
    apiRequest<DeviceProfile>('/api/v1/connections', { method: 'POST', body: JSON.stringify(body) }),
  updateConnection: (id: number | string, body: Partial<DeviceProfile>) =>
    apiRequest<DeviceProfile>(`/api/v1/connections/${encodeURIComponent(String(id))}`, {
      method: 'PUT',
      body: JSON.stringify(body)
    }),
  deleteConnection: (id: number | string) =>
    apiRequest<{ success: boolean; deletedId: number }>(`/api/v1/connections/${encodeURIComponent(String(id))}`, {
      method: 'DELETE'
    }),
  testSavedConnection: (id: number | string) =>
    apiRequest<EngineEnvelope>(`/api/v1/connections/${encodeURIComponent(String(id))}/test`, { method: 'POST' }),
  testAdhocConnection: (body: Partial<DeviceProfile>) =>
    apiRequest<EngineEnvelope>('/api/v1/connections/test-adhoc', { method: 'POST', body: JSON.stringify(body) }),

  // 2 & 3. MIB File Manager & Explorer
  listMibModules: () => apiRequest<{ modules: MibModule[]; count: number }>('/api/v1/mib/modules'),
  uploadMibFile: (file: File) => {
    const fd = new FormData()
    fd.append('file', file)
    return apiRequest<{ module: MibModule; diagnostics?: unknown[] }>('/api/v1/mib/upload', {
      method: 'POST',
      body: fd
    })
  },
  uploadMibJson: (fileName: string, content: string) =>
    apiRequest<{ module: MibModule; diagnostics?: unknown[] }>('/api/v1/mib/upload', {
      method: 'POST',
      body: JSON.stringify({ fileName, content })
    }),
  deleteMibModule: (id: number | string) =>
    apiRequest<{ success: boolean; deletedId: number }>(`/api/v1/mib/modules/${encodeURIComponent(String(id))}`, {
      method: 'DELETE'
    }),
  getMibTree: (parentOid = '') =>
    apiRequest<{ parentOid: string; nodes: MibNode[]; count: number }>(
      `/api/v1/mib/tree${buildQuery({ parentOid })}`
    ),
  lookupMib: (oid: string) =>
    apiRequest<MibLookupResult>(`/api/v1/mib/lookup${buildQuery({ oid })}`),
  searchMib: (q: string, limit = 50) =>
    apiRequest<{ query: string; nodes: MibNode[]; count: number }>(
      `/api/v1/mib/search${buildQuery({ q, limit })}`
    ),

  // 4, 5 & 9. SNMP Operations & Table Viewer
  snmpGet: (body: SnmpQueryRequest) =>
    apiRequest<EngineEnvelope<{ results: SnmpMetric[] }>>('/api/v1/snmp/get', {
      method: 'POST',
      body: JSON.stringify(body)
    }),
  snmpGetNext: (body: SnmpQueryRequest) =>
    apiRequest<EngineEnvelope<{ results: SnmpMetric[] }>>('/api/v1/snmp/getnext', {
      method: 'POST',
      body: JSON.stringify(body)
    }),
  snmpGetBulk: (body: SnmpQueryRequest) =>
    apiRequest<EngineEnvelope<{ results: SnmpMetric[] }>>('/api/v1/snmp/getbulk', {
      method: 'POST',
      body: JSON.stringify(body)
    }),
  snmpWalk: (body: SnmpQueryRequest) =>
    apiRequest<EngineEnvelope<{ results: SnmpMetric[] }>>('/api/v1/snmp/walk', {
      method: 'POST',
      body: JSON.stringify(body)
    }),
  snmpSet: (body: SnmpQueryRequest) =>
    apiRequest<EngineEnvelope<{ results: SnmpMetric[] }>>('/api/v1/snmp/set', {
      method: 'POST',
      body: JSON.stringify(body)
    }),
  snmpPing: (body: SnmpQueryRequest) =>
    apiRequest<EngineEnvelope>('/api/v1/snmp/ping', {
      method: 'POST',
      body: JSON.stringify(body)
    }),
  snmpTable: (body: SnmpTableRequest) =>
    apiRequest<EngineEnvelope<TableData>>('/api/v1/snmp/table', {
      method: 'POST',
      body: JSON.stringify(body)
    }),

  // 8, 9 (range) & 10. Scanner / Ping Range / Credentials Checker
  scanRange: (body: ScannerRequest) =>
    apiRequest<ScanJobDetail>('/api/v1/scanner/scan', { method: 'POST', body: JSON.stringify(body) }),
  pingRange: (body: ScannerRequest) =>
    apiRequest<ScanJobDetail>('/api/v1/scanner/ping', { method: 'POST', body: JSON.stringify(body) }),
  checkCredentials: (body: ScannerRequest) =>
    apiRequest<ScanJobDetail>('/api/v1/scanner/credentials', { method: 'POST', body: JSON.stringify(body) }),
  listScanJobs: () => apiRequest<{ jobs: ScanJobSummary[]; count: number }>('/api/v1/scanner/jobs'),
  getScanJob: (id: string) => apiRequest<ScanJobDetail>(`/api/v1/scanner/jobs/${encodeURIComponent(id)}`),

  // 6. Live Graphing Polling Sessions
  createPollingSession: (body: {
    profileId?: number | string
    target?: SnmpQueryRequest['target']
    oids: string[]
    pollIntervalMs: number
  }) => apiRequest<PollingSession>('/api/v1/polling/sessions', { method: 'POST', body: JSON.stringify(body) }),
  listPollingSessions: () => apiRequest<{ sessions: PollingSession[]; count: number }>('/api/v1/polling/sessions'),
  getPollingSamples: (id: string) =>
    apiRequest<PollingSession>(`/api/v1/polling/sessions/${encodeURIComponent(id)}/samples`),
  deletePollingSession: (id: string) =>
    apiRequest<Record<string, unknown>>(`/api/v1/polling/sessions/${encodeURIComponent(id)}`, { method: 'DELETE' }),

  // 7 & 12. Trap Listener & Viewer
  getTrapListenerStatus: () => apiRequest<TrapListenerStatus>('/api/v1/traps/listener/status'),
  startTrapListener: () => apiRequest<TrapListenerStatus>('/api/v1/traps/listener/start', { method: 'POST' }),
  stopTrapListener: () => apiRequest<TrapListenerStatus>('/api/v1/traps/listener/stop', { method: 'POST' }),
  updateTrapListenerConfig: (allowOnlyRegisteredDevices: boolean) =>
    apiRequest<TrapListenerStatus>('/api/v1/traps/listener/config', {
      method: 'PUT',
      body: JSON.stringify({ allowOnlyRegisteredDevices })
    }),
  listTraps: (params: {
    sourceIp?: string
    trapOid?: string
    severity?: string
    q?: string
    limit?: number
    offset?: number
  }) =>
    apiRequest<{ traps: ReceivedTrap[]; count: number }>(`/api/v1/traps${buildQuery(params)}`),
  getTrap: (id: number | string) => apiRequest<ReceivedTrap>(`/api/v1/traps/${encodeURIComponent(String(id))}`),
  clearTraps: () => apiRequest<{ deletedCount: number }>('/api/v1/traps', { method: 'DELETE' }),

  // 11. Trap Profiles
  listTrapProfiles: () => apiRequest<{ profiles: TrapProfile[]; count: number }>('/api/v1/trap-profiles'),
  createTrapProfile: (body: TrapProfile) =>
    apiRequest<TrapProfile>('/api/v1/trap-profiles', { method: 'POST', body: JSON.stringify(body) }),
  updateTrapProfile: (id: number | string, body: TrapProfile) =>
    apiRequest<TrapProfile>(`/api/v1/trap-profiles/${encodeURIComponent(String(id))}`, {
      method: 'PUT',
      body: JSON.stringify(body)
    }),
  deleteTrapProfile: (id: number | string) =>
    apiRequest<{ success: boolean; deletedId: number }>(`/api/v1/trap-profiles/${encodeURIComponent(String(id))}`, {
      method: 'DELETE'
    }),

  // 13. Trap Forward Targets
  listForwardTargets: () =>
    apiRequest<{ targets: TrapForwardTarget[]; count: number }>('/api/v1/trap-forward-targets'),
  createForwardTarget: (body: TrapForwardTarget) =>
    apiRequest<TrapForwardTarget>('/api/v1/trap-forward-targets', {
      method: 'POST',
      body: JSON.stringify(body)
    }),
  updateForwardTarget: (id: number | string, body: TrapForwardTarget) =>
    apiRequest<TrapForwardTarget>(`/api/v1/trap-forward-targets/${encodeURIComponent(String(id))}`, {
      method: 'PUT',
      body: JSON.stringify(body)
    }),
  deleteForwardTarget: (id: number | string) =>
    apiRequest<{ success: boolean; deletedId: number }>(
      `/api/v1/trap-forward-targets/${encodeURIComponent(String(id))}`,
      { method: 'DELETE' }
    )
}
