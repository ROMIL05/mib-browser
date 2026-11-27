package com.snmp.browser.service;

import com.snmp.browser.model.ScannerRequest;
import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;

/**
 * Service Interface for MIB Scanner, SNMP Range Ping, and Community/Credential Checker.
 */
public interface ScannerService {

    Future<JsonObject> scanRange(ScannerRequest request, boolean pingMode);

    Future<JsonObject> checkCredentials(ScannerRequest request);

    Future<JsonObject> getJobStatus(String jobId);

    Future<JsonObject> listJobs();
}
