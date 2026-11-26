package com.snmp.browser.service.impl;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.DeviceProfile;
import com.snmp.browser.model.RequestEnvelope;
import com.snmp.browser.model.RequestParams;
import com.snmp.browser.model.SnmpQueryRequest;
import com.snmp.browser.model.SnmpTarget;
import com.snmp.browser.service.SnmpOperationService;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.json.JsonObject;

import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * Service Implementation for Core SNMP Operations.
 * Coordinates target credential resolution with ConfigVerticle and execution with GoProcessExecutorVerticle.
 */
public class SnmpOperationServiceImpl implements SnmpOperationService {

    private final Vertx vertx;

    public SnmpOperationServiceImpl(Vertx vertx) {
        this.vertx = vertx;
    }

    @Override
    public Future<JsonObject> executeOperation(String action, SnmpQueryRequest request) {
        if (request == null) {
            return Future.failedFuture(new IllegalArgumentException("Request payload cannot be null"));
        }

        String validationError = validateOperationParams(action, request);
        if (validationError != null) {
            return Future.failedFuture(new IllegalArgumentException(validationError));
        }

        return resolveExecutionContext(request).compose(ctx -> {
            RequestParams params = new RequestParams(
                request.getOids(),
                request.getNonRepeaters(),
                request.getMaxRepetitions(),
                request.getSetVariables(),
                null,
                null,
                null,
                null
            );

            RequestEnvelope envelope = new RequestEnvelope(
                "snmp-" + UUID.randomUUID(),
                action,
                ctx.timeoutMs,
                ctx.retries,
                ctx.target,
                params
            );

            Promise<JsonObject> promise = Promise.promise();
            vertx.eventBus().<JsonObject>request(
                EventBusAddresses.PROCESS_EXECUTE,
                JsonObject.mapFrom(envelope),
                ar -> {
                    if (ar.succeeded()) {
                        promise.complete(ar.result().body());
                    } else {
                        promise.fail(ar.cause());
                    }
                }
            );
            return promise.future();
        });
    }

    private String validateOperationParams(String action, SnmpQueryRequest request) {
        boolean hasProfileId = request.getProfileId() != null && !request.getProfileId().isBlank();
        boolean hasTargetHost = request.getTarget() != null
            && request.getTarget().getHost() != null
            && !request.getTarget().getHost().isBlank();

        if (!hasProfileId && !hasTargetHost) {
            return "Either 'profileId' or 'target.host' must be provided";
        }

        return switch (action) {
            case "SNMP_GET", "SNMP_GETNEXT", "SNMP_GETBULK", "SNMP_WALK" -> {
                if (request.getOids() == null || request.getOids().isEmpty()) {
                    yield "At least one OID in 'oids' is required for " + action;
                }
                yield null;
            }
            case "SNMP_SET" -> {
                if (request.getSetVariables() == null || request.getSetVariables().isEmpty()) {
                    yield "At least one variable in 'setVariables' is required for SNMP_SET";
                }
                yield null;
            }
            case "SNMP_PING" -> null;
            default -> "Unsupported SNMP action: " + action;
        };
    }

    private Future<ResolvedContext> resolveExecutionContext(SnmpQueryRequest request) {
        if (request.getProfileId() != null && !request.getProfileId().isBlank()) {
            Promise<ResolvedContext> promise = Promise.promise();
            JsonObject lookup = new JsonObject()
                .put("id", request.getProfileId())
                .put("unmasked", true);

            vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_GET, lookup, ar -> {
                if (ar.succeeded()) {
                    DeviceProfile profile = ar.result().body().mapTo(DeviceProfile.class);
                    int timeout = request.getTimeoutMs() != null && request.getTimeoutMs() > 0
                        ? request.getTimeoutMs()
                        : profile.getTimeoutMs();
                    int retries = request.getRetries() != null && request.getRetries() >= 0
                        ? request.getRetries()
                        : profile.getRetries();
                    promise.complete(new ResolvedContext(profile.toSnmpTarget(), timeout, retries));
                } else {
                    Throwable cause = ar.cause();
                    if (cause instanceof ReplyException replyEx && replyEx.failureCode() == 404) {
                        promise.fail(new NoSuchElementException(replyEx.getMessage()));
                    } else {
                        promise.fail(cause);
                    }
                }
            });
            return promise.future();
        }

        int timeout = request.getTimeoutMs() != null && request.getTimeoutMs() > 0
            ? request.getTimeoutMs()
            : 3000;
        int retries = request.getRetries() != null && request.getRetries() >= 0
            ? request.getRetries()
            : 1;
        return Future.succeededFuture(new ResolvedContext(request.getTarget(), timeout, retries));
    }

    private static final class ResolvedContext {
        final SnmpTarget target;
        final int timeoutMs;
        final int retries;

        ResolvedContext(SnmpTarget target, int timeoutMs, int retries) {
            this.target = target;
            this.timeoutMs = timeoutMs;
            this.retries = retries;
        }
    }
}
