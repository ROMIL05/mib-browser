package com.snmp.browser.testutil;

import com.snmp.browser.model.ReceivedTrap;
import com.snmp.browser.model.TrapForwardTarget;
import com.snmp.browser.model.TrapProfile;
import com.snmp.browser.repository.TrapRepository;
import io.vertx.core.Future;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory TrapRepository strictly for unit and integration tests.
 */
public class MockTrapRepository implements TrapRepository {

    private final AtomicLong profileSeq = new AtomicLong(1L);
    private final AtomicLong targetSeq = new AtomicLong(1L);
    private final AtomicLong trapSeq = new AtomicLong(1L);

    private final Map<Long, TrapProfile> profiles = new ConcurrentHashMap<>();
    private final Map<Long, TrapForwardTarget> targets = new ConcurrentHashMap<>();
    private final Map<Long, ReceivedTrap> traps = new ConcurrentHashMap<>();

    @Override
    public Future<Void> init() {
        return Future.succeededFuture();
    }

    @Override
    public Future<TrapProfile> saveProfile(TrapProfile profile) {
        if (profile.getId() == null) {
            profile.setId(profileSeq.getAndIncrement());
        }
        profiles.put(profile.getId(), profile);
        return Future.succeededFuture(profile);
    }

    @Override
    public Future<List<TrapProfile>> findAllProfiles() {
        List<TrapProfile> list = new ArrayList<>(profiles.values());
        list.sort(Comparator.comparing(p -> p.getName() != null ? p.getName() : ""));
        return Future.succeededFuture(list);
    }

    @Override
    public Future<Boolean> deleteProfile(Long id) {
        return Future.succeededFuture(profiles.remove(id) != null);
    }

    @Override
    public Future<TrapForwardTarget> saveForwardTarget(TrapForwardTarget target) {
        if (target.getId() == null) {
            target.setId(targetSeq.getAndIncrement());
        }
        targets.put(target.getId(), target);
        return Future.succeededFuture(target);
    }

    @Override
    public Future<List<TrapForwardTarget>> findAllForwardTargets() {
        List<TrapForwardTarget> list = new ArrayList<>(targets.values());
        list.sort(Comparator.comparing(t -> t.getName() != null ? t.getName() : ""));
        return Future.succeededFuture(list);
    }

    @Override
    public Future<Boolean> deleteForwardTarget(Long id) {
        return Future.succeededFuture(targets.remove(id) != null);
    }

    @Override
    public Future<ReceivedTrap> saveTrap(ReceivedTrap trap) {
        if (trap.getId() == null) {
            trap.setId(trapSeq.getAndIncrement());
        }
        traps.put(trap.getId(), trap);
        return Future.succeededFuture(trap);
    }

    @Override
    public Future<Void> updateTrapForwardedCount(Long trapId, int forwardedCount) {
        ReceivedTrap t = traps.get(trapId);
        if (t != null) {
            t.setForwardedCount(forwardedCount);
        }
        return Future.succeededFuture();
    }

    @Override
    public Future<List<ReceivedTrap>> queryTraps(
        String sourceIp, String trapOid, String severity, String search, int limit, int offset
    ) {
        List<ReceivedTrap> filtered = new ArrayList<>();
        for (ReceivedTrap t : traps.values()) {
            if (sourceIp != null && !sourceIp.isBlank() && !sourceIp.trim().equals(t.getSourceIp())) {
                continue;
            }
            if (trapOid != null && !trapOid.isBlank() && (t.getTrapOid() == null || !t.getTrapOid().startsWith(trapOid.trim()))) {
                continue;
            }
            if (severity != null && !severity.isBlank() && !severity.trim().equalsIgnoreCase(t.getSeverity())) {
                continue;
            }
            if (search != null && !search.isBlank()) {
                String q = search.trim().toLowerCase(Locale.ROOT);
                boolean hit = containsIgnoreCase(t.getTrapName(), q)
                    || containsIgnoreCase(t.getTrapOid(), q)
                    || containsIgnoreCase(t.getDeviceName(), q)
                    || containsIgnoreCase(t.getSourceIp(), q);
                if (!hit) continue;
            }
            filtered.add(t);
        }
        filtered.sort(Comparator.comparing(ReceivedTrap::getReceivedAt).reversed());
        int effOffset = Math.max(0, offset);
        int effLimit = Math.max(1, Math.min(500, limit <= 0 ? 50 : limit));
        if (effOffset >= filtered.size()) {
            return Future.succeededFuture(List.of());
        }
        return Future.succeededFuture(new ArrayList<>(filtered.subList(effOffset, Math.min(filtered.size(), effOffset + effLimit))));
    }

    @Override
    public Future<ReceivedTrap> findTrapById(Long id) {
        return Future.succeededFuture(traps.get(id));
    }

    @Override
    public Future<Integer> clearTraps() {
        int count = traps.size();
        traps.clear();
        return Future.succeededFuture(count);
    }

    @Override
    public Future<Void> close() {
        profiles.clear();
        targets.clear();
        traps.clear();
        return Future.succeededFuture();
    }

    private boolean containsIgnoreCase(String value, String needleLower) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needleLower);
    }
}
