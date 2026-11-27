package mib

import (
	"os"
	"path/filepath"
	"testing"
)

func TestEmbeddedMibLookupAndSearch(t *testing.T) {
	svc, err := NewMibService()
	if err != nil {
		t.Fatalf("NewMibService failed: %v", err)
	}

	modules := svc.ListModules()
	if len(modules) == 0 {
		t.Fatalf("Expected pre-compiled embedded modules, got 0")
	}

	// 1. Test exact & instance OID lookup (sysDescr.0)
	res, ok := svc.LookupOID("1.3.6.1.2.1.1.1.0")
	if !ok {
		t.Fatalf("Expected sysDescr.0 to resolve")
	}
	if res.FullName != "sysDescr.0" || res.Node.Module != "SNMPv2-MIB" {
		t.Fatalf("Unexpected sysDescr lookup: %+v", res)
	}

	// 2. Test enum lookup (IF-MIB::ifOperStatus = up(1))
	enumLabel := svc.ResolveEnumLabel("1.3.6.1.2.1.2.2.1.8.5", 1)
	if enumLabel != "up(1)" {
		t.Fatalf("Expected 'up(1)', got '%s'", enumLabel)
	}

	// 3. Test symbol name lookup
	byName, ok := svc.LookupByName("IF-MIB::ifInOctets")
	if !ok || byName.MatchedOID != "1.3.6.1.2.1.2.2.1.10" {
		t.Fatalf("Unexpected LookupByName result: %+v (ok=%v)", byName, ok)
	}

	// 4. Test tree navigation (system group 1.3.6.1.2.1.1)
	children := svc.GetChildren("1.3.6.1.2.1.1")
	if len(children) < 5 {
		t.Fatalf("Expected system group children >= 5, got %d", len(children))
	}

	// 5. Test substring search
	matches := svc.Search("ifInOctets", 10)
	if len(matches) == 0 || matches[0].OID != "1.3.6.1.2.1.2.2.1.10" {
		t.Fatalf("Unexpected search results: %+v", matches)
	}
}

func TestParseCustomUploadedMibPermissive(t *testing.T) {
	svc, err := NewMibService()
	if err != nil {
		t.Fatalf("NewMibService failed: %v", err)
	}

	customMib := `ACME-ENTERPRISE-MIB DEFINITIONS ::= BEGIN

IMPORTS
    MODULE-IDENTITY, OBJECT-TYPE, Integer32, enterprises
        FROM SNMPv2-SMI
    DisplayString
        FROM SNMPv2-TC;

acmeModule MODULE-IDENTITY
    LAST-UPDATED "202611260000Z"
    ORGANIZATION "Acme Corp"
    CONTACT-INFO "noc@acme.example"
    DESCRIPTION  "Custom enterprise MIB for testing."
    ::= { enterprises 99999 }

acmeSystem OBJECT IDENTIFIER ::= { acmeModule 1 }

acmeDeviceHealth OBJECT-TYPE
    SYNTAX      INTEGER { ok(1), degraded(2), critical(3) }
    MAX-ACCESS  read-only
    STATUS      current
    DESCRIPTION "Overall health state of the Acme device."
    ::= { acmeSystem 1 }

acmeFirmwareVersion OBJECT-TYPE
    SYNTAX      DisplayString
    MAX-ACCESS  read-only
    STATUS      current
    DESCRIPTION "Running firmware version."
    ::= { acmeSystem 2 }

END
`
	tmpPath := filepath.Join(t.TempDir(), "ACME-ENTERPRISE-MIB.mib")
	if err := os.WriteFile(tmpPath, []byte(customMib), 0644); err != nil {
		t.Fatal(err)
	}

	parsed, snmpErr := svc.ParseMibFile(tmpPath, 5000)
	if snmpErr != nil {
		t.Fatalf("ParseMibFile failed: %+v", snmpErr)
	}
	if parsed.ModuleName != "ACME-ENTERPRISE-MIB" {
		t.Fatalf("Expected module ACME-ENTERPRISE-MIB, got %s", parsed.ModuleName)
	}
	if parsed.NodeCount < 3 {
		t.Fatalf("Expected >= 3 parsed nodes, got %d", parsed.NodeCount)
	}

	foundHealth := false
	for _, n := range parsed.Nodes {
		if n.OID == "1.3.6.1.4.1.99999.1.1" && n.Name == "acmeDeviceHealth" && len(n.Enums) == 3 {
			foundHealth = true
		}
	}
	if !foundHealth {
		t.Fatalf("Expected resolved enterprise node 1.3.6.1.4.1.99999.1.1 (acmeDeviceHealth), got %+v", parsed.Nodes)
	}
}
