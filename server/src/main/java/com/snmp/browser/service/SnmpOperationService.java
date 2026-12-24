package com.snmp.browser.service;

import com.snmp.browser.model.SnmpQueryRequest;
import com.snmp.browser.model.SnmpTableRequest;
import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;

public interface SnmpOperationService {

    Future<JsonObject> executeOperation(String action, SnmpQueryRequest request);

    Future<JsonObject> executeTable(SnmpTableRequest request);
}
