package main

import (
	"bytes"
	"context"
	"encoding/gob"
	"flag"
	"fmt"
	"os"
	"path/filepath"

	"github.com/golangsnmp/gomib"
	mibsvc "snmp-engine/internal/service/mib"
)

func main() {
	outPath := flag.String("out", "data/mibs/compiled_mibs.gob", "Output path for compiled embedded MIB store")
	flag.Parse()

	// Discover standard RFC MIB sources on the build host (or explicit directories)
	var sources []gomib.Source
	candidateDirs := []string{
		"/usr/share/snmp/mibs/ietf",
		"/usr/share/snmp/mibs/iana",
		"/usr/share/snmp/mibs",
	}
	for _, dir := range candidateDirs {
		if info, err := os.Stat(dir); err == nil && info.IsDir() {
			if src, err := gomib.Dir(dir); err == nil {
				sources = append(sources, src)
			}
		}
	}

	if len(sources) == 0 {
		fmt.Fprintln(os.Stderr, "No standard MIB directories found; compiling gomib base modules only")
		sources = gomib.DiscoverSystemSources()
	}

	// Curated core standard SMIv1/SMIv2 enterprise & network RFC MIBs
	standardModules := []string{
		"SNMPv2-SMI",
		"SNMPv2-TC",
		"SNMPv2-CONF",
		"SNMPv2-MIB",
		"RFC1213-MIB",
		"IANAifType-MIB",
		"IF-MIB",
		"INET-ADDRESS-MIB",
		"IP-MIB",
		"TCP-MIB",
		"UDP-MIB",
		"HOST-RESOURCES-MIB",
		"HOST-RESOURCES-TYPES",
	}

	store, _, err := mibsvc.CompileFromSources(context.Background(), sources, standardModules)
	if err != nil {
		fmt.Fprintf(os.Stderr, "Failed to compile standard MIBs: %v\n", err)
		os.Exit(1)
	}

	var buf bytes.Buffer
	if err := gob.NewEncoder(&buf).Encode(store); err != nil {
		fmt.Fprintf(os.Stderr, "Failed to gob-encode compiled MIBs: %v\n", err)
		os.Exit(1)
	}

	if err := os.MkdirAll(filepath.Dir(*outPath), 0755); err != nil {
		fmt.Fprintf(os.Stderr, "Failed to create output directory: %v\n", err)
		os.Exit(1)
	}
	if err := os.WriteFile(*outPath, buf.Bytes(), 0644); err != nil {
		fmt.Fprintf(os.Stderr, "Failed to write %s: %v\n", *outPath, err)
		os.Exit(1)
	}

	fmt.Printf("Compiled %d MIB modules and %d numeric OID nodes into %s (%d bytes)\n",
		len(store.Modules), len(store.Nodes), *outPath, buf.Len())
}
