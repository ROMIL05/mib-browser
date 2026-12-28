package trap

import (
	"context"
	"fmt"
	"io"
	"log"
	"net"
	"strings"
	"time"

	"github.com/gosnmp/gosnmp"
	"snmp-engine/internal/domain/model"
	"snmp-engine/internal/service/mib"
	"snmp-engine/internal/service/snmp"
)

const oidSnmpTrapOID = "1.3.6.1.6.3.1.1.4.1.0"

var genericTrapMeta = map[int]struct {
	oid  string
	name string
}{
	0: {"1.3.6.1.6.3.1.1.5.1", "coldStart"},
	1: {"1.3.6.1.6.3.1.1.5.2", "warmStart"},
	2: {"1.3.6.1.6.3.1.1.5.3", "linkDown"},
	3: {"1.3.6.1.6.3.1.1.5.4", "linkUp"},
	4: {"1.3.6.1.6.3.1.1.5.5", "authenticationFailure"},
	5: {"1.3.6.1.6.3.1.1.5.6", "egpNeighborLoss"},
}

type ListenerService struct {
	mibService *mib.MibService
}

func NewListenerService(mibService *mib.MibService) *ListenerService {
	return &ListenerService{mibService: mibService}
}

func (s *ListenerService) Listen(
	ctx context.Context,
	addr string,
	readyCh chan<- string,
	emit func(model.TrapEvent),
) error {
	tl := gosnmp.NewTrapListener()
	paramsCopy := *gosnmp.Default
	paramsCopy.Version = gosnmp.Version2c
	paramsCopy.Logger = gosnmp.NewLogger(log.New(io.Discard, "", 0))
	tl.Params = &paramsCopy
	tl.CloseTimeout = 2 * time.Second

	tl.OnNewTrap = func(packet *gosnmp.SnmpPacket, source *net.UDPAddr) {
		if packet == nil {
			return
		}
		event := s.buildTrapEvent(packet, source)
		emit(event)
	}

	errCh := make(chan error, 1)
	go func() {
		errCh <- tl.Listen(addr)
	}()

	select {
        case <-tl.Listening():
            if readyCh != nil {
                readyCh <- addr
            }
        case err := <-errCh:
            return err
        case <-ctx.Done():
            tl.Close()
            return nil
        }

        select {
        case <-ctx.Done():
            tl.Close()
            return nil
        case err := <-errCh:
            return err
	}
}

func (s *ListenerService) buildTrapEvent(packet *gosnmp.SnmpPacket, source *net.UDPAddr) model.TrapEvent {
	srcIP := ""
	if source != nil && source.IP != nil {
		srcIP = source.IP.String()
	}

	version := mapVersionString(packet.Version)
	vars := snmp.MapVariables(packet.Variables)
	s.enrichVariables(vars)

	event := model.TrapEvent{
		StreamType:   "TRAP",
		Timestamp:    time.Now().UnixMilli(),
		SourceIP:     srcIP,
		Version:      version,
		IsInform:     packet.PDUType == gosnmp.InformRequest,
		GenericTrap:  packet.GenericTrap,
		SpecificTrap: packet.SpecificTrap,
		Variables:    vars,
	}

	if packet.Version == gosnmp.Version1 {
		ent := strings.TrimPrefix(strings.TrimSpace(packet.Enterprise), ".")
		event.Enterprise = ent
		if meta, ok := genericTrapMeta[packet.GenericTrap]; ok {
			event.TrapOID = meta.oid
			event.TrapName = meta.name
		} else if packet.GenericTrap == 6 && ent != "" {
			event.TrapOID = fmt.Sprintf("%s.0.%d", ent, packet.SpecificTrap)
		}
	} else {
		for _, v := range vars {
			if v.OID == oidSnmpTrapOID {
				event.TrapOID = strings.TrimPrefix(fmt.Sprintf("%v", v.Value), ".")
				break
			}
		}
	}

	if event.TrapOID != "" && s.mibService != nil {
		if res, ok := s.mibService.LookupOID(event.TrapOID); ok {
			event.TrapName = res.FullName
		}
	}
	if event.TrapName == "" && event.TrapOID != "" {
		for _, meta := range genericTrapMeta {
			if meta.oid == event.TrapOID {
				event.TrapName = meta.name
				break
			}
		}
	}

	return event
}

func (s *ListenerService) enrichVariables(metrics []model.SnmpMetric) {
	if s.mibService == nil || len(metrics) == 0 {
		return
	}
	for i := range metrics {
		if res, ok := s.mibService.LookupOID(metrics[i].OID); ok {
			metrics[i].Name = res.FullName
			if metrics[i].Type == "Integer" && metrics[i].FormattedValue == "" {
				if val, ok := toInt64(metrics[i].Value); ok {
					if label := s.mibService.ResolveEnumLabel(metrics[i].OID, val); label != "" {
						metrics[i].FormattedValue = label
					}
				}
			}
		}
	}
}

func toInt64(v any) (int64, bool) {
	switch val := v.(type) {
	case int:
		return int64(val), true
	case int64:
		return val, true
	case uint:
		return int64(val), true
	case uint32:
		return int64(val), true
	case uint64:
		return int64(val), true
	case float64:
		return int64(val), true
	default:
		return 0, false
	}
}

func mapVersionString(v gosnmp.SnmpVersion) string {
	switch v {
	case gosnmp.Version1:
		return "v1"
	case gosnmp.Version3:
		return "v3"
	default:
		return "v2c"
	}
}
