package com.snmp.browser.handler;

import com.snmp.browser.bus.EventBusAddresses;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.FileUpload;
import io.vertx.ext.web.RoutingContext;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * HTTP Controller / Handler for MIB File Manager & MIB Explorer endpoints (/api/v1/mib/*).
 */
public class MibHandler {

    private final Vertx vertx;

    public MibHandler(Vertx vertx) {
        this.vertx = vertx;
    }

    public void handleUpload(RoutingContext ctx) {
        List<FileUpload> uploads = ctx.fileUploads();
        if (uploads != null && !uploads.isEmpty()) {
            FileUpload upload = uploads.get(0);
            String fileName = upload.fileName();
            String uploadedPath = upload.uploadedFileName();

            vertx.fileSystem().readFile(uploadedPath)
                .eventually(ar -> vertx.fileSystem().delete(uploadedPath))
                .onSuccess(buf -> {
                    JsonObject payload = new JsonObject()
                        .put("fileName", fileName)
                        .put("content", buf.toString(StandardCharsets.UTF_8));
                    dispatchUpload(ctx, payload);
                })
                .onFailure(err -> sendError(ctx, 500, "Failed to read uploaded MIB file: " + err.getMessage()));
            return;
        }

        JsonObject body = ctx.body().asJsonObject();
        if (body == null) {
            sendError(ctx, 400, "Provide either a multipart file upload or JSON {fileName, content}");
            return;
        }
        dispatchUpload(ctx, body);
    }

    private void dispatchUpload(RoutingContext ctx, JsonObject payload) {
        vertx.eventBus().<JsonObject>request(EventBusAddresses.MIB_UPLOAD, payload, ar -> {
            if (ar.succeeded()) {
                ctx.response()
                    .setStatusCode(201)
                    .putHeader("Content-Type", "application/json")
                    .end(ar.result().body().encode());
            } else {
                handleFailure(ctx, ar.cause());
            }
        });
    }

    public void handleListModules(RoutingContext ctx) {
        requestBus(ctx, EventBusAddresses.MIB_LIST, new JsonObject());
    }

    public void handleDeleteModule(RoutingContext ctx) {
        String id = ctx.pathParam("id");
        requestBus(ctx, EventBusAddresses.MIB_DELETE, new JsonObject().put("id", id));
    }

    public void handleTree(RoutingContext ctx) {
        String parentOid = ctx.request().getParam("parentOid");
        JsonObject payload = new JsonObject().put("parentOid", parentOid != null ? parentOid : "");
        requestBus(ctx, EventBusAddresses.MIB_TREE, payload);
    }

    public void handleLookup(RoutingContext ctx) {
        String oid = ctx.request().getParam("oid");
        if (oid == null || oid.isBlank()) {
            oid = ctx.request().getParam("q");
        }
        requestBus(ctx, EventBusAddresses.MIB_RESOLVE_OID, new JsonObject().put("query", oid != null ? oid : ""));
    }

    public void handleSearch(RoutingContext ctx) {
        String q = ctx.request().getParam("q");
        String limitParam = ctx.request().getParam("limit");
        int limit = 50;
        if (limitParam != null && !limitParam.isBlank()) {
            try {
                limit = Integer.parseInt(limitParam);
            } catch (NumberFormatException ignored) {}
        }
        JsonObject payload = new JsonObject()
            .put("query", q != null ? q : "")
            .put("limit", limit);
        requestBus(ctx, EventBusAddresses.MIB_SEARCH, payload);
    }

    private void requestBus(RoutingContext ctx, String address, JsonObject payload) {
        vertx.eventBus().<JsonObject>request(address, payload, ar -> {
            if (ar.succeeded()) {
                ctx.response()
                    .putHeader("Content-Type", "application/json")
                    .end(ar.result().body().encode());
            } else {
                handleFailure(ctx, ar.cause());
            }
        });
    }

    private void handleFailure(RoutingContext ctx, Throwable cause) {
        int code = 500;
        if (cause instanceof ReplyException replyEx && replyEx.failureCode() >= 400 && replyEx.failureCode() < 600) {
            code = replyEx.failureCode();
        }
        sendError(ctx, code, cause.getMessage());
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
