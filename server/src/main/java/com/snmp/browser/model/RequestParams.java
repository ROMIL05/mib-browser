package com.snmp.browser.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Enterprise JavaBean holding operation-specific parameters.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public class RequestParams {

    private List<String> oids;
    private Integer nonRepeaters;
    private Integer maxRepetitions;
    private List<SetVariable> setVariables;
    private Integer pollIntervalMs;
    private String ipRange;
    private List<String> communities;
    private String mibFilePath;
    private String parentOid;
    private String query;
    private Integer limit;
    private Integer concurrency;
    private Boolean reachableOnly;

    public RequestParams() {}

    public RequestParams(List<String> oids, Integer nonRepeaters, Integer maxRepetitions,
                         List<SetVariable> setVariables, Integer pollIntervalMs,
                         String ipRange, List<String> communities, String mibFilePath) {
        this.oids = oids;
        this.nonRepeaters = nonRepeaters;
        this.maxRepetitions = maxRepetitions;
        this.setVariables = setVariables;
        this.pollIntervalMs = pollIntervalMs;
        this.ipRange = ipRange;
        this.communities = communities;
        this.mibFilePath = mibFilePath;
    }

    public List<String> getOids() { return oids; }
    public void setOids(List<String> oids) { this.oids = oids; }

    public Integer getNonRepeaters() { return nonRepeaters; }
    public void setNonRepeaters(Integer nonRepeaters) { this.nonRepeaters = nonRepeaters; }

    public Integer getMaxRepetitions() { return maxRepetitions; }
    public void setMaxRepetitions(Integer maxRepetitions) { this.maxRepetitions = maxRepetitions; }

    public List<SetVariable> getSetVariables() { return setVariables; }
    public void setSetVariables(List<SetVariable> setVariables) { this.setVariables = setVariables; }

    public Integer getPollIntervalMs() { return pollIntervalMs; }
    public void setPollIntervalMs(Integer pollIntervalMs) { this.pollIntervalMs = pollIntervalMs; }

    public String getIpRange() { return ipRange; }
    public void setIpRange(String ipRange) { this.ipRange = ipRange; }

    public List<String> getCommunities() { return communities; }
    public void setCommunities(List<String> communities) { this.communities = communities; }

    public String getMibFilePath() { return mibFilePath; }
    public void setMibFilePath(String mibFilePath) { this.mibFilePath = mibFilePath; }

    public String getParentOid() { return parentOid; }
    public void setParentOid(String parentOid) { this.parentOid = parentOid; }

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }

    public Integer getLimit() { return limit; }
    public void setLimit(Integer limit) { this.limit = limit; }

    public Integer getConcurrency() { return concurrency; }
    public void setConcurrency(Integer concurrency) { this.concurrency = concurrency; }

    public Boolean getReachableOnly() { return reachableOnly; }
    public void setReachableOnly(Boolean reachableOnly) { this.reachableOnly = reachableOnly; }
}
