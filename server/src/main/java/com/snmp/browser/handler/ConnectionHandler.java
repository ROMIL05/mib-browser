package com.snmp.browser.handler;

import com.snmp.browser.bus.EventBusAddresses;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;

public class ConnectionHandler {

    private final Vertx vertx;

    public ConnectionHandler(Vertx vertx) {
        this.vertx = vertx;
    }

    public void handleCreate(RoutingContext ctx) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }

        vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_SAVE, body, ar -> {
            if (ar.succeeded()) {
                ctx.response()
                    .setStatusCode(201)
                    .putHeader("Content-Type", "application/json")
                    .end(ar.result().body().encode());
            } else {
                sendError(ctx, 500, ar.cause().getMessage());
            }
        });
    }

    public void handleList(RoutingContext ctx) {
        vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_LIST, new JsonObject(), ar -> {
            if (ar.succeeded()) {
                ctx.response()
                    .putHeader("Content-Type", "application/json")
                    .end(ar.result().body().encode());
            } else {
                sendError(ctx, 500, ar.cause().getMessage());
            }
        });
    }

    public void handleGet(RoutingContext ctx) {
        String id = ctx.pathParam("id");
        JsonObject payload = new JsonObject().put("id", id);

        vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_GET, payload, ar -> {
            if (ar.succeeded()) {
                ctx.response()
                    .putHeader("Content-Type", "application/json")
                    .end(ar.result().body().encode());
            } else {
                sendError(ctx, failureStatus(ar.cause()), ar.cause().getMessage());
            }
        });
    }

    public void handleUpdate(RoutingContext ctx) {
        String id = ctx.pathParam("id");
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }

        body.put("id", id);

        vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_SAVE, body, ar -> {
            if (ar.succeeded()) {
                ctx.response()
                    .putHeader("Content-Type", "application/json")
                    .end(ar.result().body().encode());
            } else {
                sendError(ctx, 500, ar.cause().getMessage());
            }
        });
    }

    public void handleDelete(RoutingContext ctx) {
        String id = ctx.pathParam("id");
        JsonObject payload = new JsonObject().put("id", id);

        vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_DELETE, payload, ar -> {
            if (ar.succeeded()) {
                ctx.response()
                    .putHeader("Content-Type", "application/json")
                    .end(ar.result().body().encode());
            } else {
                sendError(ctx, failureStatus(ar.cause()), ar.cause().getMessage());
            }
        });
    }

    public void handleTestSaved(RoutingContext ctx) {
        String id = ctx.pathParam("id");
        JsonObject payload = new JsonObject().put("id", id);

        vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_TEST, payload, ar -> {
            if (ar.succeeded()) {
                ctx.response()
                    .putHeader("Content-Type", "application/json")
                    .end(ar.result().body().encode());
            } else {
                sendError(ctx, failureStatus(ar.cause()), ar.cause().getMessage());
            }
        });
    }

    public void handleTestAdhoc(RoutingContext ctx) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }

        vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_TEST, body, ar -> {
            if (ar.succeeded()) {
                ctx.response()
                    .putHeader("Content-Type", "application/json")
                    .end(ar.result().body().encode());
            } else {
                sendError(ctx, 500, ar.cause().getMessage());
            }
        });
    }

    private int failureStatus(Throwable cause) {
        if (cause instanceof ReplyException replyEx && replyEx.failureCode() >= 400 && replyEx.failureCode() < 600) {
            return replyEx.failureCode();
        }
        return cause != null && cause.getMessage() != null && cause.getMessage().contains("not found") ? 404 : 500;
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
