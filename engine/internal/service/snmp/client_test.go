package snmp

import (
	"net"
	"sort"
	"strconv"
	"strings"
	"sync"
	"testing"

	"github.com/gosnmp/gosnmp"
	"snmp-engine/internal/domain/model"
)

// mockAgent is a real UDP SNMPv2c responder used to verify actual network PDU serialization & operations.
type mockAgent struct {
	conn net.PacketConn
	port uint16
	mu   sync.RWMutex
	mib  map[string]gosnmp.SnmpPDU
	quit chan struct{}
}

func startMockAgent(t *testing.T) *mockAgent {
	t.Helper()
	conn, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("failed to bind UDP mock agent: %v", err)
	}

	udpAddr := conn.LocalAddr().(*net.UDPAddr)
	agent := &mockAgent{
		conn: conn,
		port: uint16(udpAddr.Port),
		quit: make(chan struct{}),
		mib: map[string]gosnmp.SnmpPDU{
			".1.3.6.1.2.1.1.1.0": {Name: ".1.3.6.1.2.1.1.1.0", Type: gosnmp.OctetString, Value: []byte("Linux Mock-Router 6.8.0")},
			".1.3.6.1.2.1.1.3.0": {Name: ".1.3.6.1.2.1.1.3.0", Type: gosnmp.TimeTicks, Value: uint32(360050)},
			".1.3.6.1.2.1.1.4.0": {Name: ".1.3.6.1.2.1.1.4.0", Type: gosnmp.OctetString, Value: []byte("netops@example.com")},
			".1.3.6.1.2.1.1.5.0": {Name: ".1.3.6.1.2.1.1.5.0", Type: gosnmp.OctetString, Value: []byte("edge-router-01")},
			".1.3.6.1.2.1.1.6.0": {Name: ".1.3.6.1.2.1.1.6.0", Type: gosnmp.OctetString, Value: []byte("Rack-A4")},
		},
	}

	go agent.serve()
	return agent
}

func (a *mockAgent) stop() {
	close(a.quit)
	_ = a.conn.Close()
}

func (a *mockAgent) sortedOIDs() []string {
	keys := make([]string, 0, len(a.mib))
	for k := range a.mib {
		keys = append(keys, k)
	}
	sort.Slice(keys, func(i, j int) bool {
		return compareOIDs(keys[i], keys[j]) < 0
	})
	return keys
}

func compareOIDs(a, b string) int {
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

func (a *mockAgent) nextOID(oid string, keys []string) (gosnmp.SnmpPDU, bool) {
	for _, k := range keys {
		if compareOIDs(k, oid) > 0 {
			return a.mib[k], true
		}
	}
	return gosnmp.SnmpPDU{Name: oid, Type: gosnmp.EndOfMibView, Value: nil}, false
}

func (a *mockAgent) serve() {
	decoder := &gosnmp.GoSNMP{}
	buf := make([]byte, 4096)
	for {
		n, addr, err := a.conn.ReadFrom(buf)
		if err != nil {
			select {
			case <-a.quit:
				return
			default:
				continue
			}
		}

		req, err := decoder.SnmpDecodePacket(buf[:n])
		if err != nil {
			continue
		}

		resp := &gosnmp.SnmpPacket{
			Version:   req.Version,
			Community: req.Community,
			PDUType:   gosnmp.GetResponse,
			RequestID: req.RequestID,
		}

		a.mu.Lock()
		keys := a.sortedOIDs()
		switch req.PDUType {
		case gosnmp.GetRequest:
			for _, v := range req.Variables {
				if pdu, ok := a.mib[v.Name]; ok {
					resp.Variables = append(resp.Variables, pdu)
				} else {
					resp.Variables = append(resp.Variables, gosnmp.SnmpPDU{Name: v.Name, Type: gosnmp.NoSuchObject})
				}
			}

		case gosnmp.GetNextRequest:
			for _, v := range req.Variables {
				pdu, _ := a.nextOID(v.Name, keys)
				resp.Variables = append(resp.Variables, pdu)
			}

		case gosnmp.GetBulkRequest:
			nonRep := int(req.NonRepeaters)
			if nonRep > len(req.Variables) {
				nonRep = len(req.Variables)
			}
			for i := 0; i < nonRep; i++ {
				pdu, _ := a.nextOID(req.Variables[i].Name, keys)
				resp.Variables = append(resp.Variables, pdu)
			}
			repVars := req.Variables[nonRep:]
			curr := make([]string, len(repVars))
			for i, rv := range repVars {
				curr[i] = rv.Name
			}
			for r := 0; r < int(req.MaxRepetitions); r++ {
				for i := range repVars {
					pdu, ok := a.nextOID(curr[i], keys)
					resp.Variables = append(resp.Variables, pdu)
					if ok {
						curr[i] = pdu.Name
					}
				}
			}

		case gosnmp.SetRequest:
			for _, v := range req.Variables {
				val := v.Value
				if s, ok := val.(string); ok {
					val = []byte(s)
				}
				updated := gosnmp.SnmpPDU{Name: v.Name, Type: v.Type, Value: val}
				a.mib[v.Name] = updated
				resp.Variables = append(resp.Variables, updated)
			}
		}
		a.mu.Unlock()

		out, err := resp.MarshalMsg()
		if err == nil {
			_, _ = a.conn.WriteTo(out, addr)
		}
	}
}

func targetFor(port uint16) *model.SnmpTarget {
	return &model.SnmpTarget{
		Host:      "127.0.0.1",
		Port:      port,
		Version:   model.Version2c,
		Community: "public",
	}
}

func TestSnmpCoreOperations(t *testing.T) {
	agent := startMockAgent(t)
	defer agent.stop()

	svc := NewSnmpService()
	target := targetFor(agent.port)

	// 1. Test PING
	pingData, snmpErr := svc.Ping(target, 2000, 1)
	if snmpErr != nil {
		t.Fatalf("Ping failed: %+v", snmpErr)
	}
	if pingData["reachable"] != true || pingData["status"] != "HEALTHY" {
		t.Fatalf("Unexpected ping data: %+v", pingData)
	}
	if pingData["sysDescr"] != "Linux Mock-Router 6.8.0" {
		t.Fatalf("Expected sysDescr, got: %v", pingData["sysDescr"])
	}

	// 2. Test GET (multiple OIDs)
	metrics, snmpErr := svc.Get(target, []string{"1.3.6.1.2.1.1.1.0", "1.3.6.1.2.1.1.3.0"}, 2000, 1)
	if snmpErr != nil {
		t.Fatalf("Get failed: %+v", snmpErr)
	}
	if len(metrics) != 2 {
		t.Fatalf("Expected 2 metrics, got %d", len(metrics))
	}
	if metrics[0].OID != "1.3.6.1.2.1.1.1.0" || metrics[0].Value != "Linux Mock-Router 6.8.0" {
		t.Fatalf("Unexpected first metric: %+v", metrics[0])
	}
	if metrics[1].FormattedValue != "01:00:00.50" {
		t.Fatalf("Unexpected formatted TimeTicks: %s", metrics[1].FormattedValue)
	}

	// 3. Test GETNEXT
	nextMetrics, snmpErr := svc.GetNext(target, []string{"1.3.6.1.2.1.1.1.0"}, 2000, 1)
	if snmpErr != nil {
		t.Fatalf("GetNext failed: %+v", snmpErr)
	}
	if len(nextMetrics) != 1 || nextMetrics[0].OID != "1.3.6.1.2.1.1.3.0" {
		t.Fatalf("Expected next OID 1.3.6.1.2.1.1.3.0, got %+v", nextMetrics)
	}

	// 4. Test GETBULK
	bulkMetrics, snmpErr := svc.GetBulk(target, []string{"1.3.6.1.2.1.1"}, 0, 4, 2000, 1)
	if snmpErr != nil {
		t.Fatalf("GetBulk failed: %+v", snmpErr)
	}
	if len(bulkMetrics) != 4 {
		t.Fatalf("Expected 4 bulk metrics, got %d", len(bulkMetrics))
	}

	// 5. Test GETBULK rejected for SNMPv1
	v1Target := &model.SnmpTarget{Host: "127.0.0.1", Port: agent.port, Version: model.Version1, Community: "public"}
	if _, err := svc.GetBulk(v1Target, []string{"1.3.6.1.2.1.1"}, 0, 5, 1000, 0); err == nil || err.Code != model.ErrInvalidRequest {
		t.Fatalf("Expected ErrInvalidRequest for SNMPv1 GetBulk, got %+v", err)
	}

	// 6. Test WALK
	walkMetrics, snmpErr := svc.Walk(target, "1.3.6.1.2.1.1", 2000, 1)
	if snmpErr != nil {
		t.Fatalf("Walk failed: %+v", snmpErr)
	}
	if len(walkMetrics) != 5 {
		t.Fatalf("Expected 5 walked metrics under system subtree, got %d", len(walkMetrics))
	}

	// 7. Test SET & read back
	setMetrics, snmpErr := svc.Set(target, []model.SetVariable{
		{OID: "1.3.6.1.2.1.1.5.0", Type: "OctetString", Value: "core-switch-prod-01"},
	}, 2000, 1)
	if snmpErr != nil {
		t.Fatalf("Set failed: %+v", snmpErr)
	}
	if len(setMetrics) != 1 || setMetrics[0].Value != "core-switch-prod-01" {
		t.Fatalf("Unexpected SET response: %+v", setMetrics)
	}

	verifyGet, snmpErr := svc.Get(target, []string{"1.3.6.1.2.1.1.5.0"}, 2000, 1)
	if snmpErr != nil || verifyGet[0].Value != "core-switch-prod-01" {
		t.Fatalf("Expected persisted SET value on subsequent GET, got %+v / %+v", verifyGet, snmpErr)
	}
}

func TestSnmpUnreachablePort(t *testing.T) {
	// Bind an ephemeral port and close it immediately so nothing listens there
	conn, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	closedPort := uint16(conn.LocalAddr().(*net.UDPAddr).Port)
	_ = conn.Close()

	svc := NewSnmpService()
	_, snmpErr := svc.Get(targetFor(closedPort), []string{"1.3.6.1.2.1.1.1.0"}, 300, 0)
	if snmpErr == nil {
		t.Fatalf("Expected error querying closed port %d", closedPort)
	}
	if snmpErr.Code != model.ErrConnectionRefuse && snmpErr.Code != model.ErrSnmpTimeout {
		t.Fatalf("Expected ErrConnectionRefuse or ErrSnmpTimeout, got %s (%s)", snmpErr.Code, snmpErr.Details)
	}
}
