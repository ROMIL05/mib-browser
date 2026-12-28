package com.snmp.browser.handler;

import com.snmp.browser.bus.EventBusAddresses;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;

/**
 * HTTP REST Handler for the SNMP Trap Suite:
 * - Trap Viewer (/api/v1/traps)
 * - Trap Listener lifecycle & allowOnlyRegisteredDevices toggle (/api/v1/traps/listener/*)
 * - Trap Profiles (/api/v1/trap-profiles)
 * - Trap Forward Targets (/api/v1/trap-forward-targets)
 */
public class TrapHandler {

    private final Vertx vertx;

    public TrapHandler(Vertx vertx) {
        this.vertx = vertx;
    }

    // --- Trap Viewer ---

    public void handleListTraps(RoutingContext ctx) {
        JsonObject query = new JsonObject();
        putIfPresent(query, "sourceIp", ctx.request().getParam("sourceIp"));
        putIfPresent(query, "trapOid", ctx.request().getParam("trapOid"));
        putIfPresent(query, "severity", ctx.request().getParam("severity"));
        putIfPresent(query, "q", ctx.request().getParam("q"));

        String limitStr = ctx.request().getParam("limit");
        if (limitStr != null && !limitStr.isBlank()) {
            try {
                query.put("limit", Integer.parseInt(limitStr.trim()));
            } catch (NumberFormatException e) {
                sendError(ctx, 400, "Query param 'limit' must be an integer");
                return;
            }
        }
        String offsetStr = ctx.request().getParam("offset");
        if (offsetStr != null && !offsetStr.isBlank()) {
            try {
                query.put("offset", Integer.parseInt(offsetStr.trim()));
            } catch (NumberFormatException e) {
                sendError(ctx, 400, "Query param 'offset' must be an integer");
                return;
            }
        }

        requestBus(ctx, EventBusAddresses.TRAP_LIST, query, 200);
    }

    public void handleGetTrap(RoutingContext ctx) {
        String id = ctx.pathParam("id");
        requestBus(ctx, EventBusAddresses.TRAP_GET, new JsonObject().put("id", id), 200);
    }

    public void handleClearTraps(RoutingContext ctx) {
        requestBus(ctx, EventBusAddresses.TRAP_CLEAR, new JsonObject(), 200);
    }

    // --- Trap Listener Control & Config ---

    public void handleListenerStatus(RoutingContext ctx) {
        requestBus(ctx, EventBusAddresses.TRAP_LISTENER_STATUS, new JsonObject(), 200);
    }

    public void handleListenerStart(RoutingContext ctx) {
        requestBus(ctx, EventBusAddresses.TRAP_LISTENER_START, new JsonObject(), 200);
    }

    public void handleListenerStop(RoutingContext ctx) {
        requestBus(ctx, EventBusAddresses.TRAP_LISTENER_STOP, new JsonObject(), 200);
    }

    public void handleListenerConfig(RoutingContext ctx) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }
        requestBus(ctx, EventBusAddresses.TRAP_LISTENER_CONFIG, body, 200);
    }

    // --- Trap Profiles ---

    public void handleSaveProfile(RoutingContext ctx) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }
        JsonObject payload = body.copy();
        String pathId = ctx.pathParam("id");
        boolean isUpdate = pathId != null && !pathId.isBlank();
        if (isUpdate) {
            payload.put("id", pathId);
        }
        requestBus(ctx, EventBusAddresses.TRAP_PROFILE_SAVE, payload, isUpdate ? 200 : 201);
    }

    public void handleListProfiles(RoutingContext ctx) {
        requestBus(ctx, EventBusAddresses.TRAP_PROFILE_LIST, new JsonObject(), 200);
    }

    public void handleDeleteProfile(RoutingContext ctx) {
        String id = ctx.pathParam("id");
        requestBus(ctx, EventBusAddresses.TRAP_PROFILE_DELETE, new JsonObject().put("id", id), 200);
    }

    // --- Trap Forward Targets ---

    public void handleSaveForwardTarget(RoutingContext ctx) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }
        JsonObject payload = body.copy();
        String pathId = ctx.pathParam("id");
        boolean isUpdate = pathId != null && !pathId.isBlank();
        if (isUpdate) {
            payload.put("id", pathId);
        }
        requestBus(ctx, EventBusAddresses.TRAP_FORWARD_TARGET_SAVE, payload, isUpdate ? 200 : 201);
    }

    public void handleListForwardTargets(RoutingContext ctx) {
        requestBus(ctx, EventBusAddresses.TRAP_FORWARD_TARGET_LIST, new JsonObject(), 200);
    }

    public void handleDeleteForwardTarget(RoutingContext ctx) {
        String id = ctx.pathParam("id");
        requestBus(ctx, EventBusAddresses.TRAP_FORWARD_TARGET_DELETE, new JsonObject().put("id", id), 200);
    }

    private void putIfPresent(JsonObject obj, String key, String value) {
        if (value != null && !value.isBlank()) {
            obj.put(key, value.trim());
        }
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
