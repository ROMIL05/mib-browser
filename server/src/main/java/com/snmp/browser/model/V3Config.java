package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * representing SNMPv3 User-based Security Model (USM) configuration.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class V3Config {

    private String securityName;
    private String securityLevel;
    private String authProtocol;
    private String authPassword;
    private String privProtocol;
    private String privPassword;
    private String contextName;
    private String engineId;

    public V3Config() {}

    public V3Config(String securityName, String securityLevel, String authProtocol,
                    String authPassword, String privProtocol, String privPassword,
                    String contextName, String engineId) {
        this.securityName = securityName;
        this.securityLevel = securityLevel;
        this.authProtocol = authProtocol;
        this.authPassword = authPassword;
        this.privProtocol = privProtocol;
        this.privPassword = privPassword;
        this.contextName = contextName;
        this.engineId = engineId;
    }

    public String getSecurityName() { return securityName; }
    public void setSecurityName(String securityName) { this.securityName = securityName; }

    public String getSecurityLevel() { return securityLevel; }
    public void setSecurityLevel(String securityLevel) { this.securityLevel = securityLevel; }

    public String getAuthProtocol() { return authProtocol; }
    public void setAuthProtocol(String authProtocol) { this.authProtocol = authProtocol; }

    public String getAuthPassword() { return authPassword; }
    public void setAuthPassword(String authPassword) { this.authPassword = authPassword; }

    public String getPrivProtocol() { return privProtocol; }
    public void setPrivProtocol(String privProtocol) { this.privProtocol = privProtocol; }

    public String getPrivPassword() { return privPassword; }
    public void setPrivPassword(String privPassword) { this.privPassword = privPassword; }

    public String getContextName() { return contextName; }
    public void setContextName(String contextName) { this.contextName = contextName; }

    public String getEngineId() { return engineId; }
    public void setEngineId(String engineId) { this.engineId = engineId; }
}
