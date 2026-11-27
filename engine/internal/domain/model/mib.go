package model

// MibEnumValue represents a named integer enumeration inside a MIB object syntax.
type MibEnumValue struct {
	Label string `json:"label"`
	Value int64  `json:"value"`
}

// MibNode represents a compiled MIB OID node indexed strictly by numeric OID.
type MibNode struct {
	OID         string         `json:"oid"`
	ParentOID   string         `json:"parentOid,omitempty"`
	Arc         uint32         `json:"arc"`
	Name        string         `json:"name"`
	Module      string         `json:"module,omitempty"`
	Kind        string         `json:"kind,omitempty"`
	Access      string         `json:"access,omitempty"`
	Status      string         `json:"status,omitempty"`
	Syntax      string         `json:"syntax,omitempty"`
	Units       string         `json:"units,omitempty"`
	Hint        string         `json:"hint,omitempty"`
	Description string         `json:"description,omitempty"`
	Enums       []MibEnumValue `json:"enums,omitempty"`
	Children    []string       `json:"children,omitempty"`
}

// MibModuleSummary describes a loaded MIB module.
type MibModuleSummary struct {
	Name         string `json:"name"`
	OID          string `json:"oid,omitempty"`
	Description  string `json:"description,omitempty"`
	Organization string `json:"organization,omitempty"`
	NodeCount    int    `json:"nodeCount"`
	BuiltIn      bool   `json:"builtIn"`
}

// CompiledMibStore is the pre-compiled structural snapshot baked into the Go binary via go:embed.
type CompiledMibStore struct {
	Modules []MibModuleSummary  `json:"modules"`
	Nodes   map[string]*MibNode `json:"nodes"` // Primary key: numeric OID (e.g. "1.3.6.1.2.1.1.1")
}

// MibLookupResult pairs a resolved MIB node with any trailing instance suffix (e.g. ".0" or ".1").
type MibLookupResult struct {
	RequestedOID string   `json:"requestedOid"`
	MatchedOID   string   `json:"matchedOid"`
	Suffix       string   `json:"suffix,omitempty"`
	FullName     string   `json:"fullName"`
	Node         *MibNode `json:"node"`
}

// ParsedMibOutput is returned by PARSE_MIB when validating and compiling an uploaded MIB file.
type ParsedMibOutput struct {
	ModuleName   string             `json:"moduleName"`
	OID          string             `json:"oid,omitempty"`
	Description  string             `json:"description,omitempty"`
	Organization string             `json:"organization,omitempty"`
	NodeCount    int                `json:"nodeCount"`
	Nodes        []*MibNode         `json:"nodes"`
	Diagnostics  []string           `json:"diagnostics,omitempty"`
}
