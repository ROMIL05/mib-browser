package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * representing an SNMP Target.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SnmpTarget {

    private String host;
    private int port = 161;
    private String version = "v2c";
    private String community;
    private V3Config v3;

    public SnmpTarget() {}

    public SnmpTarget(String host, int port, String version, String community, V3Config v3) {
        this.host = host;
        this.port = (port > 0) ? port : 161;
        this.version = (version != null && !version.isBlank()) ? version : "v2c";
        this.community = community;
        this.v3 = v3;
    }

    public String getHost() { return host; }
    public void setHost(String host) { this.host = host; }

    public int getPort() { return port; }
    public void setPort(int port) { this.port = port; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getCommunity() { return community; }
    public void setCommunity(String community) { this.community = community; }

    public V3Config getV3() { return v3; }
    public void setV3(V3Config v3) { this.v3 = v3; }
}
