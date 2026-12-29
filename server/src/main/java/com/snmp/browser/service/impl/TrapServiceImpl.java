package com.snmp.browser.service.impl;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.ReceivedTrap;
import com.snmp.browser.model.TrapForwardTarget;
import com.snmp.browser.model.TrapProfile;
import com.snmp.browser.repository.TrapRepository;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public class TrapServiceImpl {

    private static final Logger log = LoggerFactory.getLogger(TrapServiceImpl.class);
    private static final long DEVICE_CACHE_TTL_MS = 5_000L;

    private final Vertx vertx;
    private final TrapRepository repository;
    private final TrapForwarderService forwarder;

    private final List<TrapProfile> profileCache = new CopyOnWriteArrayList<>();
    private final Map<Long, TrapForwardTarget> forwardTargetCache = new ConcurrentHashMap<>();
    private final Map<String, DeviceInfo> deviceCacheByHost = new ConcurrentHashMap<>();
    private volatile long lastDeviceCacheRefreshMs = 0L;

    private final AtomicBoolean allowOnlyRegisteredDevices;
    private final AtomicLong receivedCount = new AtomicLong(0);
    private final AtomicLong droppedUnregisteredCount = new AtomicLong(0);
    private final AtomicLong forwardedCount = new AtomicLong(0);
    private volatile String lastTrapAt;

    public TrapServiceImpl(Vertx vertx, TrapRepository repository, TrapForwarderService forwarder,
                           boolean allowOnlyRegisteredDevices) {
        this.vertx = vertx;
        this.repository = repository;
        this.forwarder = forwarder;
        this.allowOnlyRegisteredDevices = new AtomicBoolean(allowOnlyRegisteredDevices);
    }

    public Future<Void> warmCaches() {
        return refreshProfiles()
            .compose(v -> refreshForwardTargets())
            .compose(v -> refreshDeviceCache());
    }

    public void setAllowOnlyRegisteredDevices(boolean enabled) {
        this.allowOnlyRegisteredDevices.set(enabled);
        log.info("Updated trap listener allowOnlyRegisteredDevices={}", enabled);
    }

    public boolean isAllowOnlyRegisteredDevices() {
        return allowOnlyRegisteredDevices.get();
    }

    public long getReceivedCount() { return receivedCount.get(); }
    public long getDroppedUnregisteredCount() { return droppedUnregisteredCount.get(); }
    public long getForwardedCount() { return forwardedCount.get(); }
    public String getLastTrapAt() { return lastTrapAt; }

    public Future<Void> processIncomingTrap(JsonObject rawTrap) {
        String sourceIp = rawTrap.getString("sourceIp", "");
        if (sourceIp.isBlank()) {
            return Future.succeededFuture();
        }

        long now = System.currentTimeMillis();
        boolean stale = (now - lastDeviceCacheRefreshMs) > DEVICE_CACHE_TTL_MS;
        boolean needRefresh = stale || (allowOnlyRegisteredDevices.get() && !deviceCacheByHost.containsKey(sourceIp));

        Future<Void> prep = needRefresh ? refreshDeviceCache() : Future.succeededFuture();
        return prep.compose(v -> ingestPreparedTrap(rawTrap, sourceIp));
    }

    private Future<Void> ingestPreparedTrap(JsonObject rawTrap, String sourceIp) {
        DeviceInfo device = deviceCacheByHost.get(sourceIp);
        if (allowOnlyRegisteredDevices.get() && device == null) {
            long dropped = droppedUnregisteredCount.incrementAndGet();
            log.warn("Dropped trap from unregistered sourceIp={} (allowOnlyRegisteredDevices=true, droppedTotal={})",
                sourceIp, dropped);
            return Future.succeededFuture();
        }

        ReceivedTrap trap = new ReceivedTrap();
        Long ts = rawTrap.getLong("timestamp");
        trap.setReceivedAt(ts != null ? Instant.ofEpochMilli(ts) : Instant.now());
        trap.setSourceIp(sourceIp);
        trap.setVersion(rawTrap.getString("version", "v2c"));
        trap.setInform(Boolean.TRUE.equals(rawTrap.getBoolean("isInform")));
        trap.setEnterprise(rawTrap.getString("enterprise"));
        trap.setGenericTrap(rawTrap.getInteger("genericTrap", 0));
        trap.setSpecificTrap(rawTrap.getInteger("specificTrap", 0));
        trap.setTrapOid(rawTrap.getString("trapOid"));
        trap.setTrapName(rawTrap.getString("trapName"));

        if (device != null) {
            trap.setDeviceId(device.id);
            trap.setDeviceName(device.name);
        }

        JsonArray varsArr = rawTrap.getJsonArray("variables");
        if (varsArr != null) {
            List<Map<String, Object>> vars = new ArrayList<>(varsArr.size());
            for (int i = 0; i < varsArr.size(); i++) {
                vars.add(varsArr.getJsonObject(i).getMap());
            }
            trap.setVariables(vars);
        }

        TrapProfile matched = findBestMatchingProfile(trap.getTrapOid());
        List<TrapForwardTarget> targetsToForward = new ArrayList<>();
        if (matched != null) {
            trap.setSeverity(matched.getSeverity() != null ? matched.getSeverity().toUpperCase(Locale.ROOT) : "INFO");
            trap.setMatchedProfileId(matched.getId());
            trap.setMatchedProfileName(matched.getName());
            if (matched.getForwardTargetIds() != null) {
                for (Long tid : matched.getForwardTargetIds()) {
                    TrapForwardTarget ft = forwardTargetCache.get(tid);
                    if (ft != null && ft.isEnabled()) {
                        targetsToForward.add(ft);
                    }
                }
            }
        }

        return repository.saveTrap(trap).compose(saved -> {
            receivedCount.incrementAndGet();
            lastTrapAt = saved.getReceivedAt().toString();

            JsonObject eventJson = JsonObject.mapFrom(saved).put("streamType", "TRAP");
            vertx.eventBus().publish(EventBusAddresses.TRAP_INCOMING_STREAM, eventJson);

            log.info("Received {} trap id={} source={}({}) oid={} name={} severity={}",
                saved.getVersion(), saved.getId(), saved.getSourceIp(),
                saved.getDeviceName() != null ? saved.getDeviceName() : "unregistered",
                saved.getTrapOid(), saved.getTrapName(), saved.getSeverity());

            if (targetsToForward.isEmpty()) {
                return Future.succeededFuture();
            }

            return forwarder.forward(saved, targetsToForward)
                .compose(sent -> {
                    if (sent > 0) {
                        forwardedCount.addAndGet(sent);
                        saved.setForwardedCount(sent);
                        return repository.updateTrapForwardedCount(saved.getId(), sent);
                    }
                    return Future.succeededFuture();
                });
        });
    }

    private TrapProfile findBestMatchingProfile(String trapOid) {
        if (trapOid == null || trapOid.isBlank()) {
            return null;
        }
        String clean = trapOid.startsWith(".") ? trapOid.substring(1) : trapOid;
        TrapProfile best = null;
        int bestLen = -1;

        for (TrapProfile p : profileCache) {
            if (!p.isEnabled() || p.getTrapOid() == null || p.getTrapOid().isBlank()) {
                continue;
            }
            String rule = p.getTrapOid().trim();
            if (rule.startsWith(".")) {
                rule = rule.substring(1);
            }
            boolean match;
            if (rule.endsWith(".*")) {
                String prefix = rule.substring(0, rule.length() - 2);
                match = clean.equals(prefix) || clean.startsWith(prefix + ".");
            } else {
                match = clean.equals(rule);
            }
            if (match && rule.length() > bestLen) {
                best = p;
                bestLen = rule.length();
            }
        }
        return best;
    }

    public Future<TrapProfile> saveProfile(TrapProfile p) {
        if (p == null || p.getName() == null || p.getName().isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("Trap profile 'name' is required"));
        }
        if (p.getTrapOid() == null || p.getTrapOid().isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("Trap profile 'trapOid' is required"));
        }
        if (p.getSeverity() == null || p.getSeverity().isBlank()) {
            p.setSeverity("INFO");
        } else {
            String sev = p.getSeverity().toUpperCase(Locale.ROOT);
            if (!Set.of("INFO", "WARNING", "CRITICAL").contains(sev)) {
                return Future.failedFuture(new IllegalArgumentException("severity must be INFO, WARNING, or CRITICAL"));
            }
            p.setSeverity(sev);
        }
        return repository.saveProfile(p).compose(saved -> refreshProfiles().map(saved));
    }

    public Future<List<TrapProfile>> listProfiles() {
        return repository.findAllProfiles();
    }

    public Future<Boolean> deleteProfile(Long id) {
        if (id == null || id <= 0) {
            return Future.failedFuture(new IllegalArgumentException("Profile id must be a valid positive integer"));
        }
        return repository.deleteProfile(id).compose(deleted -> refreshProfiles().map(deleted));
    }

    public Future<TrapForwardTarget> saveForwardTarget(TrapForwardTarget t) {
        if (t == null || t.getName() == null || t.getName().isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("Forward target 'name' is required"));
        }
        if (t.getEndpoint() == null || t.getEndpoint().isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("Forward target 'endpoint' is required"));
        }
        String type = t.getType() != null ? t.getType().toUpperCase(Locale.ROOT) : "";
        if (!"WEBHOOK".equals(type) && !"SYSLOG".equals(type)) {
            return Future.failedFuture(new IllegalArgumentException("Forward target 'type' must be WEBHOOK or SYSLOG"));
        }
        t.setType(type);
        return repository.saveForwardTarget(t)
            .compose(saved -> refreshForwardTargets().map(saved.toMasked()));
    }

    public Future<List<TrapForwardTarget>> listForwardTargets() {
        return repository.findAllForwardTargets().map(list -> {
            List<TrapForwardTarget> masked = new ArrayList<>(list.size());
            for (TrapForwardTarget t : list) {
                masked.add(t.toMasked());
            }
            return masked;
        });
    }

    public Future<Boolean> deleteForwardTarget(Long id) {
        if (id == null || id <= 0) {
            return Future.failedFuture(new IllegalArgumentException("Forward target id must be a valid positive integer"));
        }
        return repository.deleteForwardTarget(id).compose(deleted -> refreshForwardTargets().map(deleted));
    }


    public Future<List<ReceivedTrap>> queryTraps(
        String sourceIp, String trapOid, String severity, String search, int limit, int offset
    ) {
        return repository.queryTraps(sourceIp, trapOid, severity, search, limit, offset);
    }

    public Future<ReceivedTrap> findTrapById(Long id) {
        return repository.findTrapById(id);
    }

    public Future<Integer> clearTraps() {
        return repository.clearTraps();
    }

    private Future<Void> refreshProfiles() {
        return repository.findAllProfiles().map(list -> {
            profileCache.clear();
            profileCache.addAll(list);
            return null;
        });
    }

    private Future<Void> refreshForwardTargets() {
        return repository.findAllForwardTargets().map(list -> {
            forwardTargetCache.clear();
            for (TrapForwardTarget t : list) {
                forwardTargetCache.put(t.getId(), t);
            }
            return null;
        });
    }

    public Future<Void> refreshDeviceCache() {
        Promise<Void> promise = Promise.promise();
        vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_LIST, new JsonObject(), ar -> {
            if (ar.succeeded() && ar.result().body() != null) {
                JsonArray devices = ar.result().body().getJsonArray("profiles");
                if (devices != null) {
                    deviceCacheByHost.clear();
                    for (int i = 0; i < devices.size(); i++) {
                        JsonObject d = devices.getJsonObject(i);
                        String host = d.getString("host");
                        if (host != null && !host.isBlank()) {
                            deviceCacheByHost.put(host.trim(), new DeviceInfo(d.getLong("id"), d.getString("name")));
                        }
                    }
                }
            }
            lastDeviceCacheRefreshMs = System.currentTimeMillis();
            promise.complete();
        });
        return promise.future();
    }

    private static final class DeviceInfo {
        final Long id;
        final String name;

        DeviceInfo(Long id, String name) {
            this.id = id;
            this.name = name;
        }
    }
}
