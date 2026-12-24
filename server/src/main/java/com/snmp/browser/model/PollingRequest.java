package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Enterprise JavaBean DTO for subscribing to a live SNMP polling/graphing session.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PollingRequest {

    private String sessionId;
    private String subscriberId;
    private String profileId;
    private SnmpTarget target;
    private List<String> oids;
    private Integer pollIntervalMs;
    private Integer timeoutMs;
    private Integer retries;

    public PollingRequest() {}

    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }

    public String getSubscriberId() { return subscriberId; }
    public void setSubscriberId(String subscriberId) { this.subscriberId = subscriberId; }

    public String getProfileId() { return profileId; }
    public void setProfileId(String profileId) { this.profileId = profileId; }

    public SnmpTarget getTarget() { return target; }
    public void setTarget(SnmpTarget target) { this.target = target; }

    public List<String> getOids() { return oids; }
    public void setOids(List<String> oids) { this.oids = oids; }

    public Integer getPollIntervalMs() { return pollIntervalMs; }
    public void setPollIntervalMs(Integer pollIntervalMs) { this.pollIntervalMs = pollIntervalMs; }

    public Integer getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(Integer timeoutMs) { this.timeoutMs = timeoutMs; }

    public Integer getRetries() { return retries; }
    public void setRetries(Integer retries) { this.retries = retries; }
}
