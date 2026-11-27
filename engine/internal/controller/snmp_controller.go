package controller

import (
	"fmt"
	"strings"
	"time"

	"snmp-engine/internal/domain/model"
	"snmp-engine/internal/service/mib"
	"snmp-engine/internal/service/snmp"
)

// SnmpController routes parsed RequestEnvelopes to SNMP and MIB domain services.
type SnmpController struct {
	snmpService *snmp.SnmpService
	mibService  *mib.MibService
}

// NewSnmpController creates an initialized SnmpController.
func NewSnmpController(snmpService *snmp.SnmpService, mibService *mib.MibService) *SnmpController {
	return &SnmpController{
		snmpService: snmpService,
		mibService:  mibService,
	}
}

// Handle executes the action defined in RequestEnvelope and returns a ResponseEnvelope.
func (c *SnmpController) Handle(req model.RequestEnvelope) model.ResponseEnvelope {
	startTime := time.Now()

	// Route local MIB operations (do not require an SNMP network target)
	switch req.Action {
	case model.ActionMibListModules:
		if c.mibService == nil {
			return errorResponse(req.RequestID, startTime, &model.SnmpError{
				Code:    model.ErrInternalError,
				Message: "MIB service is not initialized",
			})
		}
		modules := c.mibService.ListModules()
		return successResponse(req.RequestID, startTime, map[string]any{
			"modules": modules,
			"count":   len(modules),
		})

	case model.ActionMibTree:
		parentOID := ""
		if req.Params != nil {
			parentOID = req.Params.ParentOID
		}
		nodes := c.mibService.GetChildren(parentOID)
		return successResponse(req.RequestID, startTime, map[string]any{
			"parentOid": strings.TrimPrefix(strings.TrimSpace(parentOID), "."),
			"nodes":     nodes,
			"count":     len(nodes),
		})

	case model.ActionMibLookup:
		query := ""
		if req.Params != nil {
			if len(req.Params.OIDs) > 0 {
				query = req.Params.OIDs[0]
			} else {
				query = req.Params.Query
			}
		}
		if strings.TrimSpace(query) == "" {
			return errorResponse(req.RequestID, startTime, &model.SnmpError{
				Code:    model.ErrInvalidRequest,
				Message: "OID or symbol query is required for MIB_LOOKUP",
			})
		}
		var res *model.MibLookupResult
		var found bool
		if isNumericOID(query) {
			res, found = c.mibService.LookupOID(query)
		} else {
			res, found = c.mibService.LookupByName(query)
		}
		if !found {
			return errorResponse(req.RequestID, startTime, &model.SnmpError{
				Code:    model.ErrNoSuchName,
				Message: fmt.Sprintf("No MIB definition found for '%s'", query),
			})
		}
		return successResponse(req.RequestID, startTime, res)

	case model.ActionMibSearch:
		query := ""
		limit := 50
		if req.Params != nil {
			query = req.Params.Query
			if req.Params.Limit > 0 {
				limit = req.Params.Limit
			}
		}
		nodes := c.mibService.Search(query, limit)
		return successResponse(req.RequestID, startTime, map[string]any{
			"query": query,
			"nodes": nodes,
			"count": len(nodes),
		})

	case model.ActionParseMib:
		filePath := ""
		if req.Params != nil {
			filePath = req.Params.MibFilePath
		}
		parsed, snmpErr := c.mibService.ParseMibFile(filePath, req.TimeoutMs)
		if snmpErr != nil {
			return errorResponse(req.RequestID, startTime, snmpErr)
		}
		return successResponse(req.RequestID, startTime, parsed)

	case model.ActionPingRange:
		ipRange := resolveIPRange(req)
		concurrency := 0
		reachableOnly := false
		if req.Params != nil {
			concurrency = req.Params.Concurrency
			reachableOnly = req.Params.ReachableOnly
		}
		summary, snmpErr := c.snmpService.PingRange(req.Target, ipRange, req.TimeoutMs, req.Retries, concurrency, reachableOnly)
		if snmpErr != nil {
			return errorResponse(req.RequestID, startTime, snmpErr)
		}
		return successResponse(req.RequestID, startTime, summary)

	case model.ActionScanSubnet:
		ipRange := resolveIPRange(req)
		var oids []string
		concurrency := 0
		reachableOnly := false
		if req.Params != nil {
			oids = c.resolveOidsIfNamed(req.Params.OIDs)
			concurrency = req.Params.Concurrency
			reachableOnly = req.Params.ReachableOnly
		}
		summary, snmpErr := c.snmpService.ScanSubnet(req.Target, ipRange, oids, req.TimeoutMs, req.Retries, concurrency, reachableOnly, c.enrichMetrics)
		if snmpErr != nil {
			return errorResponse(req.RequestID, startTime, snmpErr)
		}
		return successResponse(req.RequestID, startTime, summary)

	case model.ActionCheckCredentials:
		ipRange := resolveIPRange(req)
		var communities []string
		concurrency := 0
		if req.Params != nil {
			communities = req.Params.Communities
			concurrency = req.Params.Concurrency
		}
		summary, snmpErr := c.snmpService.CheckCredentials(req.Target, ipRange, communities, req.TimeoutMs, req.Retries, concurrency)
		if snmpErr != nil {
			return errorResponse(req.RequestID, startTime, snmpErr)
		}
		return successResponse(req.RequestID, startTime, summary)
	}

	// All SNMP network actions require a valid target host
	if req.Target == nil || req.Target.Host == "" {
		return errorResponse(req.RequestID, startTime, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: "Target host is required",
		})
	}

	switch req.Action {
	case model.ActionSnmpPing:
		data, err := c.snmpService.Ping(req.Target, req.TimeoutMs, req.Retries)
		if err != nil {
			return errorResponse(req.RequestID, startTime, err)
		}
		if rawMetrics, ok := data["metrics"].([]model.SnmpMetric); ok {
			data["metrics"] = c.enrichMetrics(rawMetrics)
		}
		return successResponse(req.RequestID, startTime, data)

	case model.ActionSnmpGet:
		oids := extractOIDs(req.Params)
		metrics, err := c.snmpService.Get(req.Target, oids, req.TimeoutMs, req.Retries)
		if err != nil {
			return errorResponse(req.RequestID, startTime, err)
		}
		enriched := c.enrichMetrics(metrics)
		return successResponse(req.RequestID, startTime, map[string]any{
			"results": enriched,
			"count":   len(enriched),
		})

	case model.ActionSnmpGetNext:
		oids := extractOIDs(req.Params)
		metrics, err := c.snmpService.GetNext(req.Target, oids, req.TimeoutMs, req.Retries)
		if err != nil {
			return errorResponse(req.RequestID, startTime, err)
		}
		enriched := c.enrichMetrics(metrics)
		return successResponse(req.RequestID, startTime, map[string]any{
			"results": enriched,
			"count":   len(enriched),
		})

	case model.ActionSnmpGetBulk:
		oids := extractOIDs(req.Params)
		nonRepeaters, maxRepetitions := 0, 10
		if req.Params != nil {
			nonRepeaters = req.Params.NonRepeaters
			if req.Params.MaxRepetitions > 0 {
				maxRepetitions = req.Params.MaxRepetitions
			}
		}
		metrics, err := c.snmpService.GetBulk(req.Target, oids, nonRepeaters, maxRepetitions, req.TimeoutMs, req.Retries)
		if err != nil {
			return errorResponse(req.RequestID, startTime, err)
		}
		enriched := c.enrichMetrics(metrics)
		return successResponse(req.RequestID, startTime, map[string]any{
			"results": enriched,
			"count":   len(enriched),
		})

	case model.ActionSnmpWalk:
		oids := extractOIDs(req.Params)
		if len(oids) == 0 {
			return errorResponse(req.RequestID, startTime, &model.SnmpError{
				Code:    model.ErrInvalidRequest,
				Message: "A root OID in params.oids[0] is required for SNMP_WALK",
			})
		}
		metrics, err := c.snmpService.Walk(req.Target, oids[0], req.TimeoutMs, req.Retries)
		if err != nil {
			return errorResponse(req.RequestID, startTime, err)
		}
		enriched := c.enrichMetrics(metrics)
		return successResponse(req.RequestID, startTime, map[string]any{
			"results": enriched,
			"count":   len(enriched),
		})

	case model.ActionSnmpSet:
		var setVars []model.SetVariable
		if req.Params != nil {
			setVars = req.Params.SetVariables
		}
		metrics, err := c.snmpService.Set(req.Target, setVars, req.TimeoutMs, req.Retries)
		if err != nil {
			return errorResponse(req.RequestID, startTime, err)
		}
		enriched := c.enrichMetrics(metrics)
		return successResponse(req.RequestID, startTime, map[string]any{
			"results": enriched,
			"count":   len(enriched),
		})

	case model.ActionSnmpTable:
		oids := extractOIDs(req.Params)
		tableOid := ""
		if len(oids) > 0 {
			tableOid = oids[0]
		} else if req.Params != nil {
			tableOid = req.Params.Query
		}
		table, err := c.snmpService.GetTable(req.Target, tableOid, req.TimeoutMs, req.Retries, c.mibService, c.enrichMetrics)
		if err != nil {
			return errorResponse(req.RequestID, startTime, err)
		}
		return successResponse(req.RequestID, startTime, table)

	default:
		return errorResponse(req.RequestID, startTime, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: fmt.Sprintf("Unsupported or unimplemented action: %s", req.Action),
		})
	}
}

func (c *SnmpController) enrichMetrics(metrics []model.SnmpMetric) []model.SnmpMetric {
	if c.mibService == nil || len(metrics) == 0 {
		return metrics
	}
	for i := range metrics {
		if res, ok := c.mibService.LookupOID(metrics[i].OID); ok {
			metrics[i].Name = res.FullName
			if metrics[i].Type == "Integer" && metrics[i].FormattedValue == "" {
				if intVal, ok := toInt64(metrics[i].Value); ok {
					if enumLabel := c.mibService.ResolveEnumLabel(metrics[i].OID, intVal); enumLabel != "" {
						metrics[i].FormattedValue = enumLabel
					}
				}
			}
		}
	}
	return metrics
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

func isNumericOID(s string) bool {
	clean := strings.TrimPrefix(strings.TrimSpace(s), ".")
	if clean == "" {
		return false
	}
	for _, r := range clean {
		if (r < '0' || r > '9') && r != '.' {
			return false
		}
	}
	return true
}

func extractOIDs(params *model.RequestParams) []string {
	if params == nil {
		return nil
	}
	return params.OIDs
}

func resolveIPRange(req model.RequestEnvelope) string {
	if req.Params != nil && strings.TrimSpace(req.Params.IPRange) != "" {
		return req.Params.IPRange
	}
	if req.Target != nil {
		return req.Target.Host
	}
	return ""
}

func (c *SnmpController) resolveOidsIfNamed(oids []string) []string {
	if len(oids) == 0 || c.mibService == nil {
		return oids
	}
	resolved := make([]string, len(oids))
	for i, raw := range oids {
		trimmed := strings.TrimSpace(raw)
		if trimmed == "" || isNumericOID(trimmed) {
			resolved[i] = raw
			continue
		}
		if res, ok := c.mibService.LookupByName(trimmed); ok {
			resolved[i] = res.MatchedOID
			continue
		}
		if dot := strings.IndexByte(trimmed, '.'); dot > 0 {
			prefix := trimmed[:dot]
			suffix := trimmed[dot+1:]
			if isNumericOID(suffix) {
				if res, ok := c.mibService.LookupByName(prefix); ok {
					resolved[i] = res.MatchedOID + "." + suffix
					continue
				}
			}
		}
		resolved[i] = raw
	}
	return resolved
}

func successResponse(reqID string, startTime time.Time, data any) model.ResponseEnvelope {
	return model.ResponseEnvelope{
		RequestID:       reqID,
		Status:          model.StatusSuccess,
		ExecutionTimeMs: time.Since(startTime).Milliseconds(),
		Data:            data,
	}
}

func errorResponse(reqID string, startTime time.Time, snmpErr *model.SnmpError) model.ResponseEnvelope {
	return model.ResponseEnvelope{
		RequestID:       reqID,
		Status:          model.StatusError,
		ExecutionTimeMs: time.Since(startTime).Milliseconds(),
		Error:           snmpErr,
	}
}
