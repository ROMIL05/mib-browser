package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * representing an SNMP Error.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SnmpError {

    private String code;
    private String message;
    private String details;

    public SnmpError() {}

    public SnmpError(String code, String message, String details) {
        this.code = code;
        this.message = message;
        this.details = details;
    }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public String getDetails() { return details; }
    public void setDetails(String details) { this.details = details; }
}
