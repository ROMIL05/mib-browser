package mib

import (
	"bytes"
	"context"
	"encoding/gob"
	"fmt"
	"sort"
	"strconv"
	"strings"
	"time"

	"snmp-engine/data"
	"snmp-engine/internal/domain/model"
)

// MibService provides O(1) in-memory MIB lookups from the embedded compiled store
// as well as on-demand custom MIB file compilation via gomib.
type MibService struct {
	modules []model.MibModuleSummary
	byOID   map[string]*model.MibNode // Primary key: numeric OID
	roots   []string                  // Top-level OIDs without parent
}

// NewMibService decodes the embedded pre-compiled MIB dictionary from memory (zero disk I/O).
func NewMibService() (*MibService, error) {
	if len(data.CompiledMibsGob) == 0 {
		return &MibService{
			byOID: make(map[string]*model.MibNode),
		}, nil
	}

	var store model.CompiledMibStore
	if err := gob.NewDecoder(bytes.NewReader(data.CompiledMibsGob)).Decode(&store); err != nil {
		return nil, fmt.Errorf("failed to decode embedded MIB store: %w", err)
	}

	if store.Nodes == nil {
		store.Nodes = make(map[string]*model.MibNode)
	}

	var roots []string
	for oid, nd := range store.Nodes {
		if nd.ParentOID == "" {
			roots = append(roots, oid)
		}
	}
	sort.Slice(roots, func(i, j int) bool {
		return compareNumericOIDs(roots[i], roots[j]) < 0
	})

	return &MibService{
		modules: store.Modules,
		byOID:   store.Nodes,
		roots:   roots,
	}, nil
}

// LookupOID performs O(1) exact or longest-prefix OID resolution.
// Example: "1.3.6.1.2.1.1.1.0" -> node "1.3.6.1.2.1.1.1" (sysDescr) with suffix "0" and fullName "sysDescr.0".
func (s *MibService) LookupOID(rawOID string) (*model.MibLookupResult, bool) {
	oid := strings.TrimPrefix(strings.TrimSpace(rawOID), ".")
	if oid == "" {
		return nil, false
	}

	// 1. O(1) Exact match
	if node, ok := s.byOID[oid]; ok {
		return &model.MibLookupResult{
			RequestedOID: oid,
			MatchedOID:   oid,
			FullName:     node.Name,
			Node:         node,
		}, true
	}

	// 2. Fallback longest prefix walk by stripping trailing arcs
	curr := oid
	for {
		idx := strings.LastIndexByte(curr, '.')
		if idx <= 0 {
			break
		}
		prefix := curr[:idx]
		if node, ok := s.byOID[prefix]; ok {
			suffix := oid[len(prefix)+1:]
			return &model.MibLookupResult{
				RequestedOID: oid,
				MatchedOID:   prefix,
				Suffix:       suffix,
				FullName:     node.Name + "." + suffix,
				Node:         node,
			}, true
		}
		curr = prefix
	}

	return nil, false
}

// LookupByName finds the first exact symbol match (case-insensitive) or module::symbol match.
func (s *MibService) LookupByName(symbol string) (*model.MibLookupResult, bool) {
	query := strings.TrimSpace(symbol)
	if query == "" {
		return nil, false
	}

	targetModule := ""
	targetName := query
	if parts := strings.SplitN(query, "::", 2); len(parts) == 2 {
		targetModule = parts[0]
		targetName = parts[1]
	}

	for _, nd := range s.byOID {
		if !strings.EqualFold(nd.Name, targetName) {
			continue
		}
		if targetModule != "" && !strings.EqualFold(nd.Module, targetModule) {
			continue
		}
		return &model.MibLookupResult{
			RequestedOID: nd.OID,
			MatchedOID:   nd.OID,
			FullName:     nd.Name,
			Node:         nd,
		}, true
	}
	return nil, false
}

// ResolveEnumLabel translates a numeric enum value into "label(val)" if defined in the MIB.
func (s *MibService) ResolveEnumLabel(rawOID string, value int64) string {
	res, ok := s.LookupOID(rawOID)
	if !ok || res.Node == nil || len(res.Node.Enums) == 0 {
		return ""
	}
	for _, ev := range res.Node.Enums {
		if ev.Value == value {
			return fmt.Sprintf("%s(%d)", ev.Label, ev.Value)
		}
	}
	return ""
}

// GetChildren returns direct sorted child nodes of parentOid (or top-level root nodes if empty).
func (s *MibService) GetChildren(parentOid string) []*model.MibNode {
	cleanParent := strings.TrimPrefix(strings.TrimSpace(parentOid), ".")
	if cleanParent == "" {
		out := make([]*model.MibNode, 0, len(s.roots))
		for _, r := range s.roots {
			if nd, ok := s.byOID[r]; ok {
				out = append(out, nd)
			}
		}
		return out
	}

	parentNode, ok := s.byOID[cleanParent]
	if !ok || len(parentNode.Children) == 0 {
		return []*model.MibNode{}
	}

	children := make([]*model.MibNode, 0, len(parentNode.Children))
	for _, childOID := range parentNode.Children {
		if childNode, exists := s.byOID[childOID]; exists {
			children = append(children, childNode)
		}
	}
	return children
}

// Search performs case-insensitive substring matching across OID, Name, and Module.
func (s *MibService) Search(query string, limit int) []*model.MibNode {
	q := strings.ToLower(strings.TrimSpace(query))
	if q == "" {
		return []*model.MibNode{}
	}
	if limit <= 0 || limit > 200 {
		limit = 50
	}

	matches := make([]*model.MibNode, 0)
	for _, nd := range s.byOID {
		if strings.Contains(strings.ToLower(nd.Name), q) ||
			strings.HasPrefix(nd.OID, q) ||
			strings.Contains(strings.ToLower(nd.Module), q) {
			matches = append(matches, nd)
		}
	}

	sort.Slice(matches, func(i, j int) bool {
		// Prioritize exact name/prefix matches
		iExact := strings.EqualFold(matches[i].Name, q)
		jExact := strings.EqualFold(matches[j].Name, q)
		if iExact != jExact {
			return iExact
		}
		return compareNumericOIDs(matches[i].OID, matches[j].OID) < 0
	})

	if len(matches) > limit {
		return matches[:limit]
	}
	return matches
}

// ListModules returns metadata for all compiled built-in MIB modules.
func (s *MibService) ListModules() []model.MibModuleSummary {
	out := make([]model.MibModuleSummary, len(s.modules))
	copy(out, s.modules)
	return out
}

// ParseMibFile validates and compiles an uploaded MIB file using gomib in ResolverPermissive mode.
func (s *MibService) ParseMibFile(filePath string, timeoutMs int) (*model.ParsedMibOutput, *model.SnmpError) {
	if strings.TrimSpace(filePath) == "" {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "mibFilePath is required for PARSE_MIB",
		}
	}
	if timeoutMs <= 0 {
		timeoutMs = 10000
	}

	ctx, cancel := context.WithTimeout(context.Background(), time.Duration(timeoutMs)*time.Millisecond)
	defer cancel()

	out, err := ParseUploadedFile(ctx, filePath)
	if err != nil {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "Failed to parse MIB file",
			Details: err.Error(),
		}
	}
	return out, nil
}

func compareNumericOIDs(a, b string) int {
	pa := strings.Split(strings.TrimPrefix(a, "."), ".")
	pb := strings.Split(strings.TrimPrefix(b, "."), ".")
	n := len(pa)
	if len(pb) < n {
		n = len(pb)
	}
	for i := 0; i < n; i++ {
		va, _ := strconv.Atoi(pa[i])
		vb, _ := strconv.Atoi(pb[i])
		if va != vb {
			if va < vb {
				return -1
			}
			return 1
		}
	}
	if len(pa) < len(pb) {
		return -1
	}
	if len(pa) > len(pb) {
		return 1
	}
	return 0
}
