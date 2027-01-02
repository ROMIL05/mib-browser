package snmp

import (
	"errors"
	"fmt"
	"net"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode"

	"snmp-engine/internal/domain/model"

	"github.com/gosnmp/gosnmp"
)

const (
	oidSysDescr         = "1.3.6.1.2.1.1.1.0"
	oidSysUpTime        = "1.3.6.1.2.1.1.3.0"
	maxOidsPerGetBatch  = 50
	defaultMaxRepeaters = 10
)

// SnmpService executes core SNMP network operations via gosnmp.
type SnmpService struct{}

// NewSnmpService creates a new SnmpService instance.
func NewSnmpService() *SnmpService {
	return &SnmpService{}
}

// Get fetches one or more exact OIDs. Large OID lists are automatically batched concurrently.
func (s *SnmpService) Get(target *model.SnmpTarget, oids []string, timeoutMs, retries int) ([]model.SnmpMetric, *model.SnmpError) {
	if len(oids) == 0 {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "At least one OID is required for SNMP_GET",
		}
	}

	normalized := normalizeOids(oids)
	if len(normalized) <= maxOidsPerGetBatch {
		return s.executeSingleGet(target, normalized, timeoutMs, retries)
	}

	// Chunk large OID requests using dynamic lightweight goroutines while preserving order
	type batchResult struct {
		index   int
		metrics []model.SnmpMetric
		err     *model.SnmpError
	}

	var batches [][]string
	for i := 0; i < len(normalized); i += maxOidsPerGetBatch {
		end := i + maxOidsPerGetBatch
		if end > len(normalized) {
			end = len(normalized)
		}
		batches = append(batches, normalized[i:end])
	}

	results := make([]batchResult, len(batches))
	var wg sync.WaitGroup
	for idx, batch := range batches {
		wg.Add(1)
		go func(bIdx int, bOids []string) {
			defer wg.Done()
			m, e := s.executeSingleGet(target, bOids, timeoutMs, retries)
			results[bIdx] = batchResult{index: bIdx, metrics: m, err: e}
		}(idx, batch)
	}
	wg.Wait()

	var allMetrics []model.SnmpMetric
	for _, r := range results {
		if r.err != nil {
			return nil, r.err
		}
		allMetrics = append(allMetrics, r.metrics...)
	}
	return allMetrics, nil
}

func (s *SnmpService) executeSingleGet(target *model.SnmpTarget, oids []string, timeoutMs, retries int) ([]model.SnmpMetric, *model.SnmpError) {
	client, err := buildClient(target, timeoutMs, retries)
	if err != nil {
		return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: err.Error()}
	}
	if err := client.Connect(); err != nil {
		return nil, mapNetError(err)
	}
	defer client.Conn.Close()

	packet, err := client.Get(oids)
	if err != nil {
		return nil, mapNetError(err)
	}
	if packet.Error != gosnmp.NoError {
		return nil, mapPduError(packet.Error, packet.ErrorIndex)
	}

	return mapVariables(packet.Variables), nil
}

// GetNext fetches the lexicographically next OID for each requested OID.
func (s *SnmpService) GetNext(target *model.SnmpTarget, oids []string, timeoutMs, retries int) ([]model.SnmpMetric, *model.SnmpError) {
	if len(oids) == 0 {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "At least one OID is required for SNMP_GETNEXT",
		}
	}

	client, err := buildClient(target, timeoutMs, retries)
	if err != nil {
		return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: err.Error()}
	}
	if err := client.Connect(); err != nil {
		return nil, mapNetError(err)
	}
	defer client.Conn.Close()

	packet, err := client.GetNext(normalizeOids(oids))
	if err != nil {
		return nil, mapNetError(err)
	}
	if packet.Error != gosnmp.NoError {
		return nil, mapPduError(packet.Error, packet.ErrorIndex)
	}

	return mapVariables(packet.Variables), nil
}

// GetBulk executes SNMPv2c/v3 GetBulk operation for high-throughput retrieval.
func (s *SnmpService) GetBulk(target *model.SnmpTarget, oids []string, nonRepeaters, maxRepetitions, timeoutMs, retries int) ([]model.SnmpMetric, *model.SnmpError) {
	if len(oids) == 0 {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "At least one OID is required for SNMP_GETBULK",
		}
	}
	if target != nil && target.Version == model.Version1 {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "SNMP_GETBULK is not supported in SNMPv1; use SNMPv2c or SNMPv3",
		}
	}
	if nonRepeaters < 0 {
		nonRepeaters = 0
	}
	if maxRepetitions <= 0 {
		maxRepetitions = defaultMaxRepeaters
	}

	client, err := buildClient(target, timeoutMs, retries)
	if err != nil {
		return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: err.Error()}
	}
	if err := client.Connect(); err != nil {
		return nil, mapNetError(err)
	}
	defer client.Conn.Close()

	packet, err := client.GetBulk(normalizeOids(oids), uint8(nonRepeaters), uint32(maxRepetitions))
	if err != nil {
		return nil, mapNetError(err)
	}
	if packet.Error != gosnmp.NoError {
		return nil, mapPduError(packet.Error, packet.ErrorIndex)
	}

	return mapVariables(packet.Variables), nil
}

// Walk traverses an entire OID subtree. Uses BulkWalkAll for v2c/v3 and WalkAll for v1.
func (s *SnmpService) Walk(target *model.SnmpTarget, rootOid string, timeoutMs, retries int) ([]model.SnmpMetric, *model.SnmpError) {
	if strings.TrimSpace(rootOid) == "" {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "A root OID is required for SNMP_WALK",
		}
	}

	client, err := buildClient(target, timeoutMs, retries)
	if err != nil {
		return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: err.Error()}
	}
	if err := client.Connect(); err != nil {
		return nil, mapNetError(err)
	}
	defer client.Conn.Close()

	normalizedRoot := normalizeOid(rootOid)
	var pdus []gosnmp.SnmpPDU
	if client.Version == gosnmp.Version1 {
		pdus, err = client.WalkAll(normalizedRoot)
	} else {
		pdus, err = client.BulkWalkAll(normalizedRoot)
	}
	if err != nil {
		return nil, mapNetError(err)
	}

	return mapVariables(pdus), nil
}

// Set modifies one or more writable MIB variables on the target SNMP agent.
func (s *SnmpService) Set(target *model.SnmpTarget, setVars []model.SetVariable, timeoutMs, retries int) ([]model.SnmpMetric, *model.SnmpError) {
	if len(setVars) == 0 {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "At least one variable binding is required for SNMP_SET",
		}
	}

	pdus := make([]gosnmp.SnmpPDU, 0, len(setVars))
	for _, sv := range setVars {
		pdu, err := buildSetPDU(sv)
		if err != nil {
			return nil, &model.SnmpError{
				Code:    model.ErrInvalidRequest,
				Message: fmt.Sprintf("Invalid SET variable for OID %s: %v", sv.OID, err),
			}
		}
		pdus = append(pdus, pdu)
	}

	client, err := buildClient(target, timeoutMs, retries)
	if err != nil {
		return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: err.Error()}
	}
	if err := client.Connect(); err != nil {
		return nil, mapNetError(err)
	}
	defer client.Conn.Close()

	packet, err := client.Set(pdus)
	if err != nil {
		return nil, mapNetError(err)
	}
	if packet.Error != gosnmp.NoError {
		return nil, mapPduError(packet.Error, packet.ErrorIndex)
	}

	return mapVariables(packet.Variables), nil
}

// Ping executes a lightweight SNMP reachability probe against sysUpTimeInstance and sysDescr.
func (s *SnmpService) Ping(target *model.SnmpTarget, timeoutMs, retries int) (map[string]any, *model.SnmpError) {
	start := time.Now()
	metrics, snmpErr := s.executeSingleGet(target, []string{oidSysUpTime, oidSysDescr}, timeoutMs, retries)
	if snmpErr != nil {
		return nil, snmpErr
	}
	latencyMs := time.Since(start).Milliseconds()

	var sysUpTime any
	var sysUpTimeFormatted string
	var sysDescr any
	for _, m := range metrics {
		switch m.OID {
		case oidSysUpTime:
			sysUpTime = m.Value
			sysUpTimeFormatted = m.FormattedValue
		case oidSysDescr:
			sysDescr = m.Value
		}
	}

	return map[string]any{
		"reachable":          true,
		"status":             "HEALTHY",
		"targetHost":         target.Host,
		"targetPort":         effectivePort(target.Port),
		"version":            effectiveVersion(target.Version),
		"latencyMs":          latencyMs,
		"sysUpTime":          sysUpTime,
		"sysUpTimeFormatted": sysUpTimeFormatted,
		"sysDescr":           sysDescr,
		"metrics":            metrics,
	}, nil
}

func buildClient(target *model.SnmpTarget, timeoutMs, retries int) (*gosnmp.GoSNMP, error) {
	if target == nil || strings.TrimSpace(target.Host) == "" {
		return nil, errors.New("target host is required")
	}

	if timeoutMs <= 0 {
		timeoutMs = 3000
	}
	if retries < 0 {
		retries = 1
	}

	client := &gosnmp.GoSNMP{
		Target:         target.Host,
		Port:           effectivePort(target.Port),
		Transport:      "udp",
		Timeout:        time.Duration(timeoutMs) * time.Millisecond,
		Retries:        retries,
		MaxOids:        gosnmp.MaxOids,
		MaxRepetitions: defaultMaxRepeaters,
	}

	switch effectiveVersion(target.Version) {
	case model.Version1:
		client.Version = gosnmp.Version1
		client.Community = target.Community
	case model.Version2c:
		client.Version = gosnmp.Version2c
		client.Community = target.Community
	case model.Version3:
		if target.V3 == nil {
			return nil, errors.New("v3 configuration is required for SNMPv3")
		}
		client.Version = gosnmp.Version3
		client.SecurityModel = gosnmp.UserSecurityModel
		client.MsgFlags = mapSecurityLevel(target.V3.SecurityLevel)
		client.ContextName = target.V3.ContextName
		client.ContextEngineID = target.V3.EngineID
		client.SecurityParameters = &gosnmp.UsmSecurityParameters{
			UserName:                 target.V3.SecurityName,
			AuthenticationProtocol:   mapAuthProtocol(target.V3.AuthProtocol),
			AuthenticationPassphrase: target.V3.AuthPassword,
			PrivacyProtocol:          mapPrivProtocol(target.V3.PrivProtocol),
			PrivacyPassphrase:        target.V3.PrivPassword,
		}
	default:
		return nil, fmt.Errorf("unsupported SNMP version: %s", target.Version)
	}

	return client, nil
}

func effectivePort(port uint16) uint16 {
	if port == 0 {
		return 161
	}
	return port
}

func effectiveVersion(v model.SnmpVersion) model.SnmpVersion {
	if v == "" {
		return model.Version2c
	}
	return v
}

func mapSecurityLevel(level model.SecurityLevel) gosnmp.SnmpV3MsgFlags {
	switch level {
	case model.AuthNoPriv:
		return gosnmp.AuthNoPriv
	case model.AuthPriv:
		return gosnmp.AuthPriv
	default:
		return gosnmp.NoAuthNoPriv
	}
}

func mapAuthProtocol(proto string) gosnmp.SnmpV3AuthProtocol {
	switch strings.ToUpper(strings.TrimSpace(proto)) {
	case "MD5":
		return gosnmp.MD5
	case "SHA":
		return gosnmp.SHA
	case "SHA224":
		return gosnmp.SHA224
	case "SHA256":
		return gosnmp.SHA256
	case "SHA384":
		return gosnmp.SHA384
	case "SHA512":
		return gosnmp.SHA512
	default:
		return gosnmp.NoAuth
	}
}

func mapPrivProtocol(proto string) gosnmp.SnmpV3PrivProtocol {
	switch strings.ToUpper(strings.TrimSpace(proto)) {
	case "DES":
		return gosnmp.DES
	case "AES", "AES128":
		return gosnmp.AES
	case "AES192":
		return gosnmp.AES192
	case "AES256":
		return gosnmp.AES256
	case "AES192C":
		return gosnmp.AES192C
	case "AES256C":
		return gosnmp.AES256C
	default:
		return gosnmp.NoPriv
	}
}

func normalizeOid(oid string) string {
	trimmed := strings.TrimSpace(oid)
	if !strings.HasPrefix(trimmed, ".") {
		return "." + trimmed
	}
	return trimmed
}

func normalizeOids(oids []string) []string {
	out := make([]string, len(oids))
	for i, o := range oids {
		out[i] = normalizeOid(o)
	}
	return out
}

// MapVariables converts raw gosnmp PDUs into structured SnmpMetric values.
func MapVariables(pdus []gosnmp.SnmpPDU) []model.SnmpMetric {
	return mapVariables(pdus)
}

func mapVariables(pdus []gosnmp.SnmpPDU) []model.SnmpMetric {
	metrics := make([]model.SnmpMetric, 0, len(pdus))
	for _, pdu := range pdus {
		metrics = append(metrics, pduToMetric(pdu))
	}
	return metrics
}

func pduToMetric(pdu gosnmp.SnmpPDU) model.SnmpMetric {
	cleanOID := strings.TrimPrefix(pdu.Name, ".")

	metric := model.SnmpMetric{
		OID:  cleanOID,
		Type: pdu.Type.String(),
	}

	switch pdu.Type {
	case gosnmp.OctetString:
		raw, ok := pdu.Value.([]byte)
		if !ok {
			metric.Value = fmt.Sprintf("%v", pdu.Value)
			return metric
		}
		if isPrintableASCII(raw) {
			str := string(raw)
			metric.Value = str
			metric.FormattedValue = str
		} else {
			hexStr := formatHexBytes(raw)
			metric.Value = hexStr
			metric.FormattedValue = hexStr
		}

	case gosnmp.Integer:
		metric.Value = pdu.Value

	case gosnmp.Counter32, gosnmp.Gauge32, gosnmp.Uinteger32:
		metric.Value = gosnmp.ToBigInt(pdu.Value).Uint64()

	case gosnmp.Counter64:
		metric.Value = gosnmp.ToBigInt(pdu.Value).Uint64()

	case gosnmp.TimeTicks:
		ticks := gosnmp.ToBigInt(pdu.Value).Uint64()
		metric.Value = ticks
		metric.FormattedValue = formatTimeTicks(ticks)

	case gosnmp.ObjectIdentifier:
		oidVal := strings.TrimPrefix(fmt.Sprintf("%v", pdu.Value), ".")
		metric.Value = oidVal
		metric.FormattedValue = oidVal

	case gosnmp.IPAddress:
		ipStr := fmt.Sprintf("%v", pdu.Value)
		metric.Value = ipStr
		metric.FormattedValue = ipStr

	case gosnmp.Null:
		metric.Value = nil

	case gosnmp.NoSuchObject:
		metric.Type = "NoSuchObject"
		metric.Value = nil
		metric.FormattedValue = "No Such Object available on this agent at this OID"

	case gosnmp.NoSuchInstance:
		metric.Type = "NoSuchInstance"
		metric.Value = nil
		metric.FormattedValue = "No Such Instance currently exists at this OID"

	case gosnmp.EndOfMibView:
		metric.Type = "EndOfMibView"
		metric.Value = nil
		metric.FormattedValue = "No more variables left in this MIB View"

	default:
		metric.Value = fmt.Sprintf("%v", pdu.Value)
	}

	return metric
}

func buildSetPDU(sv model.SetVariable) (gosnmp.SnmpPDU, error) {
	if strings.TrimSpace(sv.OID) == "" {
		return gosnmp.SnmpPDU{}, errors.New("OID cannot be empty")
	}

	pdu := gosnmp.SnmpPDU{
		Name: normalizeOid(sv.OID),
	}

	switch strings.ToLower(strings.TrimSpace(sv.Type)) {
	case "integer", "int":
		val, err := toInt(sv.Value)
		if err != nil {
			return gosnmp.SnmpPDU{}, err
		}
		pdu.Type = gosnmp.Integer
		pdu.Value = val

	case "octetstring", "string":
		pdu.Type = gosnmp.OctetString
		pdu.Value = fmt.Sprintf("%v", sv.Value)

	case "objectidentifier", "oid":
		pdu.Type = gosnmp.ObjectIdentifier
		pdu.Value = normalizeOid(fmt.Sprintf("%v", sv.Value))

	case "ipaddress", "ip":
		ipStr := fmt.Sprintf("%v", sv.Value)
		if net.ParseIP(ipStr) == nil {
			return gosnmp.SnmpPDU{}, fmt.Errorf("invalid IPAddress: %s", ipStr)
		}
		pdu.Type = gosnmp.IPAddress
		pdu.Value = ipStr

	case "counter32":
		val, err := toUint32(sv.Value)
		if err != nil {
			return gosnmp.SnmpPDU{}, err
		}
		pdu.Type = gosnmp.Counter32
		pdu.Value = val

	case "gauge32":
		val, err := toUint32(sv.Value)
		if err != nil {
			return gosnmp.SnmpPDU{}, err
		}
		pdu.Type = gosnmp.Gauge32
		pdu.Value = val

	case "timeticks":
		val, err := toUint32(sv.Value)
		if err != nil {
			return gosnmp.SnmpPDU{}, err
		}
		pdu.Type = gosnmp.TimeTicks
		pdu.Value = val

	default:
		return gosnmp.SnmpPDU{}, fmt.Errorf("unsupported SET type: %s", sv.Type)
	}

	return pdu, nil
}

func toInt(v any) (int, error) {
	switch val := v.(type) {
	case int:
		return val, nil
	case int64:
		return int(val), nil
	case float64:
		return int(val), nil
	case string:
		return strconv.Atoi(val)
	default:
		return 0, fmt.Errorf("cannot convert %T to int", v)
	}
}

func toUint32(v any) (uint32, error) {
	switch val := v.(type) {
	case int:
		return uint32(val), nil
	case int64:
		return uint32(val), nil
	case float64:
		return uint32(val), nil
	case string:
		u, err := strconv.ParseUint(val, 10, 32)
		return uint32(u), err
	default:
		return 0, fmt.Errorf("cannot convert %T to uint32", v)
	}
}

func mapNetError(err error) *model.SnmpError {
	msg := err.Error()
	var netErr net.Error
	if (errors.As(err, &netErr) && netErr.Timeout()) || strings.Contains(msg, "timeout") {
		return &model.SnmpError{
			Code:    model.ErrSnmpTimeout,
			Message: "SNMP request timed out",
			Details: msg,
		}
	}
	if strings.Contains(msg, "connection refused") {
		return &model.SnmpError{
			Code:    model.ErrConnectionRefuse,
			Message: "Connection refused by target SNMP agent",
			Details: msg,
		}
	}
	if strings.Contains(strings.ToLower(msg), "auth") || strings.Contains(strings.ToLower(msg), "usm") || strings.Contains(strings.ToLower(msg), "decrypt") {
		return &model.SnmpError{
			Code:    model.ErrAuthFailed,
			Message: "SNMPv3 authentication or privacy failure",
			Details: msg,
		}
	}
	return &model.SnmpError{
		Code:    model.ErrInternalError,
		Message: "SNMP transport error",
		Details: msg,
	}
}

func mapPduError(snmpErr gosnmp.SNMPError, errorIndex uint8) *model.SnmpError {
	details := fmt.Sprintf("SNMP PDU error=%s at variable index=%d", snmpErr.String(), errorIndex)
	switch snmpErr {
	case gosnmp.NoSuchName:
		return &model.SnmpError{Code: model.ErrNoSuchName, Message: "Requested OID does not exist (noSuchName)", Details: details}
	case gosnmp.BadValue, gosnmp.WrongValue, gosnmp.WrongType, gosnmp.WrongLength, gosnmp.WrongEncoding:
		return &model.SnmpError{Code: model.ErrBadValue, Message: "Invalid value or type for target OID", Details: details}
	case gosnmp.ReadOnly, gosnmp.NotWritable, gosnmp.NoAccess:
		return &model.SnmpError{Code: model.ErrReadOnly, Message: "Target OID is read-only or access denied", Details: details}
	case gosnmp.AuthorizationError:
		return &model.SnmpError{Code: model.ErrAuthFailed, Message: "SNMP authorization error", Details: details}
	default:
		return &model.SnmpError{Code: model.ErrGenErr, Message: fmt.Sprintf("SNMP agent returned error: %s", snmpErr.String()), Details: details}
	}
}

func isPrintableASCII(data []byte) bool {
	if len(data) == 0 {
		return true
	}
	for _, b := range data {
		if b > unicode.MaxASCII || (!unicode.IsPrint(rune(b)) && b != '\n' && b != '\r' && b != '\t') {
			return false
		}
	}
	return true
}

func formatHexBytes(data []byte) string {
	parts := make([]string, len(data))
	for i, b := range data {
		parts[i] = fmt.Sprintf("%02x", b)
	}
	return strings.Join(parts, ":")
}

func formatTimeTicks(ticks uint64) string {
	totalSeconds := ticks / 100
	centiseconds := ticks % 100
	days := totalSeconds / 86400
	rem := totalSeconds % 86400
	hours := rem / 3600
	rem = rem % 3600
	minutes := rem / 60
	seconds := rem % 60
	if days > 0 {
		return fmt.Sprintf("%d days, %02d:%02d:%02d.%02d", days, hours, minutes, seconds, centiseconds)
	}
	return fmt.Sprintf("%02d:%02d:%02d.%02d", hours, minutes, seconds, centiseconds)
}
