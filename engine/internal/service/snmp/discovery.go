package snmp

import (
	"encoding/binary"
	"fmt"
	"net"
	"strconv"
	"strings"
	"sync"
	"time"

	"snmp-engine/internal/domain/model"
)

const (
	oidSysName             = "1.3.6.1.2.1.1.5.0"
	maxScanHosts           = 4096
	defaultScanConcurrency = 256
	defaultPingConcurrency = 256
	maxConcurrencyLimit    = 512
	defaultScanTimeoutMs   = 800
	defaultPingTimeoutMs   = 500
)

// ExpandIPTargets parses a single IP, CIDR, dash range (a.b.c.x-y or a.b.c.x-d.e.f.y), or comma list.
func ExpandIPTargets(ipRange string) ([]string, *model.SnmpError) {
	trimmed := strings.TrimSpace(ipRange)
	if trimmed == "" {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "params.ipRange is required",
		}
	}

	var hosts []string
	seen := make(map[string]struct{})

	appendHost := func(h string) error {
		if _, ok := seen[h]; ok {
			return nil
		}
		if len(hosts) >= maxScanHosts {
			return fmt.Errorf("expanded IP count exceeds maximum limit of %d hosts", maxScanHosts)
		}
		seen[h] = struct{}{}
		hosts = append(hosts, h)
		return nil
	}

	for _, token := range strings.Split(trimmed, ",") {
		part := strings.TrimSpace(token)
		if part == "" {
			continue
		}

		switch {
		case strings.Contains(part, "/"):
			cidrHosts, err := expandCIDR(part)
			if err != nil {
				return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: err.Error()}
			}
			for _, h := range cidrHosts {
				if err := appendHost(h); err != nil {
					return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: err.Error()}
				}
			}

		case strings.Contains(part, "-"):
			rangeHosts, err := expandDashRange(part)
			if err != nil {
				return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: err.Error()}
			}
			for _, h := range rangeHosts {
				if err := appendHost(h); err != nil {
					return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: err.Error()}
				}
			}

		default:
			if net.ParseIP(part) == nil && strings.ContainsAny(part, " \t\n") {
				return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: fmt.Sprintf("invalid host token: %s", part)}
			}
			if err := appendHost(part); err != nil {
				return nil, &model.SnmpError{Code: model.ErrInvalidRequest, Message: err.Error()}
			}
		}
	}

	if len(hosts) == 0 {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "No valid target hosts resolved from params.ipRange",
		}
	}
	return hosts, nil
}

// PingRange runs a fast, lightweight concurrent reachability sweep (sysUpTime + sysDescr + sysName).
func (s *SnmpService) PingRange(
	baseTarget *model.SnmpTarget,
	ipRange string,
	timeoutMs, retries, concurrency int,
	reachableOnly bool,
) (*model.PingRangeSummary, *model.SnmpError) {
	hosts, snmpErr := ExpandIPTargets(ipRange)
	if snmpErr != nil {
		return nil, snmpErr
	}

	effTimeout := effectiveTimeout(timeoutMs, defaultPingTimeoutMs)
	effRetries := effectiveScanRetries(retries)
	effWorkers := clampConcurrency(concurrency, defaultPingConcurrency, len(hosts))
	probeOIDs := []string{oidSysUpTime, oidSysDescr, oidSysName}

	start := time.Now()
	allResults := executeHostPool(hosts, effWorkers, func(host string) model.PingHostResult {
		t := cloneTargetForHost(baseTarget, host)
		hStart := time.Now()
		metrics, err := s.executeSingleGet(t, probeOIDs, effTimeout, effRetries)
		latency := time.Since(hStart).Milliseconds()

		if err != nil {
			return model.PingHostResult{
				Host:      host,
				Port:      effectivePort(t.Port),
				Reachable: false,
				Status:    classifyHostError(err.Code),
				LatencyMs: latency,
				Error:     err.Message,
			}
		}

		res := model.PingHostResult{
			Host:      host,
			Port:      effectivePort(t.Port),
			Reachable: true,
			Status:    "UP",
			LatencyMs: latency,
		}
		for _, m := range metrics {
			switch m.OID {
			case oidSysUpTime:
				res.SysUpTime = m.Value
				res.SysUpTimeFormatted = m.FormattedValue
			case oidSysDescr:
				res.SysDescr = m.Value
			case oidSysName:
				res.SysName = m.Value
			}
		}
		return res
	})

	reachable := 0
	filtered := make([]model.PingHostResult, 0, len(allResults))
	for _, r := range allResults {
		if r.Reachable {
			reachable++
		}
		if !reachableOnly || r.Reachable {
			filtered = append(filtered, r)
		}
	}

	return &model.PingRangeSummary{
		IPRange:          ipRange,
		TotalHosts:       len(allResults),
		ReachableHosts:   reachable,
		UnreachableHosts: len(allResults) - reachable,
		DurationMs:       time.Since(start).Milliseconds(),
		Hosts:            filtered,
	}, nil
}

// ScanSubnet concurrently scans a host list / CIDR / IP range for explicitly selected MIB OIDs.
func (s *SnmpService) ScanSubnet(
	baseTarget *model.SnmpTarget,
	ipRange string,
	oids []string,
	timeoutMs, retries, concurrency int,
	reachableOnly bool,
	enrichFn func([]model.SnmpMetric) []model.SnmpMetric,
) (*model.ScanSummary, *model.SnmpError) {
	if len(oids) == 0 {
		return nil, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "At least one OID in 'params.oids' is required for SCAN_SUBNET (use PING_RANGE for reachability sweeps)",
		}
	}

	hosts, snmpErr := ExpandIPTargets(ipRange)
	if snmpErr != nil {
		return nil, snmpErr
	}

	effTimeout := effectiveTimeout(timeoutMs, defaultScanTimeoutMs)
	effRetries := effectiveScanRetries(retries)
	effWorkers := clampConcurrency(concurrency, defaultScanConcurrency, len(hosts))

	start := time.Now()
	allResults := executeHostPool(hosts, effWorkers, func(host string) model.HostScanResult {
		t := cloneTargetForHost(baseTarget, host)
		hStart := time.Now()
		metrics, err := s.Get(t, oids, effTimeout, effRetries)
		latency := time.Since(hStart).Milliseconds()

		if err != nil {
			return model.HostScanResult{
				Host:      host,
				Port:      effectivePort(t.Port),
				Reachable: false,
				Status:    classifyHostError(err.Code),
				LatencyMs: latency,
				Error:     err.Message,
			}
		}

		if enrichFn != nil {
			metrics = enrichFn(metrics)
		}
		return model.HostScanResult{
			Host:      host,
			Port:      effectivePort(t.Port),
			Reachable: true,
			Status:    "UP",
			LatencyMs: latency,
			Metrics:   metrics,
		}
	})

	reachable := 0
	filtered := make([]model.HostScanResult, 0, len(allResults))
	for _, r := range allResults {
		if r.Reachable {
			reachable++
		}
		if !reachableOnly || r.Reachable {
			filtered = append(filtered, r)
		}
	}

	return &model.ScanSummary{
		IPRange:          ipRange,
		TotalHosts:       len(allResults),
		ReachableHosts:   reachable,
		UnreachableHosts: len(allResults) - reachable,
		DurationMs:       time.Since(start).Milliseconds(),
		Hosts:            filtered,
	}, nil
}

// CheckCredentials concurrently tests candidate v1/v2c communities against each host in ipRange.
func (s *SnmpService) CheckCredentials(
	baseTarget *model.SnmpTarget,
	ipRange string,
	communities []string,
	timeoutMs, retries, concurrency int,
) (*model.CredentialCheckSummary, *model.SnmpError) {
	hosts, snmpErr := ExpandIPTargets(ipRange)
	if snmpErr != nil {
		return nil, snmpErr
	}

	candidates := normalizeCommunities(communities, baseTarget)
	start := time.Now()
	effTimeout := effectiveTimeout(timeoutMs, defaultPingTimeoutMs)
	effRetries := effectiveScanRetries(retries)
	effWorkers := clampConcurrency(concurrency, defaultPingConcurrency, len(hosts))

	results := executeHostPool(hosts, effWorkers, func(host string) model.HostCredentialResult {
		matched := make([]string, 0)
		var bestLatency int64
		var sysDescr any
		var sysName any
		var lastErr string
		port := uint16(161)
		if baseTarget != nil {
			port = effectivePort(baseTarget.Port)
		}

		for _, comm := range candidates {
			t := cloneTargetForHost(baseTarget, host)
			if t.Version == "" || t.Version == model.Version3 {
				t.Version = model.Version2c
			}
			t.Community = comm

			hStart := time.Now()
			metrics, err := s.executeSingleGet(t, []string{oidSysDescr, oidSysName}, effTimeout, effRetries)
			latency := time.Since(hStart).Milliseconds()

			if err != nil {
				lastErr = err.Message
				// Connection refused means UDP port is closed — skip remaining communities on this host
				if err.Code == model.ErrConnectionRefuse {
					break
				}
				continue
			}

			matched = append(matched, comm)
			if len(matched) == 1 {
				bestLatency = latency
				for _, m := range metrics {
					switch m.OID {
					case oidSysDescr:
						sysDescr = m.Value
					case oidSysName:
						sysName = m.Value
					}
				}
			}
		}

		res := model.HostCredentialResult{
			Host:               host,
			Port:               port,
			Reachable:          len(matched) > 0,
			MatchedCommunities: matched,
			LatencyMs:          bestLatency,
			SysDescr:           sysDescr,
			SysName:            sysName,
		}
		if len(matched) > 0 {
			res.PrimaryCommunity = matched[0]
		} else {
			res.Error = lastErr
		}
		return res
	})

	matchedHosts := 0
	for _, r := range results {
		if r.Reachable {
			matchedHosts++
		}
	}

	return &model.CredentialCheckSummary{
		IPRange:           ipRange,
		TestedCommunities: candidates,
		TotalHosts:        len(results),
		MatchedHosts:      matchedHosts,
		DurationMs:        time.Since(start).Milliseconds(),
		Hosts:             results,
	}, nil
}

func executeHostPool[T any](hosts []string, workers int, fn func(host string) T) []T {
	results := make([]T, len(hosts))
	jobs := make(chan int, len(hosts))
	for i := range hosts {
		jobs <- i
	}
	close(jobs)

	var wg sync.WaitGroup
	for w := 0; w < workers; w++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			for idx := range jobs {
				results[idx] = fn(hosts[idx])
			}
		}()
	}
	wg.Wait()
	return results
}

func clampConcurrency(requested, defaultVal, hostCount int) int {
	w := requested
	if w <= 0 {
		w = defaultVal
	}
	if w > maxConcurrencyLimit {
		w = maxConcurrencyLimit
	}
	if hostCount > 0 && w > hostCount {
		w = hostCount
	}
	if w < 1 {
		w = 1
	}
	return w
}

func cloneTargetForHost(base *model.SnmpTarget, host string) *model.SnmpTarget {
	if base == nil {
		return &model.SnmpTarget{
			Host:      host,
			Port:      161,
			Version:   model.Version2c,
			Community: "public",
		}
	}
	copyTarget := *base
	copyTarget.Host = host
	if copyTarget.Version == "" {
		copyTarget.Version = model.Version2c
	}
	if copyTarget.Port == 0 {
		copyTarget.Port = 161
	}
	return &copyTarget
}

func normalizeCommunities(communities []string, baseTarget *model.SnmpTarget) []string {
	seen := make(map[string]struct{})
	out := make([]string, 0, len(communities)+2)
	for _, c := range communities {
		if c == "" {
			continue
		}
		if _, ok := seen[c]; !ok {
			seen[c] = struct{}{}
			out = append(out, c)
		}
	}
	if len(out) == 0 {
		if baseTarget != nil && baseTarget.Community != "" {
			out = append(out, baseTarget.Community)
		} else {
			out = append(out, "public", "private")
		}
	}
	return out
}

func effectiveTimeout(timeoutMs, defaultVal int) int {
	if timeoutMs <= 0 {
		return defaultVal
	}
	return timeoutMs
}

func effectiveScanRetries(retries int) int {
	if retries < 0 {
		return 0
	}
	return retries
}

func classifyHostError(code model.ErrorCode) string {
	switch code {
	case model.ErrSnmpTimeout:
		return "TIMEOUT"
	case model.ErrAuthFailed:
		return "AUTH_FAILED"
	case model.ErrConnectionRefuse:
		return "CONNECTION_REFUSED"
	default:
		return "DOWN"
	}
}

func expandCIDR(cidr string) ([]string, error) {
	_, ipNet, err := net.ParseCIDR(cidr)
	if err != nil {
		return nil, fmt.Errorf("invalid CIDR '%s': %w", cidr, err)
	}
	ip4 := ipNet.IP.To4()
	if ip4 == nil {
		return nil, fmt.Errorf("only IPv4 CIDR ranges are supported for scanning: %s", cidr)
	}

	ones, bits := ipNet.Mask.Size()
	total := uint64(1) << (bits - ones)
	if total > maxScanHosts+2 {
		return nil, fmt.Errorf("CIDR '%s' contains %d addresses (max allowed %d)", cidr, total, maxScanHosts)
	}

	base := binary.BigEndian.Uint32(ip4)
	startIdx := uint64(0)
	endIdx := total
	// Skip network and broadcast addresses for /30 and larger subnets
	if ones <= 30 {
		startIdx = 1
		endIdx = total - 1
	}

	hosts := make([]string, 0, endIdx-startIdx)
	for i := startIdx; i < endIdx; i++ {
		buf := make([]byte, 4)
		binary.BigEndian.PutUint32(buf, base+uint32(i))
		hosts = append(hosts, net.IP(buf).String())
	}
	return hosts, nil
}

func expandDashRange(expr string) ([]string, error) {
	parts := strings.SplitN(expr, "-", 2)
	if len(parts) != 2 {
		return nil, fmt.Errorf("invalid IP range: %s", expr)
	}
	startStr := strings.TrimSpace(parts[0])
	endStr := strings.TrimSpace(parts[1])

	startIP := net.ParseIP(startStr).To4()
	if startIP == nil {
		return nil, fmt.Errorf("invalid start IPv4 address '%s'", startStr)
	}

	var endIP net.IP
	if !strings.Contains(endStr, ".") {
		lastOctet, err := strconv.Atoi(endStr)
		if err != nil || lastOctet < 0 || lastOctet > 255 {
			return nil, fmt.Errorf("invalid shorthand range end octet '%s'", endStr)
		}
		endIP = make(net.IP, 4)
		copy(endIP, startIP)
		endIP[3] = byte(lastOctet)
	} else {
		endIP = net.ParseIP(endStr).To4()
		if endIP == nil {
			return nil, fmt.Errorf("invalid end IPv4 address '%s'", endStr)
		}
	}

	startInt := binary.BigEndian.Uint32(startIP)
	endInt := binary.BigEndian.Uint32(endIP)
	if endInt < startInt {
		return nil, fmt.Errorf("range end IP %s is less than start IP %s", endIP, startIP)
	}
	if uint64(endInt-startInt)+1 > maxScanHosts {
		return nil, fmt.Errorf("IP range '%s' exceeds maximum of %d hosts", expr, maxScanHosts)
	}

	hosts := make([]string, 0, endInt-startInt+1)
	for cur := startInt; cur <= endInt; cur++ {
		buf := make([]byte, 4)
		binary.BigEndian.PutUint32(buf, cur)
		hosts = append(hosts, net.IP(buf).String())
	}
	return hosts, nil
}
