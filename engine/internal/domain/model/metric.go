package model

// SnmpMetric represents a single retrieved OID-value binding with metadata
type SnmpMetric struct {
	OID            string `json:"oid"`
	Name           string `json:"name,omitempty"`
	Type           string `json:"type"`
	Value          any    `json:"value"`
	FormattedValue string `json:"formattedValue,omitempty"`
}

// SetVariable defines a target OID, ASN.1 type, and value to mutate in an SNMP_SET operation
type SetVariable struct {
	OID   string `json:"oid"`
	Type  string `json:"type"` // e.g. "Integer", "OctetString", "IPAddress"
	Value any    `json:"value"`
}
