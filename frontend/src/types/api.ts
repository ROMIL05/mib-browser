export type SnmpVersion = 'v1' | 'v2c' | 'v3'

export interface V3Config {
  securityName?: string
  securityLevel?: 'NoAuthNoPriv' | 'AuthNoPriv' | 'AuthPriv'
  authProtocol?: 'MD5' | 'SHA' | 'SHA224' | 'SHA256' | 'SHA384' | 'SHA512'
  authPassword?: string
  privProtocol?: 'DES' | 'AES' | 'AES192' | 'AES256'
  privPassword?: string
  contextName?: string
  engineId?: string
}

export interface SnmpTarget {
  host: string
  port: number
  version: SnmpVersion
  community?: string
  v3?: V3Config
}

export interface DeviceProfile {
  id: number
  name: string
  host: string
  port: number
  version: SnmpVersion
  community?: string
  v3?: V3Config
  timeoutMs: number
  retries: number
  createdAt?: string
  updatedAt?: string
}

export interface HealthResponse {
  status: string
  service: string
  timestamp: number
}

export interface SnmpError {
  code: string
  message: string
  details?: string
}

export interface SnmpMetric {
  oid: string
  name?: string
  type: string
  value: unknown
  formattedValue?: string
}

export interface EngineEnvelope<T = Record<string, unknown>> {
  requestId: string
  status: 'SUCCESS' | 'ERROR'
  executionTimeMs: number
  data?: T | null
  error?: SnmpError | null
}

export interface SetVariable {
  oid: string
  type: string
  value: string | number
}

export interface SnmpQueryRequest {
  profileId?: number | string
  target?: SnmpTarget
  oids?: string[]
  nonRepeaters?: number
  maxRepetitions?: number
  setVariables?: SetVariable[]
  timeoutMs?: number
  retries?: number
}

export interface SnmpTableRequest {
  profileId?: number | string
  target?: SnmpTarget
  tableOid: string
  filters?: Record<string, string>
  search?: string
  sortBy?: string
  sortOrder?: 'asc' | 'desc'
  offset?: number
  limit?: number
  timeoutMs?: number
  retries?: number
}

export interface TableColumn {
  oid: string
  name: string
  syntax?: string
  access?: string
}

export interface TableData {
  tableOid: string
  tableName?: string
  columns: TableColumn[]
  rows: Array<{ index: string; cells: Record<string, unknown>; [k: string]: unknown }>
  totalRows: number
  filteredRows: number
  rowCount: number
}

export interface MibModule {
  id?: number
  name: string
  fileName?: string
  oid?: string
  description?: string
  organization?: string
  nodeCount: number
  builtIn: boolean
  createdAt?: string
}

export interface MibEnum {
  label?: string
  name?: string
  value: number
}

export interface MibNode {
  oid: string
  name: string
  arc?: number
  parentOid?: string
  module?: string
  kind?: string
  syntax?: string
  access?: string
  status?: string
  units?: string
  hint?: string
  description?: string
  children?: string[]
  enums?: Record<string, number> | MibEnum[]
  indexes?: string[]
}

export interface MibLookupResult {
  requestedOid: string
  matchedOid: string
  fullName: string
  suffix?: string
  node: MibNode
}

export interface ScannerRequest {
  ipRange: string
  profileId?: number | string
  target?: SnmpTarget
  port?: number
  version?: SnmpVersion
  community?: string
  oids?: string[]
  communities?: string[]
  timeoutMs?: number
  retries?: number
  reachableOnly?: boolean
}

export interface ScanJobSummary {
  jobId: string
  type: 'MIB_SCAN' | 'SNMP_RANGE_PING' | 'CREDENTIAL_CHECK'
  ipRange: string
  status: string
  startedAt: string
  completedAt?: string
  error?: string | SnmpError
  summary?: {
    totalHosts: number
    durationMs: number
    reachableHosts?: number
    matchedHosts?: number
  }
}

export interface ScanJobDetail extends ScanJobSummary {
  deduplicated?: boolean
  executionTimeMs?: number
  dynamicPlan?: Record<string, unknown>
  result?: EngineEnvelope<{
    totalHosts?: number
    reachableHosts?: number
    matchedHosts?: number
    durationMs?: number
    hosts?: Array<Record<string, unknown>>
    results?: Array<Record<string, unknown>>
  }>
}

export interface MetricFrame {
  streamType: 'METRIC' | 'ERROR' | 'STREAM_ENDED'
  streamId?: string
  timestamp: number
  oid?: string
  name?: string
  type?: string
  value?: unknown
  formattedValue?: string
  numericValue?: number
  ratePerSec?: number
  error?: SnmpError
  reason?: string
}

export interface PollingSession {
  sessionId: string
  topic: string
  wsPath: string
  mode: string
  targetHost: string
  targetPort: number
  oids: string[]
  pollIntervalMs: number
  subscriberCount: number
  bufferedSamples?: number
  samples?: MetricFrame[]
  createdAt: string
}

export type TrapSeverity = 'INFO' | 'WARNING' | 'CRITICAL'

export interface TrapListenerStatus {
  running: boolean
  desiredRunning: boolean
  host: string
  port: number
  pid: number | null
  allowOnlyRegisteredDevices: boolean
  receivedCount: number
  droppedUnregisteredCount: number
  forwardedCount: number
  restartCount: number
  startedAt?: string | null
  lastTrapAt?: string | null
}

export interface TrapProfile {
  id?: number
  name: string
  trapOid: string
  severity: TrapSeverity
  description?: string
  enabled: boolean
  forwardTargetIds?: number[]
  createdAt?: string
  updatedAt?: string
}

export interface TrapForwardTarget {
  id?: number
  name: string
  type: 'WEBHOOK' | 'SYSLOG'
  endpoint: string
  enabled: boolean
  headers?: Record<string, string>
  createdAt?: string
  updatedAt?: string
}

export interface ReceivedTrap {
  id: number
  streamType?: 'TRAP'
  receivedAt: string
  sourceIp: string
  deviceId?: number
  deviceName?: string
  version: SnmpVersion
  isInform: boolean
  enterprise?: string
  genericTrap: number
  specificTrap: number
  trapOid?: string
  trapName?: string
  severity: TrapSeverity
  matchedProfileId?: number
  matchedProfileName?: string
  variables?: SnmpMetric[]
  forwardedCount: number
}
