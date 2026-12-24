package com.snmp.browser.repository;

import com.snmp.browser.model.DeviceProfile;
import io.vertx.core.Future;

import java.util.List;

public interface DeviceProfileRepository {

    Future<Void> init();

    Future<DeviceProfile> save(DeviceProfile profile);

    Future<DeviceProfile> findById(String id);

    Future<List<DeviceProfile>> findAll();

    Future<Boolean> deleteById(String id);

    Future<Void> close();
}
