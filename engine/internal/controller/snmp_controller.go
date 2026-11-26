package controller

import (
	"fmt"
	"time"

	"snmp-engine/internal/domain/model"
	"snmp-engine/internal/service/snmp"
)

// SnmpController routes parsed RequestEnvelopes to the appropriate domain service.
type SnmpController struct {
	snmpService *snmp.SnmpService
}

// NewSnmpController creates an initialized SnmpController.
func NewSnmpController(snmpService *snmp.SnmpService) *SnmpController {
	return &SnmpController{
		snmpService: snmpService,
	}
}

// Handle executes the action defined in RequestEnvelope and returns a ResponseEnvelope.
func (c *SnmpController) Handle(req model.RequestEnvelope) model.ResponseEnvelope {
	startTime := time.Now()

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
		return successResponse(req.RequestID, startTime, data)

	case model.ActionSnmpGet:
		oids := extractOIDs(req.Params)
		metrics, err := c.snmpService.Get(req.Target, oids, req.TimeoutMs, req.Retries)
		if err != nil {
			return errorResponse(req.RequestID, startTime, err)
		}
		return successResponse(req.RequestID, startTime, map[string]any{
			"results": metrics,
			"count":   len(metrics),
		})

	case model.ActionSnmpGetNext:
		oids := extractOIDs(req.Params)
		metrics, err := c.snmpService.GetNext(req.Target, oids, req.TimeoutMs, req.Retries)
		if err != nil {
			return errorResponse(req.RequestID, startTime, err)
		}
		return successResponse(req.RequestID, startTime, map[string]any{
			"results": metrics,
			"count":   len(metrics),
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
		return successResponse(req.RequestID, startTime, map[string]any{
			"results": metrics,
			"count":   len(metrics),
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
		return successResponse(req.RequestID, startTime, map[string]any{
			"results": metrics,
			"count":   len(metrics),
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
		return successResponse(req.RequestID, startTime, map[string]any{
			"results": metrics,
			"count":   len(metrics),
		})

	default:
		return errorResponse(req.RequestID, startTime, &model.SnmpError{
			Code:    model.ErrInvalidRequest,
			Message: fmt.Sprintf("Unsupported or unimplemented action: %s", req.Action),
		})
	}
}

func extractOIDs(params *model.RequestParams) []string {
	if params == nil {
		return nil
	}
	return params.OIDs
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
