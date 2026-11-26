package com.snmp.browser.testutil;

import com.snmp.browser.model.DeviceProfile;
import com.snmp.browser.repository.DeviceProfileRepository;
import io.vertx.core.Future;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Clean In-Memory Mock Repository strictly for Unit & Integration Tests.
 * Production code never uses this - production code strictly uses PostgresDeviceProfileRepository.
 */
public class MockDeviceProfileRepository implements DeviceProfileRepository {

    private final Map<String, DeviceProfile> storage = new ConcurrentHashMap<>();

    @Override
    public Future<Void> init() {
        return Future.succeededFuture();
    }

    @Override
    public Future<DeviceProfile> save(DeviceProfile profile) {
        storage.put(profile.getId(), profile);
        return Future.succeededFuture(profile);
    }

    @Override
    public Future<DeviceProfile> findById(String id) {
        return Future.succeededFuture(storage.get(id));
    }

    @Override
    public Future<List<DeviceProfile>> findAll() {
        return Future.succeededFuture(new ArrayList<>(storage.values()));
    }

    @Override
    public Future<Boolean> deleteById(String id) {
        return Future.succeededFuture(storage.remove(id) != null);
    }

    @Override
    public Future<Void> close() {
        storage.clear();
        return Future.succeededFuture();
    }
}
