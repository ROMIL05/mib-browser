package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Enterprise JavaBean representing an enriched, persisted SNMP Trap or Inform event.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ReceivedTrap {

    private String id;
    private Instant receivedAt;
    private String sourceIp;
    private String deviceId;
    private String deviceName;
    private String version;
    private boolean isInform;
    private String enterprise;
    private int genericTrap;
    private int specificTrap;
    private String trapOid;
    private String trapName;
    private String severity = "INFO";
    private String matchedProfileId;
    private String matchedProfileName;
    private List<Map<String, Object>> variables;
    private int forwardedCount;

    public ReceivedTrap() {
        this.id = UUID.randomUUID().toString();
        this.receivedAt = Instant.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public Instant getReceivedAt() { return receivedAt; }
    public void setReceivedAt(Instant receivedAt) { this.receivedAt = receivedAt; }

    public String getSourceIp() { return sourceIp; }
    public void setSourceIp(String sourceIp) { this.sourceIp = sourceIp; }

    public String getDeviceId() { return deviceId; }
    public void setDeviceId(String deviceId) { this.deviceId = deviceId; }

    public String getDeviceName() { return deviceName; }
    public void setDeviceName(String deviceName) { this.deviceName = deviceName; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    @JsonProperty("isInform")
    public boolean isInform() { return isInform; }
    @JsonProperty("isInform")
    public void setInform(boolean inform) { isInform = inform; }

    public String getEnterprise() { return enterprise; }
    public void setEnterprise(String enterprise) { this.enterprise = enterprise; }

    public int getGenericTrap() { return genericTrap; }
    public void setGenericTrap(int genericTrap) { this.genericTrap = genericTrap; }

    public int getSpecificTrap() { return specificTrap; }
    public void setSpecificTrap(int specificTrap) { this.specificTrap = specificTrap; }

    public String getTrapOid() { return trapOid; }
    public void setTrapOid(String trapOid) { this.trapOid = trapOid; }

    public String getTrapName() { return trapName; }
    public void setTrapName(String trapName) { this.trapName = trapName; }

    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }

    public String getMatchedProfileId() { return matchedProfileId; }
    public void setMatchedProfileId(String matchedProfileId) { this.matchedProfileId = matchedProfileId; }

    public String getMatchedProfileName() { return matchedProfileName; }
    public void setMatchedProfileName(String matchedProfileName) { this.matchedProfileName = matchedProfileName; }

    public List<Map<String, Object>> getVariables() { return variables; }
    public void setVariables(List<Map<String, Object>> variables) { this.variables = variables; }

    public int getForwardedCount() { return forwardedCount; }
    public void setForwardedCount(int forwardedCount) { this.forwardedCount = forwardedCount; }
}
