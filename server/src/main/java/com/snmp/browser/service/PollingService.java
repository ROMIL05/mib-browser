package com.snmp.browser.service;

import com.snmp.browser.model.PollingRequest;
import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;

/**
 * Service Interface managing live SNMP metric polling sessions and time-series buffers.
 */
public interface PollingService {

    Future<JsonObject> subscribe(PollingRequest request);

    Future<JsonObject> unsubscribe(String sessionId, String subscriberId);

    Future<JsonObject> unsubscribeAllForSubscriber(String subscriberId);

    Future<JsonObject> listSessions();

    Future<JsonObject> getSessionSamples(String sessionId);
}
