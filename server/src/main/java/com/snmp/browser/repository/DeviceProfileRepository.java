package com.snmp.browser.repository;

import com.snmp.browser.model.DeviceProfile;
import io.vertx.core.Future;

import java.util.List;

/**
 * Data Access Object (DAO) / Repository Interface for SNMP Device Profiles.
 */
public interface DeviceProfileRepository {

    /**
     * Initializes the repository (e.g., verifying schema or loading cache).
     */
    Future<Void> init();

    /**
     * Persists or updates a device profile.
     */
    Future<DeviceProfile> save(DeviceProfile profile);

    /**
     * Finds a device profile by its unique UUID.
     */
    Future<DeviceProfile> findById(String id);

    /**
     * Retrieves all saved device profiles.
     */
    Future<List<DeviceProfile>> findAll();

    /**
     * Deletes a device profile by ID.
     * @return true if deleted, false if not found.
     */
    Future<Boolean> deleteById(String id);

    /**
     * Gracefully releases resources.
     */
    Future<Void> close();
}
