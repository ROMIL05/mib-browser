package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * representing an SNMP Metric (OID-value binding).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SnmpMetric {

    private String oid;
    private String name;
    private String type;
    private Object value;
    private String formattedValue;

    public SnmpMetric() {}

    public SnmpMetric(String oid, String name, String type, Object value, String formattedValue) {
        this.oid = oid;
        this.name = name;
        this.type = type;
        this.value = value;
        this.formattedValue = formattedValue;
    }

    public String getOid() { return oid; }
    public void setOid(String oid) { this.oid = oid; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public Object getValue() { return value; }
    public void setValue(Object value) { this.value = value; }

    public String getFormattedValue() { return formattedValue; }
    public void setFormattedValue(String formattedValue) { this.formattedValue = formattedValue; }
}
