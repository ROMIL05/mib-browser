package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Enterprise JavaBean DTO for MIB Scanner, SNMP Range Ping, and Community/Credential Checker.
 * Concurrency is controlled dynamically by Vert.x and never accepted from frontend clients.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ScannerRequest {

    private String ipRange;
    private String profileId;
    private SnmpTarget target;
    private Integer port;
    private String version;
    private String community;
    private List<String> oids;
    private List<String> communities;
    private Integer timeoutMs;
    private Integer retries;
    private Boolean reachableOnly;
    private Boolean async;

    public ScannerRequest() {}

    public String getIpRange() { return ipRange; }
    public void setIpRange(String ipRange) { this.ipRange = ipRange; }

    public String getProfileId() { return profileId; }
    public void setProfileId(String profileId) { this.profileId = profileId; }

    public SnmpTarget getTarget() { return target; }
    public void setTarget(SnmpTarget target) { this.target = target; }

    public Integer getPort() { return port; }
    public void setPort(Integer port) { this.port = port; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getCommunity() { return community; }
    public void setCommunity(String community) { this.community = community; }

    public List<String> getOids() { return oids; }
    public void setOids(List<String> oids) { this.oids = oids; }

    public List<String> getCommunities() { return communities; }
    public void setCommunities(List<String> communities) { this.communities = communities; }

    public Integer getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(Integer timeoutMs) { this.timeoutMs = timeoutMs; }

    public Integer getRetries() { return retries; }
    public void setRetries(Integer retries) { this.retries = retries; }

    public Boolean getReachableOnly() { return reachableOnly; }
    public void setReachableOnly(Boolean reachableOnly) { this.reachableOnly = reachableOnly; }

    public Boolean getAsync() { return async; }
    public void setAsync(Boolean async) { this.async = async; }
}
