package model

// ActionType enumerates the actions supported by the engine
type ActionType string

const (
	ActionSnmpGet          ActionType = "SNMP_GET"
	ActionSnmpGetNext      ActionType = "SNMP_GETNEXT"
	ActionSnmpGetBulk      ActionType = "SNMP_GETBULK"
	ActionSnmpWalk         ActionType = "SNMP_WALK"
	ActionSnmpSet          ActionType = "SNMP_SET"
	ActionSnmpTable        ActionType = "SNMP_TABLE"
	ActionSnmpPing         ActionType = "SNMP_PING"
	ActionPingRange        ActionType = "PING_RANGE"
	ActionStreamPoll       ActionType = "STREAM_POLL"
	ActionScanSubnet       ActionType = "SCAN_SUBNET"
	ActionCheckCredentials ActionType = "CHECK_CREDENTIALS"
	ActionParseMib         ActionType = "PARSE_MIB"
	ActionMibTree          ActionType = "MIB_TREE"
	ActionMibLookup        ActionType = "MIB_LOOKUP"
	ActionMibSearch        ActionType = "MIB_SEARCH"
	ActionMibListModules   ActionType = "MIB_LIST_MODULES"
)

// ResponseStatus indicates the outcome of an engine request
type ResponseStatus string

const (
	StatusSuccess ResponseStatus = "SUCCESS"
	StatusError   ResponseStatus = "ERROR"
)

// ErrorCode categorizes standard engine and SNMP failure modes
type ErrorCode string

const (
	ErrInvalidRequest   ErrorCode = "INVALID_REQUEST"
	ErrSnmpTimeout      ErrorCode = "SNMP_TIMEOUT"
	ErrAuthFailed       ErrorCode = "AUTH_FAILED"
	ErrNoSuchName       ErrorCode = "NO_SUCH_NAME"
	ErrBadValue         ErrorCode = "BAD_VALUE"
	ErrReadOnly         ErrorCode = "READ_ONLY"
	ErrGenErr           ErrorCode = "GEN_ERR"
	ErrConnectionRefuse ErrorCode = "CONNECTION_REFUSED"
	ErrResourceExhaust  ErrorCode = "RESOURCE_EXHAUSTED"
	ErrInternalError    ErrorCode = "INTERNAL_ERROR"
)

// RequestEnvelope is the top-level contract consumed via STDIN
type RequestEnvelope struct {
	RequestID string                 `json:"requestId"`
	Action    ActionType             `json:"action"`
	TimeoutMs int                    `json:"timeoutMs"`
	Retries   int                    `json:"retries"`
	Target    *SnmpTarget            `json:"target,omitempty"`
	Params    *RequestParams         `json:"params,omitempty"`
}

// RequestParams holds operation-specific configuration options
type RequestParams struct {
	OIDs           []string       `json:"oids,omitempty"`
	NonRepeaters   int            `json:"nonRepeaters,omitempty"`
	MaxRepetitions int            `json:"maxRepetitions,omitempty"`
	SetVariables   []SetVariable  `json:"setVariables,omitempty"`
	PollIntervalMs int            `json:"pollIntervalMs,omitempty"`
	IPRange        string         `json:"ipRange,omitempty"`
	Communities    []string       `json:"communities,omitempty"`
	MibFilePath    string         `json:"mibFilePath,omitempty"`
	MibContent     string         `json:"mibContent,omitempty"`
	ParentOID      string         `json:"parentOid,omitempty"`
	Query          string         `json:"query,omitempty"`
	Limit          int            `json:"limit,omitempty"`
	Concurrency    int            `json:"concurrency,omitempty"`
	ReachableOnly  bool           `json:"reachableOnly,omitempty"`
}

// ResponseEnvelope is the single JSON envelope emitted via STDOUT for CLI operations
type ResponseEnvelope struct {
	RequestID       string          `json:"requestId"`
	Status          ResponseStatus  `json:"status"`
	ExecutionTimeMs int64           `json:"executionTimeMs"`
	Data            any             `json:"data,omitempty"`
	Error           *SnmpError      `json:"error,omitempty"`
}

// SnmpError provides structured error reporting across the process boundary
type SnmpError struct {
	Code    ErrorCode `json:"code"`
	Message string    `json:"message"`
	Details string    `json:"details,omitempty"`
}

// StreamMetric is emitted line-by-line during STREAM_POLL operations
type StreamMetric struct {
	StreamType     string `json:"streamType"` // Always "METRIC"
	Timestamp      int64  `json:"timestamp"`  // Epoch ms
	OID            string `json:"oid"`
	Name           string `json:"name,omitempty"`
	Type           string `json:"type"`
	Value          any    `json:"value"`
	FormattedValue string `json:"formattedValue,omitempty"`
}

// TrapEvent is emitted line-by-line during LISTEN_TRAPS operations
type TrapEvent struct {
	StreamType   string       `json:"streamType"` // Always "TRAP"
	Timestamp    int64        `json:"timestamp"`  // Epoch ms
	SourceIP     string       `json:"sourceIp"`
	Version      string       `json:"version"` // "v1", "v2c", "v3"
	Enterprise   string       `json:"enterprise,omitempty"`
	GenericTrap  int          `json:"genericTrap,omitempty"`
	SpecificTrap int          `json:"specificTrap,omitempty"`
	TrapOID      string       `json:"trapOid,omitempty"`
	TrapName     string       `json:"trapName,omitempty"`
	Variables    []SnmpMetric `json:"variables"`
}
