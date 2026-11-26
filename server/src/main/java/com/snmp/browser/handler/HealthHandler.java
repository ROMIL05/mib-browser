package com.snmp.browser.handler;

import io.vertx.core.Handler;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;

/**
 * HTTP Handler for system health probes.
 */
public class HealthHandler implements Handler<RoutingContext> {

    @Override
    public void handle(RoutingContext ctx) {
        ctx.response()
            .putHeader("Content-Type", "application/json")
            .end(new JsonObject()
                .put("status", "UP")
                .put("service", "snmp-mib-browser-server")
                .put("timestamp", System.currentTimeMillis())
                .encode());
    }
}
