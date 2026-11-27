package com.snmp.browser.handler;

import com.snmp.browser.model.SnmpQueryRequest;
import com.snmp.browser.model.SnmpTableRequest;
import com.snmp.browser.service.SnmpOperationService;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;

import java.util.NoSuchElementException;

/**
 * HTTP Controller / Handler for Core SNMP Operation endpoints (/api/v1/snmp/*).
 */
public class SnmpOperationHandler {

    private final SnmpOperationService snmpService;

    public SnmpOperationHandler(SnmpOperationService snmpService) {
        this.snmpService = snmpService;
    }

    public void handleGet(RoutingContext ctx) {
        executeAction(ctx, "SNMP_GET");
    }

    public void handleGetNext(RoutingContext ctx) {
        executeAction(ctx, "SNMP_GETNEXT");
    }

    public void handleGetBulk(RoutingContext ctx) {
        executeAction(ctx, "SNMP_GETBULK");
    }

    public void handleWalk(RoutingContext ctx) {
        executeAction(ctx, "SNMP_WALK");
    }

    public void handleSet(RoutingContext ctx) {
        executeAction(ctx, "SNMP_SET");
    }

    public void handlePing(RoutingContext ctx) {
        executeAction(ctx, "SNMP_PING");
    }

    public void handleTable(RoutingContext ctx) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }

        SnmpTableRequest request;
        try {
            request = body.mapTo(SnmpTableRequest.class);
        } catch (Exception e) {
            sendError(ctx, 400, "Malformed SNMP table query payload: " + e.getMessage());
            return;
        }

        snmpService.executeTable(request)
            .onSuccess(result -> ctx.response()
                .putHeader("Content-Type", "application/json")
                .end(result.encode()))
            .onFailure(err -> mapAndSendFailure(ctx, err));
    }

    private void executeAction(RoutingContext ctx, String action) {
        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Request body must be a valid JSON object");
            return;
        }

        SnmpQueryRequest request;
        try {
            request = body.mapTo(SnmpQueryRequest.class);
        } catch (Exception e) {
            sendError(ctx, 400, "Malformed SNMP query payload: " + e.getMessage());
            return;
        }

        snmpService.executeOperation(action, request)
            .onSuccess(result -> ctx.response()
                .putHeader("Content-Type", "application/json")
                .end(result.encode()))
            .onFailure(err -> mapAndSendFailure(ctx, err));
    }

    private void mapAndSendFailure(RoutingContext ctx, Throwable err) {
        if (err instanceof IllegalArgumentException) {
            sendError(ctx, 400, err.getMessage());
        } else if (err instanceof NoSuchElementException) {
            sendError(ctx, 404, err.getMessage());
        } else {
            sendError(ctx, 500, err.getMessage());
        }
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
