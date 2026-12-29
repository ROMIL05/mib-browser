package com.snmp.browser.service;

import com.snmp.browser.model.DeviceProfile;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;

import java.util.List;

public interface DeviceProfileService {

    Future<DeviceProfile> saveProfile(DeviceProfile profile);

    Future<DeviceProfile> getProfile(Long id, boolean unmasked);

    Future<List<DeviceProfile>> listProfiles();

    Future<Boolean> deleteProfile(Long id);

    Future<JsonObject> testConnection(JsonObject payload, Vertx vertx);
}
