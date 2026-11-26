package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * for SNMP_SET variables.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SetVariable {

    private String oid;
    private String type;
    private Object value;

    public SetVariable() {}

    public SetVariable(String oid, String type, Object value) {
        this.oid = oid;
        this.type = type;
        this.value = value;
    }

    public String getOid() { return oid; }
    public void setOid(String oid) { this.oid = oid; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public Object getValue() { return value; }
    public void setValue(Object value) { this.value = value; }
}
