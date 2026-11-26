package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Request DTO for REST SNMP query endpoints (/api/v1/snmp/*).
 * Supports executing operations either against a saved DeviceProfile (via profileId)
 * or an ad-hoc SnmpTarget.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SnmpQueryRequest {

    private String profileId;
    private SnmpTarget target;
    private List<String> oids;
    private Integer nonRepeaters;
    private Integer maxRepetitions;
    private List<SetVariable> setVariables;
    private Integer timeoutMs;
    private Integer retries;

    public SnmpQueryRequest() {}

    public SnmpQueryRequest(String profileId, SnmpTarget target, List<String> oids,
                            Integer nonRepeaters, Integer maxRepetitions,
                            List<SetVariable> setVariables, Integer timeoutMs, Integer retries) {
        this.profileId = profileId;
        this.target = target;
        this.oids = oids;
        this.nonRepeaters = nonRepeaters;
        this.maxRepetitions = maxRepetitions;
        this.setVariables = setVariables;
        this.timeoutMs = timeoutMs;
        this.retries = retries;
    }

    public String getProfileId() { return profileId; }
    public void setProfileId(String profileId) { this.profileId = profileId; }

    public SnmpTarget getTarget() { return target; }
    public void setTarget(SnmpTarget target) { this.target = target; }

    public List<String> getOids() { return oids; }
    public void setOids(List<String> oids) { this.oids = oids; }

    public Integer getNonRepeaters() { return nonRepeaters; }
    public void setNonRepeaters(Integer nonRepeaters) { this.nonRepeaters = nonRepeaters; }

    public Integer getMaxRepetitions() { return maxRepetitions; }
    public void setMaxRepetitions(Integer maxRepetitions) { this.maxRepetitions = maxRepetitions; }

    public List<SetVariable> getSetVariables() { return setVariables; }
    public void setSetVariables(List<SetVariable> setVariables) { this.setVariables = setVariables; }

    public Integer getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(Integer timeoutMs) { this.timeoutMs = timeoutMs; }

    public Integer getRetries() { return retries; }
    public void setRetries(Integer retries) { this.retries = retries; }
}
