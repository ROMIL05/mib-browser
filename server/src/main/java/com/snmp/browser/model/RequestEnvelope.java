package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

/**
 * Request Envelope for Go Engine execution.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class RequestEnvelope {

    private String requestId;
    private String action;
    private int timeoutMs = 3000;
    private int retries = 1;
    private SnmpTarget target;
    private RequestParams params;

    public RequestEnvelope() {
        this.requestId = UUID.randomUUID().toString();
    }

    public RequestEnvelope(String requestId, String action, int timeoutMs, int retries,
                           SnmpTarget target, RequestParams params) {
        this.requestId = (requestId != null && !requestId.isBlank()) ? requestId : UUID.randomUUID().toString();
        this.action = action;
        this.timeoutMs = (timeoutMs > 0) ? timeoutMs : 3000;
        this.retries = (retries >= 0) ? retries : 1;
        this.target = target;
        this.params = params;
    }

    public String getRequestId() { return requestId; }
    public void setRequestId(String requestId) { this.requestId = requestId; }

    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }

    public int getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }

    public int getRetries() { return retries; }
    public void setRetries(int retries) { this.retries = retries; }

    public SnmpTarget getTarget() { return target; }
    public void setTarget(SnmpTarget target) { this.target = target; }

    public RequestParams getParams() { return params; }
    public void setParams(RequestParams params) { this.params = params; }
}
