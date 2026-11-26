package com.snmp.browser.service;

import com.snmp.browser.model.DeviceProfile;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;

import java.util.List;

/**
 * Service Interface encapsulating business logic for Device Connections.
 */
public interface DeviceProfileService {

    /**
     * Creates a new device profile or applies a partial update to an existing one.
     */
    Future<DeviceProfile> saveProfile(DeviceProfile profile);

    /**
     * Retrieves a profile by ID.
     * @param unmasked if true, returns plaintext credentials (internal use); if false, returns masked (********).
     */
    Future<DeviceProfile> getProfile(String id, boolean unmasked);

    /**
     * Lists all saved device profiles with credentials masked.
     */
    Future<List<DeviceProfile>> listProfiles();

    /**
     * Removes a profile by ID.
     */
    Future<Boolean> deleteProfile(String id);

    /**
     * Tests SNMP reachability of a saved device profile or ad-hoc payload via Go Engine.
     */
    Future<JsonObject> testConnection(JsonObject payload, Vertx vertx);
}
