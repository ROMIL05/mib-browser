package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * for SNMP Trap events.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TrapEvent {

    private String streamType;
    private long timestamp;
    private String sourceIp;
    private String version;
    private String enterprise;
    private Integer genericTrap;
    private Integer specificTrap;
    private String trapOid;
    private String trapName;
    private List<SnmpMetric> variables;

    public TrapEvent() {}

    public TrapEvent(String streamType, long timestamp, String sourceIp, String version,
                     String enterprise, Integer genericTrap, Integer specificTrap,
                     String trapOid, String trapName, List<SnmpMetric> variables) {
        this.streamType = streamType;
        this.timestamp = timestamp;
        this.sourceIp = sourceIp;
        this.version = version;
        this.enterprise = enterprise;
        this.genericTrap = genericTrap;
        this.specificTrap = specificTrap;
        this.trapOid = trapOid;
        this.trapName = trapName;
        this.variables = variables;
    }

    public String getStreamType() { return streamType; }
    public void setStreamType(String streamType) { this.streamType = streamType; }

    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }

    public String getSourceIp() { return sourceIp; }
    public void setSourceIp(String sourceIp) { this.sourceIp = sourceIp; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getEnterprise() { return enterprise; }
    public void setEnterprise(String enterprise) { this.enterprise = enterprise; }

    public Integer getGenericTrap() { return genericTrap; }
    public void setGenericTrap(Integer genericTrap) { this.genericTrap = genericTrap; }

    public Integer getSpecificTrap() { return specificTrap; }
    public void setSpecificTrap(Integer specificTrap) { this.specificTrap = specificTrap; }

    public String getTrapOid() { return trapOid; }
    public void setTrapOid(String trapOid) { this.trapOid = trapOid; }

    public String getTrapName() { return trapName; }
    public void setTrapName(String trapName) { this.trapName = trapName; }

    public List<SnmpMetric> getVariables() { return variables; }
    public void setVariables(List<SnmpMetric> variables) { this.variables = variables; }
}
