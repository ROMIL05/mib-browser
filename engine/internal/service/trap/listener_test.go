package trap

import (
	"context"
	"net"
	"sync"
	"testing"
	"time"

	"github.com/gosnmp/gosnmp"
	"snmp-engine/internal/domain/model"
	"snmp-engine/internal/service/mib"
)

func getFreeUdpPort(t *testing.T) int {
	t.Helper()
	conn, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("failed to find free UDP port: %v", err)
	}
	defer conn.Close()
	return conn.LocalAddr().(*net.UDPAddr).Port
}

func TestTrapListenerV2cTrapV1TrapAndInform(t *testing.T) {
	mibSvc, err := mib.NewMibService()
	if err != nil {
		t.Fatalf("NewMibService failed: %v", err)
	}
	svc := NewListenerService(mibSvc)
	port := getFreeUdpPort(t)
	addr := net.JoinHostPort("127.0.0.1", itoa(port))

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	readyCh := make(chan string, 1)
	var mu sync.Mutex
	var events []model.TrapEvent
	gotAll := make(chan struct{}, 1)

	errCh := make(chan error, 1)
	go func() {
		errCh <- svc.Listen(ctx, addr, readyCh, func(ev model.TrapEvent) {
			mu.Lock()
			events = append(events, ev)
			count := len(events)
			mu.Unlock()
			if count >= 3 {
				select {
				case gotAll <- struct{}{}:
				default:
				}
			}
		})
	}()

	select {
	case <-readyCh:
	case lErr := <-errCh:
		t.Fatalf("Listener failed to start: %v", lErr)
	case <-time.After(2 * time.Second):
		t.Fatalf("Timed out waiting for listener ready signal")
	}

	// 1. Send SNMPv2c linkDown Trap
	v2Sender := &gosnmp.GoSNMP{
		Target:    "127.0.0.1",
		Port:      uint16(port),
		Transport: "udp",
		Community: "public",
		Version:   gosnmp.Version2c,
		Timeout:   time.Second,
		Retries:   0,
	}
	if err := v2Sender.Connect(); err != nil {
		t.Fatal(err)
	}
	defer v2Sender.Conn.Close()

	_, err = v2Sender.SendTrap(gosnmp.SnmpTrap{
		Variables: []gosnmp.SnmpPDU{
			{Name: "1.3.6.1.6.3.1.1.4.1.0", Type: gosnmp.ObjectIdentifier, Value: "1.3.6.1.6.3.1.1.5.3"},
			{Name: "1.3.6.1.2.1.2.2.1.1.5", Type: gosnmp.Integer, Value: 5},
			{Name: "1.3.6.1.2.1.2.2.1.8.5", Type: gosnmp.Integer, Value: 2}, // down(2)
		},
	})
	if err != nil {
		t.Fatalf("SendTrap v2c failed: %v", err)
	}

	// 2. Send SNMPv2c Inform (verifies automatic Inform ACK response)
	_, err = v2Sender.SendTrap(gosnmp.SnmpTrap{
		IsInform: true,
		Variables: []gosnmp.SnmpPDU{
			{Name: "1.3.6.1.6.3.1.1.4.1.0", Type: gosnmp.ObjectIdentifier, Value: "1.3.6.1.6.3.1.1.5.4"},
		},
	})
	if err != nil {
		t.Fatalf("SendTrap Inform failed (expected ACK from listener): %v", err)
	}

	// 3. Send SNMPv1 coldStart Trap
	v1Sender := &gosnmp.GoSNMP{
		Target:    "127.0.0.1",
		Port:      uint16(port),
		Transport: "udp",
		Community: "public",
		Version:   gosnmp.Version1,
		Timeout:   time.Second,
		Retries:   0,
	}
	if err := v1Sender.Connect(); err != nil {
		t.Fatal(err)
	}
	defer v1Sender.Conn.Close()

	_, err = v1Sender.SendTrap(gosnmp.SnmpTrap{
		Enterprise:   "1.3.6.1.4.1.99999",
		AgentAddress: "127.0.0.1",
		GenericTrap:  0, // coldStart
		SpecificTrap: 0,
		Timestamp:    12345,
	})
	if err != nil {
		t.Fatalf("SendTrap v1 failed: %v", err)
	}

	select {
	case <-gotAll:
	case <-time.After(3 * time.Second):
		t.Fatalf("Timed out waiting for 3 trap events, got %d", len(events))
	}

	cancel()
	if lErr := <-errCh; lErr != nil {
		t.Fatalf("Listener returned unexpected error on shutdown: %v", lErr)
	}

	mu.Lock()
	defer mu.Unlock()

	var sawV2, sawInform, sawV1 bool
	for _, ev := range events {
		if ev.Version == "v2c" && !ev.IsInform && ev.TrapOID == "1.3.6.1.6.3.1.1.5.3" && ev.TrapName == "linkDown" {
			sawV2 = true
			foundEnum := false
			for _, v := range ev.Variables {
				if v.OID == "1.3.6.1.2.1.2.2.1.8.5" && v.FormattedValue == "down(2)" {
					foundEnum = true
				}
			}
			if !foundEnum {
				t.Fatalf("Expected enum enrichment down(2) on linkDown variable, got %+v", ev.Variables)
			}
		}
		if ev.Version == "v2c" && ev.IsInform && ev.TrapOID == "1.3.6.1.6.3.1.1.5.4" {
			sawInform = true
		}
		if ev.Version == "v1" && ev.TrapOID == "1.3.6.1.6.3.1.1.5.1" && ev.TrapName == "coldStart" {
			sawV1 = true
		}
	}
	if !sawV2 || !sawInform || !sawV1 {
		t.Fatalf("Missing expected events (v2=%v inform=%v v1=%v): %+v", sawV2, sawInform, sawV1, events)
	}
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	buf := make([]byte, 0, 8)
	for n > 0 {
		buf = append(buf, byte('0'+n%10))
		n /= 10
	}
	for i, j := 0, len(buf)-1; i < j; i, j = i+1, j-1 {
		buf[i], buf[j] = buf[j], buf[i]
	}
	return string(buf)
}
