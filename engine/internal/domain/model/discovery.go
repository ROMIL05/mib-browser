package model

// TableColumn describes a single column in a pivoted SNMP table response.
type TableColumn struct {
	OID    string `json:"oid"`
	Name   string `json:"name"`
	Syntax string `json:"syntax,omitempty"`
	Access string `json:"access,omitempty"`
}

// TableCell holds a resolved cell value within a table row.
type TableCell struct {
	OID            string `json:"oid"`
	Type           string `json:"type"`
	Value          any    `json:"value"`
	FormattedValue string `json:"formattedValue,omitempty"`
}

// TableRow represents a single row instance indexed by OID suffix (e.g. "1" or "10.0.0.1.80").
type TableRow struct {
	Index string               `json:"index"`
	Cells map[string]TableCell `json:"cells"`
}

// TableResult represents a structured, MIB-aware SNMP table returned by SNMP_TABLE.
type TableResult struct {
	TableOID    string        `json:"tableOid"`
	TableName   string        `json:"tableName,omitempty"`
	EntryOID    string        `json:"entryOid,omitempty"`
	Columns     []TableColumn `json:"columns"`
	Rows        []TableRow    `json:"rows"`
	ColumnCount int           `json:"columnCount"`
	RowCount    int           `json:"rowCount"`
}

// HostScanResult represents a single host's response during a subnet/range MIB scan or ping sweep.
type HostScanResult struct {
	Host      string       `json:"host"`
	Port      uint16       `json:"port"`
	Reachable bool         `json:"reachable"`
	Status    string       `json:"status"` // "UP", "DOWN", "TIMEOUT", "AUTH_FAILED", "CONNECTION_REFUSED"
	LatencyMs int64        `json:"latencyMs"`
	Error     string       `json:"error,omitempty"`
	Metrics   []SnmpMetric `json:"metrics,omitempty"`
}

// ScanSummary aggregates results across all scanned target hosts.
type ScanSummary struct {
	IPRange          string           `json:"ipRange"`
	TotalHosts       int              `json:"totalHosts"`
	ReachableHosts   int              `json:"reachableHosts"`
	UnreachableHosts int              `json:"unreachableHosts"`
	DurationMs       int64            `json:"durationMs"`
	Hosts            []HostScanResult `json:"hosts"`
}

// PingHostResult represents a lightweight reachability & identity check for a host.
type PingHostResult struct {
	Host               string `json:"host"`
	Port               uint16 `json:"port"`
	Reachable          bool   `json:"reachable"`
	Status             string `json:"status"` // "UP", "TIMEOUT", "AUTH_FAILED", "CONNECTION_REFUSED", "DOWN"
	LatencyMs          int64  `json:"latencyMs"`
	SysName            any    `json:"sysName,omitempty"`
	SysDescr           any    `json:"sysDescr,omitempty"`
	SysUpTime          any    `json:"sysUpTime,omitempty"`
	SysUpTimeFormatted string `json:"sysUpTimeFormatted,omitempty"`
	Error              string `json:"error,omitempty"`
}

// PingRangeSummary aggregates fast ICMP-like SNMP reachability results across an IP range.
type PingRangeSummary struct {
	IPRange          string           `json:"ipRange"`
	TotalHosts       int              `json:"totalHosts"`
	ReachableHosts   int              `json:"reachableHosts"`
	UnreachableHosts int              `json:"unreachableHosts"`
	DurationMs       int64            `json:"durationMs"`
	Hosts            []PingHostResult `json:"hosts"`
}

// HostCredentialResult summarizes matching SNMP communities/credentials discovered on a host.
type HostCredentialResult struct {
	Host               string   `json:"host"`
	Port               uint16   `json:"port"`
	Reachable          bool     `json:"reachable"`
	MatchedCommunities []string `json:"matchedCommunities"`
	PrimaryCommunity   string   `json:"primaryCommunity,omitempty"`
	LatencyMs          int64    `json:"latencyMs"`
	SysDescr           any      `json:"sysDescr,omitempty"`
	SysName            any      `json:"sysName,omitempty"`
	Error              string   `json:"error,omitempty"`
}

// CredentialCheckSummary aggregates candidate credential probing results across a range.
type CredentialCheckSummary struct {
	IPRange           string                 `json:"ipRange"`
	TestedCommunities []string               `json:"testedCommunities"`
	TotalHosts        int                    `json:"totalHosts"`
	MatchedHosts      int                    `json:"matchedHosts"`
	DurationMs        int64                  `json:"durationMs"`
	Hosts             []HostCredentialResult `json:"hosts"`
}
