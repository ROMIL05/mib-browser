package com.snmp.browser.repository;

import com.snmp.browser.model.ReceivedTrap;
import com.snmp.browser.model.TrapForwardTarget;
import com.snmp.browser.model.TrapProfile;
import io.vertx.core.Future;

import java.util.List;

/**
 * Persistence interface for Trap Profiles, Trap Forward Targets, and Received Traps.
 */
public interface TrapRepository {

    Future<Void> init();

    // Trap Profiles
    Future<TrapProfile> saveProfile(TrapProfile profile);
    Future<List<TrapProfile>> findAllProfiles();
    Future<Boolean> deleteProfile(String id);

    // Trap Forward Targets
    Future<TrapForwardTarget> saveForwardTarget(TrapForwardTarget target);
    Future<List<TrapForwardTarget>> findAllForwardTargets();
    Future<Boolean> deleteForwardTarget(String id);

    // Received Traps
    Future<ReceivedTrap> saveTrap(ReceivedTrap trap);
    Future<Void> updateTrapForwardedCount(String trapId, int forwardedCount);
    Future<List<ReceivedTrap>> queryTraps(String sourceIp, String trapOid, String severity, String search, int limit, int offset);
    Future<ReceivedTrap> findTrapById(String id);
    Future<Integer> clearTraps();

    Future<Void> close();
}
