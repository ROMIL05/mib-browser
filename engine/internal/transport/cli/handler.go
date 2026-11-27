package cli

import (
	"encoding/json"
	"fmt"
	"io"
	"time"

	"snmp-engine/internal/controller"
	"snmp-engine/internal/domain/model"
	"snmp-engine/internal/service/mib"
	"snmp-engine/internal/service/snmp"
)

// EngineVersion defines the current engine release
const EngineVersion = "1.0.0"

// Handler manages standard I/O streams and delegates parsed requests to controllers.
type Handler struct {
	in         io.Reader
	out        io.Writer
	err        io.Writer
	controller *controller.SnmpController
}

// NewHandler constructs an initialized CLI I/O handler.
func NewHandler(in io.Reader, out io.Writer, err io.Writer) *Handler {
	mibSvc, mibErr := mib.NewMibService()
	if mibErr != nil {
		fmt.Fprintf(err, "Warning: failed to load embedded MIBs: %v\n", mibErr)
	}
	return &Handler{
		in:         in,
		out:        out,
		err:        err,
		controller: controller.NewSnmpController(snmp.NewSnmpService(), mibSvc),
	}
}

// Execute reads a single RequestEnvelope from stdin, delegates to SnmpController, and writes ResponseEnvelope to stdout.
func (h *Handler) Execute() error {
	startTime := time.Now()

	payload, err := io.ReadAll(h.in)
	if err != nil {
		return h.writeError("", model.ErrInvalidRequest, "Failed to read request from stdin", err.Error(), startTime)
	}

	if len(payload) == 0 {
		return h.writeError("", model.ErrInvalidRequest, "Empty request payload received on stdin", "Expected JSON RequestEnvelope", startTime)
	}

	var req model.RequestEnvelope
	if err := json.Unmarshal(payload, &req); err != nil {
		return h.writeError("", model.ErrInvalidRequest, "Invalid JSON envelope format", err.Error(), startTime)
	}

	if req.RequestID == "" {
		req.RequestID = fmt.Sprintf("req-auto-%d", time.Now().UnixNano())
	}

	resp := h.controller.Handle(req)
	return h.writeResponse(resp)
}

func (h *Handler) writeResponse(resp model.ResponseEnvelope) error {
	encoder := json.NewEncoder(h.out)
	encoder.SetEscapeHTML(false)
	return encoder.Encode(resp)
}

func (h *Handler) writeError(reqID string, code model.ErrorCode, msg string, details string, startTime time.Time) error {
	resp := model.ResponseEnvelope{
		RequestID:       reqID,
		Status:          model.StatusError,
		ExecutionTimeMs: time.Since(startTime).Milliseconds(),
		Error: &model.SnmpError{
			Code:    code,
			Message: msg,
			Details: details,
		},
	}
	return h.writeResponse(resp)
}
