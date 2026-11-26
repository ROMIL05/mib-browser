package model

// SnmpVersion represents supported SNMP protocol versions
type SnmpVersion string

const (
	Version1  SnmpVersion = "v1"
	Version2c SnmpVersion = "v2c"
	Version3  SnmpVersion = "v3"
)

// SecurityLevel represents SNMPv3 security levels
type SecurityLevel string

const (
	NoAuthNoPriv SecurityLevel = "NoAuthNoPriv"
	AuthNoPriv   SecurityLevel = "AuthNoPriv"
	AuthPriv     SecurityLevel = "AuthPriv"
)

// SnmpTarget models an SNMP agent's network and authentication attributes
type SnmpTarget struct {
	Host      string      `json:"host"`
	Port      uint16      `json:"port"`
	Version   SnmpVersion `json:"version"`
	Community string      `json:"community,omitempty"` // For v1 and v2c
	V3        *V3Config   `json:"v3,omitempty"`        // For v3
}

// V3Config encapsulates USM credentials and algorithms for SNMPv3
type V3Config struct {
	SecurityName string        `json:"securityName"`
	SecurityLevel SecurityLevel `json:"securityLevel"`
	AuthProtocol  string        `json:"authProtocol,omitempty"` // MD5, SHA, SHA256, etc.
	AuthPassword  string        `json:"authPassword,omitempty"`
	PrivProtocol  string        `json:"privProtocol,omitempty"` // DES, AES128, AES256, etc.
	PrivPassword  string        `json:"privPassword,omitempty"`
	ContextName   string        `json:"contextName,omitempty"`
	EngineID      string        `json:"engineId,omitempty"`
}
