package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Enterprise JavaBean representing a MIB OID Tree Node.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class MibNode {

    private String oid;
    private String parentOid;
    private long arc;
    private String name;
    private String module;
    private String kind;
    private String access;
    private String status;
    private String syntax;
    private String units;
    private String hint;
    private String description;
    private List<MibEnumValue> enums;
    private List<String> children;

    public MibNode() {}

    public String getOid() { return oid; }
    public void setOid(String oid) { this.oid = oid; }

    public String getParentOid() { return parentOid; }
    public void setParentOid(String parentOid) { this.parentOid = parentOid; }

    public long getArc() { return arc; }
    public void setArc(long arc) { this.arc = arc; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getModule() { return module; }
    public void setModule(String module) { this.module = module; }

    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }

    public String getAccess() { return access; }
    public void setAccess(String access) { this.access = access; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getSyntax() { return syntax; }
    public void setSyntax(String syntax) { this.syntax = syntax; }

    public String getUnits() { return units; }
    public void setUnits(String units) { this.units = units; }

    public String getHint() { return hint; }
    public void setHint(String hint) { this.hint = hint; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public List<MibEnumValue> getEnums() { return enums; }
    public void setEnums(List<MibEnumValue> enums) { this.enums = enums; }

    public List<String> getChildren() { return children; }
    public void setChildren(List<String> children) { this.children = children; }
}
