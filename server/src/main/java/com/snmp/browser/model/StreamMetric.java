package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * for streaming metric data.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class StreamMetric {

    private String streamType;
    private long timestamp;
    private String oid;
    private String name;
    private String type;
    private Object value;
    private String formattedValue;

    public StreamMetric() {}

    public StreamMetric(String streamType, long timestamp, String oid, String name,
                        String type, Object value, String formattedValue) {
        this.streamType = streamType;
        this.timestamp = timestamp;
        this.oid = oid;
        this.name = name;
        this.type = type;
        this.value = value;
        this.formattedValue = formattedValue;
    }

    public String getStreamType() { return streamType; }
    public void setStreamType(String streamType) { this.streamType = streamType; }

    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }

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
