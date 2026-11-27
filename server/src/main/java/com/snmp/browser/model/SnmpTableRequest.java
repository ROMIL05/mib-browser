package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.Map;

/**
 * Enterprise JavaBean DTO for structured SNMP Table Viewer requests.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class SnmpTableRequest {

    private String profileId;
    private SnmpTarget target;
    private String tableOid;
    private Map<String, String> filters;
    private String search;
    private String sortBy;
    private String sortOrder;
    private Integer offset;
    private Integer limit;
    private Integer timeoutMs;
    private Integer retries;

    public SnmpTableRequest() {}

    public String getProfileId() { return profileId; }
    public void setProfileId(String profileId) { this.profileId = profileId; }

    public SnmpTarget getTarget() { return target; }
    public void setTarget(SnmpTarget target) { this.target = target; }

    public String getTableOid() { return tableOid; }
    public void setTableOid(String tableOid) { this.tableOid = tableOid; }

    public Map<String, String> getFilters() { return filters; }
    public void setFilters(Map<String, String> filters) { this.filters = filters; }

    public String getSearch() { return search; }
    public void setSearch(String search) { this.search = search; }

    public String getSortBy() { return sortBy; }
    public void setSortBy(String sortBy) { this.sortBy = sortBy; }

    public String getSortOrder() { return sortOrder; }
    public void setSortOrder(String sortOrder) { this.sortOrder = sortOrder; }

    public Integer getOffset() { return offset; }
    public void setOffset(Integer offset) { this.offset = offset; }

    public Integer getLimit() { return limit; }
    public void setLimit(Integer limit) { this.limit = limit; }

    public Integer getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(Integer timeoutMs) { this.timeoutMs = timeoutMs; }

    public Integer getRetries() { return retries; }
    public void setRetries(Integer retries) { this.retries = retries; }
}
