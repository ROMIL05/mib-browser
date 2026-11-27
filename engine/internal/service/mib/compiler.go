package mib

import (
	"context"
	"fmt"
	"os"
	"sort"
	"strings"

	"github.com/golangsnmp/gomib"
	gomibmodel "github.com/golangsnmp/gomib/mib"
	"snmp-engine/internal/domain/model"
)

// CompileFromSources parses MIB sources using gomib in ResolverPermissive mode
// and produces a CompiledMibStore strictly indexed by numeric OID.
func CompileFromSources(ctx context.Context, sources []gomib.Source, moduleFilter []string) (*model.CompiledMibStore, []string, error) {
	if len(sources) == 0 {
		return nil, nil, fmt.Errorf("at least one MIB source is required")
	}

	opts := []gomib.LoadOption{
		gomib.WithSource(sources...),
		gomib.WithResolverStrictness(gomibmodel.ResolverPermissive),
		gomib.WithDiagnosticConfig(gomibmodel.DefaultConfig()),
	}
	if len(moduleFilter) > 0 {
		opts = append(opts, gomib.WithModules(moduleFilter...))
	}

	loaded, err := gomib.Load(ctx, opts...)
	if err != nil {
		return nil, nil, fmt.Errorf("gomib load failed: %w", err)
	}

	var diags []string
	for _, d := range loaded.Diagnostics() {
		if d.Severity <= gomibmodel.SeverityWarning {
			diags = append(diags, d.String())
		}
	}

	store := buildCompiledStore(loaded, nil)
	return store, diags, nil
}

// ParseUploadedFile parses a single custom MIB file (resolved against base/system modules)
// using ResolverPermissive mode and returns its structured metadata and nodes.
func ParseUploadedFile(ctx context.Context, filePath string) (*model.ParsedMibOutput, error) {
	rawBytes, err := os.ReadFile(filePath)
	if err != nil {
		return nil, fmt.Errorf("failed to read MIB file: %w", err)
	}

	moduleNames := gomib.ScanModuleNames(rawBytes)
	if len(moduleNames) == 0 {
		return nil, fmt.Errorf("no valid SMIv1/SMIv2 module definitions found in uploaded file")
	}
	targetModuleName := moduleNames[0]

	fileSrc, err := gomib.File(filePath)
	if err != nil {
		return nil, fmt.Errorf("invalid MIB file source: %w", err)
	}

	sources := []gomib.Source{fileSrc}
	// Include OS system MIB paths if available so custom vendor MIBs can resolve RFC imports
	sources = append(sources, gomib.DiscoverSystemSources()...)

	opts := []gomib.LoadOption{
		gomib.WithSource(sources...),
		gomib.WithModules(targetModuleName),
		gomib.WithResolverStrictness(gomibmodel.ResolverPermissive),
		gomib.WithDiagnosticConfig(gomibmodel.DefaultConfig()),
	}

	loaded, err := gomib.Load(ctx, opts...)
	if err != nil {
		return nil, fmt.Errorf("MIB compilation failed: %w", err)
	}

	var diags []string
	for _, d := range loaded.Diagnostics() {
		if d.Severity <= gomibmodel.SeverityError {
			diags = append(diags, fmt.Sprintf("[%s] %s", d.Module, d.Message))
		}
	}

	mod := loaded.Module(targetModuleName)
	if mod == nil {
		return nil, fmt.Errorf("module '%s' failed to resolve", targetModuleName)
	}

	store := buildCompiledStore(loaded, map[string]bool{targetModuleName: true})

	nodes := make([]*model.MibNode, 0, len(store.Nodes))
	for _, n := range store.Nodes {
		nodes = append(nodes, n)
	}
	sort.Slice(nodes, func(i, j int) bool {
		return compareNumericOIDs(nodes[i].OID, nodes[j].OID) < 0
	})

	modOID := ""
	if len(mod.OID()) > 0 {
		modOID = mod.OID().String()
	}

	return &model.ParsedMibOutput{
		ModuleName:   mod.Name(),
		OID:          modOID,
		Description:  strings.TrimSpace(mod.Description()),
		Organization: strings.TrimSpace(mod.Organization()),
		NodeCount:    len(nodes),
		Nodes:        nodes,
		Diagnostics:  diags,
	}, nil
}

func buildCompiledStore(loaded *gomibmodel.Mib, onlyModules map[string]bool) *model.CompiledMibStore {
	nodesMap := make(map[string]*model.MibNode)
	moduleCounts := make(map[string]int)

	for nd := range loaded.Root().Descendants() {
		oidStr := nd.OID().String()
		if oidStr == "" {
			continue
		}

		modName := ""
		if nd.Module() != nil {
			modName = nd.Module().Name()
		}

		if onlyModules != nil && !onlyModules[modName] {
			continue
		}

		parentOID := ""
		if nd.Parent() != nil && !nd.Parent().IsRoot() {
			parentOID = nd.Parent().OID().String()
		}

		name := nd.Name()
		if name == "" {
			name = oidStr
		}

		compiledNode := &model.MibNode{
			OID:         oidStr,
			ParentOID:   parentOID,
			Arc:         nd.Arc(),
			Name:        name,
			Module:      modName,
			Kind:        nd.Kind().String(),
			Description: strings.TrimSpace(nd.Description()),
		}

		if obj := nd.Object(); obj != nil {
			compiledNode.Access = obj.Access().String()
			compiledNode.Status = obj.Status().String()
			compiledNode.Units = obj.Units()
			compiledNode.Hint = obj.EffectiveDisplayHint()
			if compiledNode.Description == "" {
				compiledNode.Description = strings.TrimSpace(obj.Description())
			}
			if obj.Type() != nil {
				tName := obj.Type().Name()
				if tName == "" {
					tName = obj.Type().EffectiveBase().String()
				}
				compiledNode.Syntax = tName
			}
			for _, ev := range obj.EffectiveEnums() {
				compiledNode.Enums = append(compiledNode.Enums, model.MibEnumValue{
					Label: ev.Label,
					Value: ev.Value,
				})
			}
		} else if notif := nd.Notification(); notif != nil {
			compiledNode.Status = notif.Status().String()
			if compiledNode.Description == "" {
				compiledNode.Description = strings.TrimSpace(notif.Description())
			}
		}

		if onlyModules == nil {
			for _, child := range nd.Children() {
				if childOID := child.OID().String(); childOID != "" {
					compiledNode.Children = append(compiledNode.Children, childOID)
				}
			}
		}

		nodesMap[oidStr] = compiledNode
		if modName != "" {
			moduleCounts[modName]++
		}
	}

	var modules []model.MibModuleSummary
	for _, mod := range loaded.Modules() {
		if onlyModules != nil && !onlyModules[mod.Name()] {
			continue
		}
		modOID := ""
		if len(mod.OID()) > 0 {
			modOID = mod.OID().String()
		}
		modules = append(modules, model.MibModuleSummary{
			Name:         mod.Name(),
			OID:          modOID,
			Description:  strings.TrimSpace(mod.Description()),
			Organization: strings.TrimSpace(mod.Organization()),
			NodeCount:    moduleCounts[mod.Name()],
			BuiltIn:      onlyModules == nil,
		})
	}
	sort.Slice(modules, func(i, j int) bool {
		return modules[i].Name < modules[j].Name
	})

	return &model.CompiledMibStore{
		Modules: modules,
		Nodes:   nodesMap,
	}
}
