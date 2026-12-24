package com.snmp.browser.service.impl;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.DeviceProfile;
import com.snmp.browser.model.RequestEnvelope;
import com.snmp.browser.model.RequestParams;
import com.snmp.browser.model.ScannerRequest;
import com.snmp.browser.model.SnmpTarget;
import com.snmp.browser.service.ScannerService;
import com.snmp.browser.util.AdaptiveScanPlanner;
import com.snmp.browser.util.MibSymbolResolver;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.DeliveryOptions;
import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public class ScannerServiceImpl implements ScannerService {

    private static final Logger log = LoggerFactory.getLogger(ScannerServiceImpl.class);
    private static final int MAX_TRACKED_JOBS = 100;
    private static final long ENGINE_SCAN_TIMEOUT_MS = 120_000L;

    private final Vertx vertx;
    private final JsonObject scannerConfig;

    private final Map<String, JsonObject> jobStore = Collections.synchronizedMap(
        new LinkedHashMap<>(32, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, JsonObject> eldest) {
                return size() > MAX_TRACKED_JOBS;
            }
        }
    );

    private final Map<String, InFlightExecution> inFlightJobs = new ConcurrentHashMap<>();

    public ScannerServiceImpl(Vertx vertx) {
        this(vertx, new JsonObject());
    }

    public ScannerServiceImpl(Vertx vertx, JsonObject scannerConfig) {
        this.vertx = vertx;
        this.scannerConfig = scannerConfig != null ? scannerConfig : new JsonObject();
    }

    @Override
    public Future<JsonObject> scanRange(ScannerRequest request, boolean pingMode) {
        if (request == null || request.getIpRange() == null || request.getIpRange().isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("Field 'ipRange' is required"));
        }
        if (!pingMode && (request.getOids() == null || request.getOids().isEmpty())) {
            return Future.failedFuture(new IllegalArgumentException(
                "At least one OID in 'oids' is required for MIB Scanner; use /api/v1/scanner/ping for reachability sweeps"
            ));
        }

        String jobType = pingMode ? "SNMP_RANGE_PING" : "MIB_SCAN";
        String prefix = pingMode ? "ping-" : "scan-";
        String action = pingMode ? "PING_RANGE" : "SCAN_SUBNET";
        String signature = buildSignature(jobType, request);
        AdaptiveScanPlanner.ScanPlan plan = AdaptiveScanPlanner.computePlan(
            scannerConfig, pingMode, inFlightJobs.size(), request.getTimeoutMs()
        );

        return executeOrDeduplicate(signature, prefix, jobType, request, plan, () -> {
            Future<List<String>> resolvedOidsFuture = pingMode
                ? Future.succeededFuture(null)
                : MibSymbolResolver.resolveOids(vertx, request.getOids());

            return resolveTargetTemplate(request).compose(template ->
                resolvedOidsFuture.compose(resolvedOids -> {
                    RequestParams params = new RequestParams();
                    params.setIpRange(request.getIpRange().trim());
                    params.setConcurrency(plan.getConcurrency());
                    params.setReachableOnly(Boolean.TRUE.equals(request.getReachableOnly()));
                    if (!pingMode) {
                        params.setOids(resolvedOids);
                    }

                    int retries = request.getRetries() != null && request.getRetries() >= 0
                        ? request.getRetries() : 0;

                    RequestEnvelope env = new RequestEnvelope(
                        "disc-" + UUID.randomUUID(), action, plan.getTimeoutMs(), retries, template, params
                    );
                    return executeOnGoEngine(env);
                })
            );
        });
    }

    @Override
    public Future<JsonObject> checkCredentials(ScannerRequest request) {
        if (request == null || request.getIpRange() == null || request.getIpRange().isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("Field 'ipRange' is required"));
        }

        String signature = buildSignature("CREDENTIAL_CHECK", request);
        AdaptiveScanPlanner.ScanPlan plan = AdaptiveScanPlanner.computePlan(
            scannerConfig, true, inFlightJobs.size(), request.getTimeoutMs()
        );

        return executeOrDeduplicate(signature, "cred-", "CREDENTIAL_CHECK", request, plan, () ->
            resolveTargetTemplate(request).compose(template -> {
                RequestParams params = new RequestParams();
                params.setIpRange(request.getIpRange().trim());
                params.setCommunities(request.getCommunities());
                params.setConcurrency(plan.getConcurrency());

                int retries = request.getRetries() != null && request.getRetries() >= 0
                    ? request.getRetries() : 0;

                RequestEnvelope env = new RequestEnvelope(
                    "cred-" + UUID.randomUUID(), "CHECK_CREDENTIALS", plan.getTimeoutMs(), retries, template, params
                );
                return executeOnGoEngine(env);
            })
        );
    }

    @Override
    public Future<JsonObject> getJobStatus(String jobId) {
        if (jobId == null || jobId.isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("jobId is required"));
        }
        JsonObject job = jobStore.get(jobId);
        if (job == null) {
            return Future.failedFuture(new NoSuchElementException("Scan job not found: " + jobId));
        }
        return Future.succeededFuture(job.copy());
    }

    @Override
    public Future<JsonObject> listJobs() {
        List<JsonObject> snapshotList;
        synchronized (jobStore) {
            snapshotList = new ArrayList<>(jobStore.values());
        }
        Collections.reverse(snapshotList);

        JsonArray summaries = new JsonArray();
        for (JsonObject j : snapshotList) {
            JsonObject item = new JsonObject()
                .put("jobId", j.getString("jobId"))
                .put("type", j.getString("type"))
                .put("ipRange", j.getString("ipRange"))
                .put("status", j.getString("status"))
                .put("startedAt", j.getString("startedAt"));
            if (j.containsKey("completedAt")) {
                item.put("completedAt", j.getString("completedAt"));
            }
            if (j.containsKey("error")) {
                item.put("error", j.getString("error"));
            }
            JsonObject result = j.getJsonObject("result");
            if (result != null && result.getJsonObject("data") != null) {
                JsonObject data = result.getJsonObject("data");
                JsonObject stats = new JsonObject()
                    .put("totalHosts", data.getInteger("totalHosts", 0))
                    .put("durationMs", data.getLong("durationMs", 0L));
                if (data.containsKey("reachableHosts")) {
                    stats.put("reachableHosts", data.getInteger("reachableHosts"));
                }
                if (data.containsKey("matchedHosts")) {
                    stats.put("matchedHosts", data.getInteger("matchedHosts"));
                }
                item.put("summary", stats);
            }
            summaries.add(item);
        }
        return Future.succeededFuture(new JsonObject()
            .put("jobs", summaries)
            .put("count", summaries.size()));
    }

    private Future<JsonObject> executeOrDeduplicate(
        String signature,
        String idPrefix,
        String jobType,
        ScannerRequest request,
        AdaptiveScanPlanner.ScanPlan plan,
        Supplier<Future<JsonObject>> engineRunner
    ) {
        final long callerStartMs = System.currentTimeMillis();
        boolean isAsync = Boolean.TRUE.equals(request.getAsync());

        // Check if an identical scan is already RUNNING
        InFlightExecution existing = inFlightJobs.get(signature);
        if (existing != null && !existing.future.isComplete()) {
            log.info("In-flight deduplication hit for {} [{}] (joining active job [{}])",
                jobType, request.getIpRange(), existing.jobId);
            if (isAsync) {
                JsonObject snap = jobStore.get(existing.jobId);
                JsonObject reply = snap != null
                    ? snap.copy()
                    : new JsonObject().put("jobId", existing.jobId).put("status", "RUNNING");
                return Future.succeededFuture(reply
                    .put("async", true)
                    .put("deduplicated", true)
                    .put("executionTimeMs", System.currentTimeMillis() - callerStartMs));
            }
            return existing.future.map(res -> res.copy()
                .put("deduplicated", true)
                .put("executionTimeMs", System.currentTimeMillis() - callerStartMs));
        }

        String jobId = idPrefix + UUID.randomUUID();
        log.info("Starting {} [{}] ipRange={} async={} dynamicPlan={}",
            jobType, jobId, request.getIpRange().trim(), isAsync, plan.toJson());
        JsonObject initialJob = new JsonObject()
            .put("jobId", jobId)
            .put("type", jobType)
            .put("ipRange", request.getIpRange().trim())
            .put("status", "RUNNING")
            .put("startedAt", Instant.now().toString())
            .put("resourcePlan", plan.toJson());
        jobStore.put(jobId, initialJob);

        Promise<JsonObject> sharedPromise = Promise.promise();
        InFlightExecution entry = new InFlightExecution(jobId, sharedPromise.future());
        inFlightJobs.put(signature, entry);

        engineRunner.get().onComplete(ar -> {
            inFlightJobs.remove(signature, entry);
            if (ar.succeeded()) {
                JsonObject finalResp = finalizeJob(jobId, initialJob, ar.result());
                sharedPromise.tryComplete(finalResp);
            } else {
                markJobFailed(jobId, initialJob, ar.cause());
                sharedPromise.tryFail(ar.cause());
            }
        });

        if (isAsync) {
            return Future.succeededFuture(initialJob.copy()
                .put("async", true)
                .put("deduplicated", false)
                .put("executionTimeMs", System.currentTimeMillis() - callerStartMs));
        }
        return sharedPromise.future().map(res -> res.copy()
            .put("deduplicated", false)
            .put("executionTimeMs", System.currentTimeMillis() - callerStartMs));
    }

    private String buildSignature(String jobType, ScannerRequest req) {
        StringJoiner sj = new StringJoiner("|");
        sj.add(jobType);
        sj.add(req.getIpRange() != null ? req.getIpRange().trim() : "");
        sj.add(req.getProfileId() != null ? req.getProfileId().trim() : "");
        if (req.getTarget() != null) {
            sj.add(String.valueOf(req.getTarget().getPort()));
            sj.add(String.valueOf(req.getTarget().getVersion()));
            sj.add(String.valueOf(req.getTarget().getCommunity()));
        } else {
            sj.add(String.valueOf(req.getPort()));
            sj.add(String.valueOf(req.getVersion()));
            sj.add(String.valueOf(req.getCommunity()));
        }
        sj.add(sortedJoined(req.getOids()));
        sj.add(sortedJoined(req.getCommunities()));
        sj.add(String.valueOf(Boolean.TRUE.equals(req.getReachableOnly())));
        return sj.toString();
    }

    private String sortedJoined(List<String> list) {
        if (list == null || list.isEmpty()) {
            return "";
        }
        List<String> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return String.join(",", copy);
    }

    private Future<SnmpTarget> resolveTargetTemplate(ScannerRequest req) {
        if (req.getProfileId() != null && !req.getProfileId().isBlank()) {
            Promise<SnmpTarget> promise = Promise.promise();
            JsonObject lookup = new JsonObject().put("id", req.getProfileId()).put("unmasked", true);
            vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_GET, lookup, ar -> {
                if (ar.succeeded()) {
                    DeviceProfile profile = ar.result().body().mapTo(DeviceProfile.class);
                    promise.complete(profile.toSnmpTarget());
                } else if (ar.cause() instanceof ReplyException replyEx && replyEx.failureCode() == 404) {
                    promise.fail(new NoSuchElementException(replyEx.getMessage()));
                } else {
                    promise.fail(ar.cause());
                }
            });
            return promise.future();
        }

        SnmpTarget t = req.getTarget() != null ? req.getTarget() : new SnmpTarget();
        if (req.getPort() != null && req.getPort() > 0) {
            t.setPort(req.getPort());
        }
        if (req.getVersion() != null && !req.getVersion().isBlank()) {
            t.setVersion(req.getVersion());
        }
        if (req.getCommunity() != null && !req.getCommunity().isBlank()) {
            t.setCommunity(req.getCommunity());
        } else if (t.getCommunity() == null || t.getCommunity().isBlank()) {
            t.setCommunity("public");
        }
        return Future.succeededFuture(t);
    }

    private Future<JsonObject> executeOnGoEngine(RequestEnvelope env) {
        Promise<JsonObject> promise = Promise.promise();
        DeliveryOptions opts = new DeliveryOptions().setSendTimeout(ENGINE_SCAN_TIMEOUT_MS);
        vertx.eventBus().<JsonObject>request(EventBusAddresses.PROCESS_EXECUTE, JsonObject.mapFrom(env), opts, ar -> {
            if (ar.succeeded()) {
                promise.complete(ar.result().body());
            } else {
                promise.fail(ar.cause());
            }
        });
        return promise.future();
    }

    private JsonObject finalizeJob(String jobId, JsonObject initialJob, JsonObject goResp) {
        boolean ok = "SUCCESS".equalsIgnoreCase(goResp.getString("status"));
        JsonObject updated = initialJob.copy()
            .put("status", ok ? "COMPLETED" : "FAILED")
            .put("completedAt", Instant.now().toString())
            .put("result", goResp);
        jobStore.put(jobId, updated);
        log.info("Completed scan job [{}] status={} engineTimeMs={}",
            jobId, updated.getString("status"), goResp.getLong("executionTimeMs", 0L));
        return goResp.copy().put("jobId", jobId);
    }

    private void markJobFailed(String jobId, JsonObject initialJob, Throwable err) {
        JsonObject failed = initialJob.copy()
            .put("status", "FAILED")
            .put("completedAt", Instant.now().toString())
            .put("error", err.getMessage());
        jobStore.put(jobId, failed);
        log.error("Failed scan job [{}]: {}", jobId, err.getMessage());
    }

    private static final class InFlightExecution {
        final String jobId;
        final Future<JsonObject> future;

        InFlightExecution(String jobId, Future<JsonObject> future) {
            this.jobId = jobId;
            this.future = future;
        }
    }
}
