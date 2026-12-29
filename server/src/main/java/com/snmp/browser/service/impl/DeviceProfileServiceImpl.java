package com.snmp.browser.service.impl;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.DeviceProfile;
import com.snmp.browser.model.RequestEnvelope;
import com.snmp.browser.model.SnmpTarget;
import com.snmp.browser.repository.DeviceProfileRepository;
import com.snmp.browser.service.DeviceProfileService;
import com.snmp.browser.util.IdParser;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class DeviceProfileServiceImpl implements DeviceProfileService {

    private static final Logger log = LoggerFactory.getLogger(DeviceProfileServiceImpl.class);

    private final DeviceProfileRepository repository;

    public DeviceProfileServiceImpl(DeviceProfileRepository repository) {
        this.repository = repository;
    }

    @Override
    public Future<DeviceProfile> saveProfile(DeviceProfile profile) {
        // Business Validation
        if (profile == null) {
            return Future.failedFuture(new IllegalArgumentException("DeviceProfile payload cannot be null"));
        }
        if (profile.getHost() == null || profile.getHost().isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("Device host cannot be empty"));
        }
        if (profile.getPort() <= 0 || profile.getPort() > 65535) {
            return Future.failedFuture(new IllegalArgumentException("Device port must be between 1 and 65535"));
        }

        // If updating an existing profile, merge non-masked fields
        if (profile.getId() != null) {
            return repository.findById(profile.getId())
                .compose(existing -> {
                    DeviceProfile toSave = (existing != null) ? existing.withUpdates(profile) : profile;
                    return repository.save(toSave);
                })
                .onSuccess(saved -> log.info("Updated device profile id={} host={}:{} version={}",
                    saved.getId(), saved.getHost(), saved.getPort(), saved.getVersion()));
        }

        return repository.save(profile)
            .onSuccess(saved -> log.info("Created device profile id={} host={}:{} version={}",
                saved.getId(), saved.getHost(), saved.getPort(), saved.getVersion()));
    }

    @Override
    public Future<DeviceProfile> getProfile(Long id, boolean unmasked) {
        if (id == null || id <= 0) {
            return Future.failedFuture(new IllegalArgumentException("Profile id must be a valid positive integer"));
        }

        return repository.findById(id)
            .map(profile -> {
                if (profile == null) {
                    return null;
                }
                return unmasked ? profile : profile.toMasked();
            });
    }

    @Override
    public Future<List<DeviceProfile>> listProfiles() {
        return repository.findAll()
            .map(list -> {
                List<DeviceProfile> maskedList = new ArrayList<>(list.size());
                for (DeviceProfile p : list) {
                    maskedList.add(p.toMasked());
                }
                return maskedList;
            });
    }

    @Override
    public Future<Boolean> deleteProfile(Long id) {
        if (id == null || id <= 0) {
            return Future.failedFuture(new IllegalArgumentException("Profile id must be a valid positive integer"));
        }
        return repository.deleteById(id)
            .onSuccess(deleted -> log.info("Delete device profile id={} deleted={}", id, deleted));
    }

    @Override
    public Future<JsonObject> testConnection(JsonObject payload, Vertx vertx) {
        if (payload == null) {
            return Future.failedFuture(new IllegalArgumentException("Test payload cannot be null"));
        }

        Object rawId = payload.getValue("id");
        Future<SnmpTarget> targetFuture;
        int timeoutMs = payload.getInteger("timeoutMs", 3000);
        int retries = payload.getInteger("retries", 1);

        if (rawId != null && !rawId.toString().isBlank()) {
            Long id;
            try {
                id = IdParser.parseRequired(rawId, "id");
            } catch (IllegalArgumentException e) {
                return Future.failedFuture(e);
            }
            // Test saved profile
            targetFuture = repository.findById(id)
                .compose(profile -> {
                    if (profile == null) {
                        return Future.failedFuture(new IllegalArgumentException("Profile not found with id: " + id));
                    }
                    return Future.succeededFuture(profile.toSnmpTarget());
                });
        } else {
            // Test ad-hoc target
            try {
                DeviceProfile adhoc = payload.mapTo(DeviceProfile.class);
                targetFuture = Future.succeededFuture(adhoc.toSnmpTarget());
            } catch (Exception e) {
                return Future.failedFuture(new IllegalArgumentException("Invalid target parameters: " + e.getMessage()));
            }
        }

        return targetFuture.compose(target -> {
            log.info("Testing SNMP reachability target={}:{} version={}",
                target.getHost(), target.getPort(), target.getVersion());
            RequestEnvelope request = new RequestEnvelope(
                "ping-" + UUID.randomUUID(),
                "SNMP_PING",
                timeoutMs,
                retries,
                target,
                null
            );

            Promise<JsonObject> promise = Promise.promise();
            vertx.eventBus().<JsonObject>request(EventBusAddresses.PROCESS_EXECUTE, JsonObject.mapFrom(request), ar -> {
                if (ar.succeeded()) {
                    promise.complete(ar.result().body());
                } else {
                    promise.fail(ar.cause());
                }
            });
            return promise.future();
        });
    }
}
