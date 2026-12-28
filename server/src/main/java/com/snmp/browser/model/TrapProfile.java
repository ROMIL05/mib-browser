package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Enterprise JavaBean representing an SNMP Trap Profile (matching rule, severity, and forward targets).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TrapProfile {

    private String id;
    private String name;
    private String trapOid;
    private String severity = "INFO";
    private String description;
    private boolean enabled = true;
    private List<String> forwardTargetIds;
    private Instant createdAt;
    private Instant updatedAt;

    public TrapProfile() {
        this.id = UUID.randomUUID().toString();
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getTrapOid() { return trapOid; }
    public void setTrapOid(String trapOid) { this.trapOid = trapOid; }

    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public List<String> getForwardTargetIds() { return forwardTargetIds; }
    public void setForwardTargetIds(List<String> forwardTargetIds) { this.forwardTargetIds = forwardTargetIds; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
