package snmp

import (
	"net"
	"testing"
	"time"

	"github.com/gosnmp/gosnmp"
	"snmp-engine/internal/domain/model"
)

type stubTableResolver struct {
	nodes map[string]*model.MibNode
}

func (r *stubTableResolver) LookupOID(oid string) (*model.MibLookupResult, bool) {
	if n, ok := r.nodes[oid]; ok {
		return &model.MibLookupResult{RequestedOID: oid, MatchedOID: oid, FullName: n.Name, Node: n}, true
	}
	// Strip last sub-identifier as index suffix
	for i := len(oid) - 1; i > 0; i-- {
		if oid[i] == '.' {
			prefix := oid[:i]
			if n, ok := r.nodes[prefix]; ok {
				suffix := oid[i+1:]
				return &model.MibLookupResult{
					RequestedOID: oid,
					MatchedOID:   prefix,
					Suffix:       suffix,
					FullName:     n.Name + "." + suffix,
					Node:         n,
				}, true
			}
		}
	}
	return nil, false
}

func (r *stubTableResolver) LookupByName(symbol string) (*model.MibLookupResult, bool) {
	for oid, n := range r.nodes {
		if n.Name == symbol {
			return &model.MibLookupResult{RequestedOID: symbol, MatchedOID: oid, FullName: n.Name, Node: n}, true
		}
	}
	return nil, false
}

func TestExpandIPTargets(t *testing.T) {
	cidrHosts, err := ExpandIPTargets("192.168.10.0/30")
	if err != nil {
		t.Fatalf("ExpandIPTargets CIDR failed: %+v", err)
	}
	if len(cidrHosts) != 2 || cidrHosts[0] != "192.168.10.1" || cidrHosts[1] != "192.168.10.2" {
		t.Fatalf("Unexpected /30 hosts: %+v", cidrHosts)
	}

	rangeHosts, err := ExpandIPTargets("10.0.0.1-3, 10.0.0.10-10.0.0.11")
	if err != nil {
		t.Fatalf("ExpandIPTargets range failed: %+v", err)
	}
	if len(rangeHosts) != 5 || rangeHosts[0] != "10.0.0.1" || rangeHosts[4] != "10.0.0.11" {
		t.Fatalf("Unexpected range hosts: %+v", rangeHosts)
	}

	if _, err := ExpandIPTargets("10.0.0.0/16"); err == nil {
		t.Fatalf("Expected oversized /16 CIDR to be rejected")
	}
}

func TestGetTablePivotWithMibAndFallback(t *testing.T) {
	agent := startMockAgent(t)
	defer agent.stop()

	agent.mu.Lock()
	// Populate mock IF-MIB::ifTable rows (indexes 1 and 2)
	agent.mib[".1.3.6.1.2.1.2.2.1.1.1"] = gosnmp.SnmpPDU{Name: ".1.3.6.1.2.1.2.2.1.1.1", Type: gosnmp.Integer, Value: 1}
	agent.mib[".1.3.6.1.2.1.2.2.1.1.2"] = gosnmp.SnmpPDU{Name: ".1.3.6.1.2.1.2.2.1.1.2", Type: gosnmp.Integer, Value: 2}
	agent.mib[".1.3.6.1.2.1.2.2.1.2.1"] = gosnmp.SnmpPDU{Name: ".1.3.6.1.2.1.2.2.1.2.1", Type: gosnmp.OctetString, Value: []byte("lo")}
	agent.mib[".1.3.6.1.2.1.2.2.1.2.2"] = gosnmp.SnmpPDU{Name: ".1.3.6.1.2.1.2.2.1.2.2", Type: gosnmp.OctetString, Value: []byte("eth0")}
	agent.mib[".1.3.6.1.2.1.2.2.1.8.1"] = gosnmp.SnmpPDU{Name: ".1.3.6.1.2.1.2.2.1.8.1", Type: gosnmp.Integer, Value: 1}
	agent.mib[".1.3.6.1.2.1.2.2.1.8.2"] = gosnmp.SnmpPDU{Name: ".1.3.6.1.2.1.2.2.1.8.2", Type: gosnmp.Integer, Value: 2}
	// Unknown custom enterprise table without resolver coverage
	agent.mib[".1.3.6.1.4.1.55555.1.1.1.1"] = gosnmp.SnmpPDU{Name: ".1.3.6.1.4.1.55555.1.1.1.1", Type: gosnmp.OctetString, Value: []byte("slot-A")}
	agent.mib[".1.3.6.1.4.1.55555.1.1.2.1"] = gosnmp.SnmpPDU{Name: ".1.3.6.1.4.1.55555.1.1.2.1", Type: gosnmp.Integer, Value: 42}
	agent.mu.Unlock()

	resolver := &stubTableResolver{
		nodes: map[string]*model.MibNode{
			"1.3.6.1.2.1.2.2":     {OID: "1.3.6.1.2.1.2.2", Name: "ifTable", Kind: "table", Children: []string{"1.3.6.1.2.1.2.2.1"}},
			"1.3.6.1.2.1.2.2.1":   {OID: "1.3.6.1.2.1.2.2.1", Name: "ifEntry", Kind: "row"},
			"1.3.6.1.2.1.2.2.1.1": {OID: "1.3.6.1.2.1.2.2.1.1", Name: "ifIndex", Kind: "column", Syntax: "InterfaceIndex"},
			"1.3.6.1.2.1.2.2.1.2": {OID: "1.3.6.1.2.1.2.2.1.2", Name: "ifDescr", Kind: "column", Syntax: "DisplayString"},
			"1.3.6.1.2.1.2.2.1.8": {OID: "1.3.6.1.2.1.2.2.1.8", Name: "ifOperStatus", Kind: "column", Syntax: "INTEGER"},
		},
	}

	svc := NewSnmpService()
	tbl, err := svc.GetTable(targetFor(agent.port), "ifTable", 2000, 1, resolver, nil)
	if err != nil {
		t.Fatalf("GetTable(ifTable) failed: %+v", err)
	}
	if tbl.TableOID != "1.3.6.1.2.1.2.2" || tbl.RowCount != 2 || tbl.ColumnCount != 3 {
		t.Fatalf("Unexpected ifTable summary: %+v", tbl)
	}
	if tbl.Rows[0].Index != "1" || tbl.Rows[0].Cells["ifDescr"].Value != "lo" {
		t.Fatalf("Unexpected first row: %+v", tbl.Rows[0])
	}
	if tbl.Rows[1].Index != "2" || tbl.Rows[1].Cells["ifDescr"].Value != "eth0" {
		t.Fatalf("Unexpected second row: %+v", tbl.Rows[1])
	}

	rawTbl, err := svc.GetTable(targetFor(agent.port), "1.3.6.1.4.1.55555.1", 2000, 1, resolver, nil)
	if err != nil {
		t.Fatalf("GetTable(custom) failed: %+v", err)
	}
	if rawTbl.RowCount != 1 || rawTbl.ColumnCount != 2 || rawTbl.Rows[0].Cells["col_1"].Value != "slot-A" {
		t.Fatalf("Unexpected raw table fallback: %+v", rawTbl)
	}
}

func TestScanSubnetAndCheckCredentials(t *testing.T) {
	conn, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("failed to bind community agent: %v", err)
	}
	defer conn.Close()
	port := uint16(conn.LocalAddr().(*net.UDPAddr).Port)

	// Responder only answers community == "secret-ro" (simulating real SNMP silent drop)
	go func() {
		decoder := &gosnmp.GoSNMP{}
		buf := make([]byte, 4096)
		for {
			n, addr, rErr := conn.ReadFrom(buf)
			if rErr != nil {
				return
			}
			req, dErr := decoder.SnmpDecodePacket(buf[:n])
			if dErr != nil || req.Community != "secret-ro" {
				continue
			}
			resp := &gosnmp.SnmpPacket{
				Version:   req.Version,
				Community: req.Community,
				PDUType:   gosnmp.GetResponse,
				RequestID: req.RequestID,
			}
			for _, v := range req.Variables {
				switch v.Name {
				case ".1.3.6.1.2.1.1.1.0":
					resp.Variables = append(resp.Variables, gosnmp.SnmpPDU{Name: v.Name, Type: gosnmp.OctetString, Value: []byte("Secure-Core-Switch")})
				case ".1.3.6.1.2.1.1.5.0":
					resp.Variables = append(resp.Variables, gosnmp.SnmpPDU{Name: v.Name, Type: gosnmp.OctetString, Value: []byte("core-sw-01")})
				default:
					resp.Variables = append(resp.Variables, gosnmp.SnmpPDU{Name: v.Name, Type: gosnmp.TimeTicks, Value: uint32(9900)})
				}
			}
			if out, mErr := resp.MarshalMsg(); mErr == nil {
				_, _ = conn.WriteTo(out, addr)
			}
		}
	}()

	svc := NewSnmpService()
	base := &model.SnmpTarget{Port: port, Version: model.Version2c}

	credRes, snmpErr := svc.CheckCredentials(base, "127.0.0.1", []string{"public", "secret-ro", "private"}, 250, 0, 2)
	if snmpErr != nil {
		t.Fatalf("CheckCredentials failed: %+v", snmpErr)
	}
	if credRes.MatchedHosts != 1 || credRes.Hosts[0].PrimaryCommunity != "secret-ro" {
		t.Fatalf("Unexpected credential check result: %+v", credRes)
	}
	if credRes.Hosts[0].SysName != "core-sw-01" {
		t.Fatalf("Expected sysName core-sw-01, got %v", credRes.Hosts[0].SysName)
	}

	// 1. ScanSubnet rejects empty OIDs (enforcing clear separation from PingRange)
	if _, emptyErr := svc.ScanSubnet(base, "127.0.0.1", nil, 400, 0, 2, false, nil); emptyErr == nil {
		t.Fatalf("Expected ScanSubnet with empty OIDs to fail")
	}

	// 2. ScanSubnet fetches explicit OIDs
	base.Community = "secret-ro"
	scanRes, snmpErr := svc.ScanSubnet(base, "127.0.0.1", []string{"1.3.6.1.2.1.1.1.0", "1.3.6.1.2.1.1.5.0"}, 400, 0, 2, false, nil)
	if snmpErr != nil {
		t.Fatalf("ScanSubnet failed: %+v", snmpErr)
	}
	if scanRes.ReachableHosts != 1 || len(scanRes.Hosts[0].Metrics) != 2 {
		t.Fatalf("Unexpected scan summary: %+v", scanRes)
	}

	// 3. PingRange runs high-concurrency lightweight reachability sweep + reachableOnly filter
	start := time.Now()
	pingRes, pingErr := svc.PingRange(base, "127.0.0.1-127.0.0.64", 300, 0, 128, true)
	if pingErr != nil {
		t.Fatalf("PingRange failed: %+v", pingErr)
	}
	if pingRes.TotalHosts != 64 || pingRes.ReachableHosts != 1 || len(pingRes.Hosts) != 1 {
		t.Fatalf("Unexpected PingRange reachableOnly summary: total=%d reachable=%d len=%d",
			pingRes.TotalHosts, pingRes.ReachableHosts, len(pingRes.Hosts))
	}
	if pingRes.Hosts[0].SysName != "core-sw-01" || pingRes.Hosts[0].SysUpTimeFormatted == "" {
		t.Fatalf("Unexpected PingHostResult identity fields: %+v", pingRes.Hosts[0])
	}
	if time.Since(start) > 2*time.Second {
		t.Fatalf("Expected 64-host concurrent PingRange to finish quickly, took %v", time.Since(start))
	}

	// 4. Verify concurrency clamp safety bounds
	if clampConcurrency(5000, defaultPingConcurrency, 1000) != maxConcurrencyLimit {
		t.Fatalf("Expected concurrency clamped to %d for 1000 hosts", maxConcurrencyLimit)
	}
	if clampConcurrency(5000, defaultPingConcurrency, 254) != 254 {
		t.Fatalf("Expected concurrency capped to host count 254")
	}
}

func TestPingRange254BlackholeHostsSingleWave(t *testing.T) {
	// Single wildcard UDP socket silently drops every packet across 127.0.0.1..127.0.0.254
	blackhole, err := net.ListenPacket("udp4", "0.0.0.0:0")
	if err != nil {
		t.Fatalf("failed to bind blackhole UDP socket: %v", err)
	}
	defer blackhole.Close()
	go func() {
		buf := make([]byte, 512)
		for {
			if _, _, rErr := blackhole.ReadFrom(buf); rErr != nil {
				return
			}
		}
	}()

	port := uint16(blackhole.LocalAddr().(*net.UDPAddr).Port)
	svc := NewSnmpService()
	base := &model.SnmpTarget{Port: port, Version: model.Version2c, Community: "public"}

	start := time.Now()
	res, snmpErr := svc.PingRange(base, "127.0.0.0/24", 400, 0, 0, false)
	elapsed := time.Since(start)
	if snmpErr != nil {
		t.Fatalf("PingRange 254 blackhole hosts failed: %+v", snmpErr)
	}
	if res.TotalHosts != 254 || res.UnreachableHosts != 254 {
		t.Fatalf("Unexpected blackhole counts: total=%d unreachable=%d", res.TotalHosts, res.UnreachableHosts)
	}
	if elapsed > 1500*time.Millisecond {
		t.Fatalf("Expected 254 blackhole timeouts at default 256 concurrency to finish in ~400-700ms, took %v", elapsed)
	}
}
