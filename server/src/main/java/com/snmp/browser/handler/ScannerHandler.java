package com.snmp.browser.handler;

import com.snmp.browser.bus.EventBusAddresses;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.DeliveryOptions;
import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;

/**
 * HTTP Controller / Handler for MIB Scanner, SNMP Range Ping,
 * and Community/Credential Checker endpoints (/api/v1/scanner/*).
 */
public class ScannerHandler {

    private static final long BUS_TIMEOUT_MS = 125_000L;

    private final Vertx vertx;

    public ScannerHandler(Vertx vertx) {
        this.vertx = vertx;
    }

    public void handleScan(RoutingContext ctx) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }
        JsonObject payload = body.copy().put("pingMode", false);
        int status = Boolean.TRUE.equals(body.getBoolean("async")) ? 202 : 200;
        dispatch(ctx, EventBusAddresses.SCANNER_START, payload, status);
    }

    public void handlePingRange(RoutingContext ctx) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }
        JsonObject payload = body.copy().put("pingMode", true);
        int status = Boolean.TRUE.equals(body.getBoolean("async")) ? 202 : 200;
        dispatch(ctx, EventBusAddresses.SCANNER_START, payload, status);
    }

    public void handleCheckCredentials(RoutingContext ctx) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }
        int status = Boolean.TRUE.equals(body.getBoolean("async")) ? 202 : 200;
        dispatch(ctx, EventBusAddresses.SCANNER_CREDENTIALS, body, status);
    }

    public void handleJobStatus(RoutingContext ctx) {
        String jobId = ctx.pathParam("id");
        dispatch(ctx, EventBusAddresses.SCANNER_STATUS, new JsonObject().put("jobId", jobId), 200);
    }

    public void handleListJobs(RoutingContext ctx) {
        dispatch(ctx, EventBusAddresses.SCANNER_JOBS_LIST, new JsonObject(), 200);
    }

    private void dispatch(RoutingContext ctx, String address, JsonObject payload, int successStatus) {
        DeliveryOptions opts = new DeliveryOptions().setSendTimeout(BUS_TIMEOUT_MS);
        vertx.eventBus().<JsonObject>request(address, payload, opts, ar -> {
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
