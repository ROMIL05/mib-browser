package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class TrapForwardTarget {

    private static final String MASK = "********";

    private Long id;
    private String name;
    private String type; // "WEBHOOK" or "SYSLOG"
    private String endpoint; // HTTP(S) URL or "host:port"
    private boolean enabled = true;
    private Map<String, String> headers;
    private Instant createdAt;
    private Instant updatedAt;

    public TrapForwardTarget() {
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public TrapForwardTarget toMasked() {
        TrapForwardTarget copy = new TrapForwardTarget();
        copy.setId(this.id);
        copy.setName(this.name);
        copy.setType(this.type);
        copy.setEndpoint(this.endpoint);
        copy.setEnabled(this.enabled);
        copy.setCreatedAt(this.createdAt);
        copy.setUpdatedAt(this.updatedAt);
        if (this.headers != null && !this.headers.isEmpty()) {
            Map<String, String> masked = new LinkedHashMap<>();
            for (Map.Entry<String, String> entry : this.headers.entrySet()) {
                String k = entry.getKey() != null ? entry.getKey().toLowerCase() : "";
                if (k.contains("auth") || k.contains("token") || k.contains("key") || k.contains("secret")) {
                    masked.put(entry.getKey(), MASK);
                } else {
                    masked.put(entry.getKey(), entry.getValue());
                }
            }
            copy.setHeaders(masked);
        }
        return copy;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public Map<String, String> getHeaders() { return headers; }
    public void setHeaders(Map<String, String> headers) { this.headers = headers; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
