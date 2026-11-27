package com.snmp.browser.service;

import com.snmp.browser.model.SnmpQueryRequest;
import com.snmp.browser.model.SnmpTableRequest;
import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;

/**
 * Service Interface for executing core SNMP operations
 * (GET, GETNEXT, GETBULK, WALK, SET, PING, TABLE).
 */
public interface SnmpOperationService {

    /**
     * Validates the query request, resolves target credentials (from profileId or ad-hoc target),
     * and dispatches the SNMP operation to the Go engine via the Event Bus.
     */
    Future<JsonObject> executeOperation(String action, SnmpQueryRequest request);

    /**
     * Walks a MIB table, reconstructs rows & columns via Go engine, and applies filtering, sorting,
     * global search, and pagination.
     */
    Future<JsonObject> executeTable(SnmpTableRequest request);
}
