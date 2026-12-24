package com.snmp.browser.handler;

import com.snmp.browser.bus.EventBusAddresses;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;

/**
 * HTTP REST Handler for managing live SNMP graphing polling sessions (/api/v1/polling/*).
 */
public class PollingHandler {

    private final Vertx vertx;

    public PollingHandler(Vertx vertx) {
        this.vertx = vertx;
    }

    public void handleCreateSession(RoutingContext ctx) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }
        JsonObject payload = body.copy();
        if (!payload.containsKey("subscriberId")) {
            payload.put("subscriberId", "rest");
        }
        requestBus(ctx, EventBusAddresses.POLLING_SUBSCRIBE, payload, 201);
    }

    public void handleListSessions(RoutingContext ctx) {
        requestBus(ctx, EventBusAddresses.POLLING_LIST, new JsonObject(), 200);
    }

    public void handleGetSamples(RoutingContext ctx) {
        String sessionId = ctx.pathParam("id");
        requestBus(ctx, EventBusAddresses.POLLING_SAMPLES, new JsonObject().put("sessionId", sessionId), 200);
    }

    public void handleDeleteSession(RoutingContext ctx) {
        String sessionId = ctx.pathParam("id");
        JsonObject payload = new JsonObject()
            .put("sessionId", sessionId)
            .put("subscriberId", "*");
        requestBus(ctx, EventBusAddresses.POLLING_UNSUBSCRIBE, payload, 200);
    }

    private void requestBus(RoutingContext ctx, String address, JsonObject payload, int successStatus) {
        vertx.eventBus().<JsonObject>request(address, payload, ar -> {
            if (ar.succeeded()) {
                ctx.response()
                    .setStatusCode(successStatus)
                    .putHeader("Content-Type", "application/json")
                    .end(ar.result().body().encode());
            } else {
                int code = 500;
                if (ar.cause() instanceof ReplyException replyEx
                    && replyEx.failureCode() >= 400
                    && replyEx.failureCode() < 600) {
                    code = replyEx.failureCode();
                }
                sendError(ctx, code, ar.cause().getMessage());
            }
        });
    }

    private void sendError(RoutingContext ctx, int statusCode, String message) {
        ctx.response()
            .setStatusCode(statusCode)
            .putHeader("Content-Type", "application/json")
            .end(new JsonObject()
                .put("status", "ERROR")
                .put("statusCode", statusCode)
                .put("message", message)
                .encode());
    }
}
