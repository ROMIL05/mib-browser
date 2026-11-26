package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Response Envelope from Go Engine.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ResponseEnvelope {

    private String requestId;
    private String status;
    private long executionTimeMs;
    private Object data;
    private SnmpError error;

    public ResponseEnvelope() {}

    public ResponseEnvelope(String requestId, String status, long executionTimeMs, Object data, SnmpError error) {
        this.requestId = requestId;
        this.status = status;
        this.executionTimeMs = executionTimeMs;
        this.data = data;
        this.error = error;
    }

    public boolean isSuccess() {
        return "SUCCESS".equalsIgnoreCase(this.status);
    }

    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public long getExecutionTimeMs() { return executionTimeMs; }
    public void setExecutionTimeMs(long executionTimeMs) { this.executionTimeMs = executionTimeMs; }

    public Object getData() { return data; }
    public void setData(Object data) { this.data = data; }

    public SnmpError getError() { return error; }
    public void setError(SnmpError error) { this.error = error; }
}
