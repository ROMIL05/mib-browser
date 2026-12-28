package com.snmp.browser.service.impl;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.DeviceProfile;
import com.snmp.browser.model.PollingRequest;
import com.snmp.browser.model.RequestEnvelope;
import com.snmp.browser.model.RequestParams;
import com.snmp.browser.model.SnmpTarget;
import com.snmp.browser.service.PollingService;
import com.snmp.browser.util.MibSymbolResolver;
import io.vertx.core.CompositeFuture;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public class PollingServiceImpl implements PollingService {

    private static final Logger log = LoggerFactory.getLogger(PollingServiceImpl.class);
    public static final int DEFAULT_MIN_INTERVAL_MS = 5_000;
    public static final int DEFAULT_INTERVAL_MS = 10_000;
    public static final int DEFAULT_MAX_INTERVAL_MS = 300_000;
    private static final int SAMPLE_BUFFER_CAPACITY = 120;
    private static final double COUNTER32_MODULO = 4_294_967_296.0;
    private static final Set<String> SNMP_EXCEPTION_TYPES = Set.of(
        "NoSuchInstance", "NoSuchObject", "EndOfMibView"
    );

    private final Vertx vertx;
    private final int minIntervalMs;
    private final int defaultIntervalMs;
    private final int maxIntervalMs;

    private final Map<String, PollingSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, String> keyToSessionId = new ConcurrentHashMap<>();

    public PollingServiceImpl(Vertx vertx) {
        this(vertx, new JsonObject());
    }

    public PollingServiceImpl(Vertx vertx, JsonObject pollingConfig) {
        this.vertx = vertx;
        JsonObject cfg = pollingConfig != null ? pollingConfig : new JsonObject();
        this.minIntervalMs = Math.max(100, cfg.getInteger("minIntervalMs", DEFAULT_MIN_INTERVAL_MS));
        this.maxIntervalMs = Math.max(this.minIntervalMs, cfg.getInteger("maxIntervalMs", DEFAULT_MAX_INTERVAL_MS));
        int configuredDefault = cfg.getInteger("defaultIntervalMs", DEFAULT_INTERVAL_MS);
        this.defaultIntervalMs = Math.max(this.minIntervalMs, Math.min(this.maxIntervalMs, configuredDefault));
    }

    @Override
    public Future<JsonObject> subscribe(PollingRequest request) {
        if (request == null) {
            return Future.failedFuture(new IllegalArgumentException("Polling subscription payload cannot be null"));
        }
        String subscriberId = (request.getSubscriberId() != null && !request.getSubscriberId().isBlank())
            ? request.getSubscriberId().trim()
            : "rest";

        // 1. Join an existing polling session directly by sessionId
        if (request.getSessionId() != null && !request.getSessionId().isBlank()) {
            PollingSession existing = sessions.get(request.getSessionId().trim());
            if (existing == null || !existing.active.get()) {
                return Future.failedFuture(new NoSuchElementException("Polling session not found: " + request.getSessionId()));
            }
            existing.subscribers.add(subscriberId);
            log.info("Subscriber [{}] joined existing polling session [{}] (subscribers={})",
                subscriberId, existing.sessionId, existing.subscribers.size());
            return Future.succeededFuture(buildSessionResponse(existing, true));
        }

        // 2. Validate new polling target & OIDs
        boolean hasProfile = request.getProfileId() != null && !request.getProfileId().isBlank();
        boolean hasHost = request.getTarget() != null && request.getTarget().getHost() != null
            && !request.getTarget().getHost().isBlank();
        if (!hasProfile && !hasHost) {
            return Future.failedFuture(new IllegalArgumentException("Either 'sessionId', 'profileId', or 'target.host' is required"));
        }
        if (request.getOids() == null || request.getOids().isEmpty()) {
            return Future.failedFuture(new IllegalArgumentException("At least one OID in 'oids' is required for live polling"));
        }

        int intervalMs;
        try {
            intervalMs = validateAndResolveInterval(request.getPollIntervalMs());
        } catch (IllegalArgumentException e) {
            return Future.failedFuture(e);
        }

        return resolveTarget(request).compose(ctx ->
            MibSymbolResolver.resolveOids(vertx, request.getOids()).compose(resolvedOids -> {
                // 1. Reject garbage / unresolved MIB symbols before touching the Go engine or session map
                List<String> invalidInputs = new ArrayList<>();
                for (int i = 0; i < resolvedOids.size(); i++) {
                    String candidate = resolvedOids.get(i);
                    if (!MibSymbolResolver.isNumericOid(candidate)) {
                        invalidInputs.add(request.getOids().get(i));
                    }
                }
                if (!invalidInputs.isEmpty()) {
                    return Future.failedFuture(new IllegalArgumentException(
                        "Invalid OID or unresolved MIB symbol: " + String.join(", ", invalidInputs)
                            + ". Enter numeric OID(s) (e.g. 1.3.6.1.2.1.1.3.0) or valid MIB symbol(s)."
                    ));
                }

                // 2. Reuse active matching session if already validated & running
                String sessionKey = buildSessionKey(ctx.target, resolvedOids, intervalMs);
                String existingId = keyToSessionId.get(sessionKey);
                if (existingId != null) {
                    PollingSession shared = sessions.get(existingId);
                    if (shared != null && shared.active.get()) {
                        shared.subscribers.add(subscriberId);
                        log.info("Shared active polling session [{}] for subscriber [{}] ({} subscribers)",
                            shared.sessionId, subscriberId, shared.subscribers.size());
                        return Future.succeededFuture(buildSessionResponse(shared, true));
                    }
                }

                // 3. Initial probe SNMP_GET: only create & persist the session if real graphable numeric data comes back
                return executeInitialProbe(ctx, resolvedOids).map(probe -> {
                    // Re-check in case an identical session completed probing concurrently
                    String concurrentId = keyToSessionId.get(sessionKey);
                    if (concurrentId != null) {
                        PollingSession shared = sessions.get(concurrentId);
                        if (shared != null && shared.active.get()) {
                            shared.subscribers.add(subscriberId);
                            return buildSessionResponse(shared, true);
                        }
                    }

                    String sessionId = "poll-" + UUID.randomUUID();
                    String topic = "snmp.polling.stream." + sessionId;

                    PollingSession session = new PollingSession(
                        sessionId,
                        sessionKey,
                        topic,
                        ctx.target,
                        ctx.timeoutMs,
                        ctx.retries,
                        resolvedOids,
                        intervalMs
                    );
                    session.subscribers.add(subscriberId);

                    // Seed initial probe sample(s) directly so sample #1 is immediate with zero wasted Go call
                    for (int i = 0; i < probe.results.size(); i++) {
                        JsonObject metric = probe.results.getJsonObject(i);
                        JsonObject frame = buildMetricFrame(session, metric, probe.epochMs);
                        session.appendSample(frame);
                    }

                    sessions.put(sessionId, session);
                    keyToSessionId.put(sessionKey, sessionId);

                    log.info("Validated & started periodic polling session [{}] target={}:{} oids={} interval={}ms (short-lived Go SNMP_GET per tick)",
                        sessionId, session.targetHost, session.targetPort, resolvedOids, intervalMs);

                    session.timerId = vertx.setPeriodic(intervalMs, id -> pollOnce(session));

                    return buildSessionResponse(session, true);
                });
            })
        );
    }

    @Override
    public Future<JsonObject> unsubscribe(String sessionId, String subscriberId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("sessionId is required"));
        }
        PollingSession session = sessions.get(sessionId.trim());
        if (session == null) {
            return Future.failedFuture(new NoSuchElementException("Polling session not found: " + sessionId));
        }

        boolean forceStop = subscriberId == null || subscriberId.isBlank() || "*".equals(subscriberId);
        if (forceStop) {
            session.subscribers.clear();
        } else {
            session.subscribers.remove(subscriberId);
        }

        if (session.subscribers.isEmpty()) {
            stopSession(session);
            return Future.succeededFuture(new JsonObject()
                .put("sessionId", session.sessionId)
                .put("stopped", true)
                .put("remainingSubscribers", 0));
        }

        log.info("Subscriber [{}] left polling session [{}] (remaining={})",
            subscriberId, session.sessionId, session.subscribers.size());
        return Future.succeededFuture(new JsonObject()
            .put("sessionId", session.sessionId)
            .put("stopped", false)
            .put("remainingSubscribers", session.subscribers.size()));
    }

    @Override
    public Future<JsonObject> unsubscribeAllForSubscriber(String subscriberId) {
        if (subscriberId == null || subscriberId.isBlank()) {
            return Future.succeededFuture(new JsonObject().put("stoppedCount", 0));
        }
        List<Future> futures = new ArrayList<>();
        for (PollingSession session : new ArrayList<>(sessions.values())) {
            if (session.subscribers.contains(subscriberId)) {
                futures.add(unsubscribe(session.sessionId, subscriberId));
            }
        }
        if (futures.isEmpty()) {
            return Future.succeededFuture(new JsonObject().put("stoppedCount", 0));
        }
        return CompositeFuture.join(futures).map(cf -> new JsonObject().put("processed", cf.size()));
    }

    @Override
    public Future<JsonObject> listSessions() {
        JsonArray list = new JsonArray();
        for (PollingSession session : sessions.values()) {
            list.add(buildSessionResponse(session, false));
        }
        return Future.succeededFuture(new JsonObject()
            .put("sessions", list)
            .put("count", list.size())
            .put("mode", "VERTX_PERIODIC_SNMP_GET")
            .put("minIntervalMs", minIntervalMs)
            .put("maxIntervalMs", maxIntervalMs));
    }

    @Override
    public Future<JsonObject> getSessionSamples(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("sessionId is required"));
        }
        PollingSession session = sessions.get(sessionId.trim());
        if (session == null) {
            return Future.failedFuture(new NoSuchElementException("Polling session not found: " + sessionId));
        }
        JsonArray samples = session.snapshotSamples();
        return Future.succeededFuture(new JsonObject()
            .put("sessionId", session.sessionId)
            .put("targetHost", session.targetHost)
            .put("targetPort", session.targetPort)
            .put("oids", new JsonArray(session.oids))
            .put("pollIntervalMs", session.pollIntervalMs)
            .put("sampleCount", samples.size())
            .put("samples", samples));
    }

    public Future<Void> stopAll() {
        for (PollingSession session : new ArrayList<>(sessions.values())) {
            stopSession(session);
        }
        return Future.succeededFuture();
    }

    private Future<ProbeResult> executeInitialProbe(TargetContext ctx, List<String> resolvedOids) {
        RequestParams params = new RequestParams();
        params.setOids(resolvedOids);
        RequestEnvelope env = new RequestEnvelope(
            "probe-" + UUID.randomUUID(),
            "SNMP_GET",
            ctx.timeoutMs,
            ctx.retries,
            ctx.target,
            params
        );

        Promise<ProbeResult> promise = Promise.promise();
        vertx.eventBus().<JsonObject>request(
            EventBusAddresses.PROCESS_EXECUTE,
            JsonObject.mapFrom(env),
            ar -> {
                if (ar.failed()) {
                    promise.fail(new IllegalArgumentException(
                        "Cannot start polling: SNMP probe failed — " + ar.cause().getMessage()
                    ));
                    return;
                }

                JsonObject resp = ar.result().body();
                if (!"SUCCESS".equalsIgnoreCase(resp.getString("status"))) {
                    JsonObject err = resp.getJsonObject("error", new JsonObject());
                    String code = err.getString("code", "SNMP_ERROR");
                    String message = err.getString("message", "SNMP probe failed");
                    promise.fail(new IllegalArgumentException(
                        "Cannot start polling (" + code + "): " + message
                    ));
                    return;
                }

                JsonArray results = resp.getJsonObject("data", new JsonObject()).getJsonArray("results");
                if (results == null || results.isEmpty()) {
                    promise.fail(new IllegalArgumentException(
                        "Cannot start polling: device returned no values for requested OID(s)"
                    ));
                    return;
                }

                List<String> problems = new ArrayList<>();
                for (int i = 0; i < results.size(); i++) {
                    JsonObject metric = results.getJsonObject(i);
                    String oid = metric.getString("oid", "");
                    String name = metric.getString("name", "");
                    String type = metric.getString("type", "");
                    String label = name.isBlank() ? oid : name + " (" + oid + ")";

                    if (SNMP_EXCEPTION_TYPES.contains(type)) {
                        String hint = "NoSuchInstance".equals(type) && !oid.endsWith(".0")
                            ? " — scalar OIDs require .0 suffix (e.g. " + oid + ".0)"
                            : "";
                        problems.add(label + " returned " + type + hint);
                    } else if (extractNumericValue(metric.getValue("value")) == null) {
                        problems.add(label + " has non-numeric type '" + type + "' and cannot be graphed");
                    }
                }

                if (!problems.isEmpty()) {
                    String reason = "Cannot start polling: " + String.join("; ", problems);
                    log.warn("Rejected polling probe for target={}:{} -> {}",
                        ctx.target.getHost(), ctx.target.getPort(), reason);
                    promise.fail(new IllegalArgumentException(reason));
                    return;
                }

                promise.complete(new ProbeResult(System.currentTimeMillis(), results));
            }
        );
        return promise.future();
    }

    private static final class ProbeResult {
        final long epochMs;
        final JsonArray results;

        ProbeResult(long epochMs, JsonArray results) {
            this.epochMs = epochMs;
            this.results = results;
        }
    }

    private void pollOnce(PollingSession session) {
        if (!session.active.get()) {
            return;
        }

        if (!session.pollInFlight.compareAndSet(false, true)) {
            log.warn("Skipping overlapping poll tick for session [{}]; previous Go SNMP_GET is still running",
                session.sessionId);
            return;
        }

        RequestParams params = new RequestParams();
        params.setOids(session.oids);
        RequestEnvelope env = new RequestEnvelope(
            "poll-" + UUID.randomUUID(),
            "SNMP_GET",
            session.timeoutMs,
            session.retries,
            session.target,
            params
        );

        vertx.eventBus().<JsonObject>request(
            EventBusAddresses.PROCESS_EXECUTE,
            JsonObject.mapFrom(env),
            ar -> {
                try {
                    if (!session.active.get()) {
                        return;
                    }
                    long epochMs = System.currentTimeMillis();
                    if (ar.failed()) {
                        emitErrorFrame(session, epochMs, "EXECUTION_FAILED", ar.cause().getMessage());
                        return;
                    }

                    JsonObject resp = ar.result().body();
                    if (!"SUCCESS".equalsIgnoreCase(resp.getString("status"))) {
                        JsonObject err = resp.getJsonObject("error", new JsonObject());
                        emitErrorFrame(
                            session,
                            epochMs,
                            err.getString("code", "SNMP_ERROR"),
                            err.getString("message", "SNMP poll tick failed")
                        );
                        return;
                    }

                    JsonObject data = resp.getJsonObject("data", new JsonObject());
                    JsonArray results = data.getJsonArray("results");
                    if (results == null) {
                        return;
                    }

                    for (int i = 0; i < results.size(); i++) {
                        JsonObject metric = results.getJsonObject(i);
                        JsonObject frame = buildMetricFrame(session, metric, epochMs);
                        session.appendSample(frame);
                        vertx.eventBus().publish(session.topic, frame);
                    }
                } finally {
                    session.pollInFlight.set(false);
                }
            }
        );
    }

    private JsonObject buildMetricFrame(PollingSession session, JsonObject metric, long epochMs) {
        String oid = metric.getString("oid", "");
        String type = metric.getString("type", "");
        Object rawValue = metric.getValue("value");

        JsonObject frame = new JsonObject()
            .put("streamType", "METRIC")
            .put("streamId", session.sessionId)
            .put("timestamp", epochMs)
            .put("oid", oid)
            .put("type", type)
            .put("value", rawValue);

        String name = metric.getString("name");
        if (name != null && !name.isBlank()) {
            frame.put("name", name);
        }
        String formatted = metric.getString("formattedValue");
        if (formatted != null && !formatted.isBlank()) {
            frame.put("formattedValue", formatted);
        }

        Double numeric = extractNumericValue(rawValue);
        if (numeric != null) {
            frame.put("numericValue", numeric);
            if ("Counter32".equals(type) || "Counter64".equals(type)) {
                CounterSample prev = session.prevCounters.put(oid, new CounterSample(numeric, epochMs));
                if (prev != null) {
                    double dtSec = (epochMs - prev.timestampMs) / 1000.0;
                    if (dtSec > 0) {
                        double delta = computeCounterDelta(type, prev.value, numeric);
                        if (delta >= 0) {
                            double rate = BigDecimal.valueOf(delta / dtSec)
                                .setScale(2, RoundingMode.HALF_UP)
                                .doubleValue();
                            frame.put("ratePerSec", rate);
                        }
                    }
                }
            }
        }
        return frame;
    }

    private void emitErrorFrame(PollingSession session, long epochMs, String code, String message) {
        JsonObject errFrame = new JsonObject()
            .put("streamType", "ERROR")
            .put("streamId", session.sessionId)
            .put("timestamp", epochMs)
            .put("error", new JsonObject()
                .put("code", code)
                .put("message", message));
        session.appendSample(errFrame);
        vertx.eventBus().publish(session.topic, errFrame);
    }

    private void stopSession(PollingSession session) {
        if (!session.active.compareAndSet(true, false)) {
            return;
        }
        if (session.timerId >= 0) {
            vertx.cancelTimer(session.timerId);
            session.timerId = -1L;
        }
        sessions.remove(session.sessionId, session);
        keyToSessionId.remove(session.sessionKey, session.sessionId);
        log.info("Stopped periodic polling session [{}]", session.sessionId);
        vertx.eventBus().publish(session.topic, new JsonObject()
            .put("streamType", "STREAM_ENDED")
            .put("streamId", session.sessionId)
            .put("reason", "STOPPED"));
    }

    private JsonObject buildSessionResponse(PollingSession s, boolean includeSamples) {
        JsonObject res = new JsonObject()
            .put("sessionId", s.sessionId)
            .put("topic", s.topic)
            .put("wsPath", "/ws/polling?sessionId=" + s.sessionId)
            .put("mode", "VERTX_PERIODIC_SNMP_GET")
            .put("targetHost", s.targetHost)
            .put("targetPort", s.targetPort)
            .put("oids", new JsonArray(s.oids))
            .put("pollIntervalMs", s.pollIntervalMs)
            .put("subscriberCount", s.subscribers.size())
            .put("createdAt", s.createdAt);
        if (includeSamples) {
            res.put("samples", s.snapshotSamples());
        } else {
            res.put("bufferedSamples", s.sampleCount());
        }
        return res;
    }

    private int validateAndResolveInterval(Integer requested) {
        if (requested == null) {
            return defaultIntervalMs;
        }
        if (requested < minIntervalMs) {
            throw new IllegalArgumentException(
                "pollIntervalMs must be at least " + minIntervalMs + "ms (" + (minIntervalMs / 1000.0)
                    + "s); short-duration polling is disabled in Vert.x setPeriodic short-lived Go process mode"
            );
        }
        if (requested > maxIntervalMs) {
            throw new IllegalArgumentException(
                "pollIntervalMs cannot exceed " + maxIntervalMs + "ms"
            );
        }
        return requested;
    }

    private Double extractNumericValue(Object value) {
        if (value instanceof Number num) {
            return num.doubleValue();
        }
        return null;
    }

    private double computeCounterDelta(String snmpType, double prev, double curr) {
        if (curr >= prev) {
            return curr - prev;
        }
        if ("Counter32".equals(snmpType)) {
            return (COUNTER32_MODULO - prev) + curr;
        }
        return -1;
    }

    private String buildSessionKey(SnmpTarget t, List<String> oids, int intervalMs) {
        List<String> sorted = new ArrayList<>(oids);
        Collections.sort(sorted);
        StringJoiner sj = new StringJoiner("|");
        sj.add(t.getHost());
        sj.add(String.valueOf(t.getPort()));
        sj.add(String.valueOf(t.getVersion()));
        sj.add(t.getCommunity() != null ? t.getCommunity() : "");
        sj.add(String.valueOf(intervalMs));
        sj.add(String.join(",", sorted));
        return sj.toString();
    }

    private Future<TargetContext> resolveTarget(PollingRequest request) {
        if (request.getProfileId() != null && !request.getProfileId().isBlank()) {
            Promise<TargetContext> promise = Promise.promise();
            JsonObject lookup = new JsonObject().put("id", request.getProfileId()).put("unmasked", true);
            vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_GET, lookup, ar -> {
                if (ar.succeeded()) {
                    DeviceProfile profile = ar.result().body().mapTo(DeviceProfile.class);
                    int timeout = request.getTimeoutMs() != null && request.getTimeoutMs() > 0
                        ? request.getTimeoutMs() : profile.getTimeoutMs();
                    int retries = request.getRetries() != null && request.getRetries() >= 0
                        ? request.getRetries() : profile.getRetries();
                    promise.complete(new TargetContext(profile.toSnmpTarget(), timeout, retries));
                } else if (ar.cause() instanceof ReplyException replyEx && replyEx.failureCode() == 404) {
                    promise.fail(new NoSuchElementException(replyEx.getMessage()));
                } else {
                    promise.fail(ar.cause());
                }
            });
            return promise.future();
        }
        int timeout = request.getTimeoutMs() != null && request.getTimeoutMs() > 0 ? request.getTimeoutMs() : 2000;
        int retries = request.getRetries() != null && request.getRetries() >= 0 ? request.getRetries() : 0;
        return Future.succeededFuture(new TargetContext(request.getTarget(), timeout, retries));
    }

    private static final class TargetContext {
        final SnmpTarget target;
        final int timeoutMs;
        final int retries;

        TargetContext(SnmpTarget target, int timeoutMs, int retries) {
            this.target = target;
            this.timeoutMs = timeoutMs;
            this.retries = retries;
        }
    }

    private static final class CounterSample {
        final double value;
        final long timestampMs;

        CounterSample(double value, long timestampMs) {
            this.value = value;
            this.timestampMs = timestampMs;
        }
    }

    private static final class PollingSession {
        final String sessionId;
        final String sessionKey;
        final String topic;
        final SnmpTarget target;
        final String targetHost;
        final int targetPort;
        final int timeoutMs;
        final int retries;
        final List<String> oids;
        final int pollIntervalMs;
        final String createdAt = Instant.now().toString();
        final Set<String> subscribers = ConcurrentHashMap.newKeySet();
        final Map<String, CounterSample> prevCounters = new ConcurrentHashMap<>();
        final Deque<JsonObject> recentSamples = new ArrayDeque<>(SAMPLE_BUFFER_CAPACITY);
        final AtomicBoolean active = new AtomicBoolean(true);
        final AtomicBoolean pollInFlight = new AtomicBoolean(false);
        volatile long timerId = -1L;

        PollingSession(String sessionId, String sessionKey, String topic,
                       SnmpTarget target, int timeoutMs, int retries,
                       List<String> oids, int pollIntervalMs) {
            this.sessionId = sessionId;
            this.sessionKey = sessionKey;
            this.topic = topic;
            this.target = target;
            this.targetHost = target.getHost();
            this.targetPort = target.getPort();
            this.timeoutMs = timeoutMs;
            this.retries = retries;
            this.oids = oids;
            this.pollIntervalMs = pollIntervalMs;
        }

        synchronized void appendSample(JsonObject sample) {
            if (recentSamples.size() >= SAMPLE_BUFFER_CAPACITY) {
                recentSamples.pollFirst();
            }
            recentSamples.addLast(sample);
        }

        synchronized JsonArray snapshotSamples() {
            JsonArray arr = new JsonArray();
            for (JsonObject s : recentSamples) {
                arr.add(s);
            }
            return arr;
        }

        synchronized int sampleCount() {
            return recentSamples.size();
        }
    }
}
