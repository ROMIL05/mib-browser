package com.snmp.browser.verticle.config;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.config.DatabaseConfig;
import com.snmp.browser.model.DeviceProfile;
import com.snmp.browser.repository.DeviceProfileRepository;
import com.snmp.browser.repository.impl.PostgresDeviceProfileRepository;
import com.snmp.browser.security.CredentialCipher;
import com.snmp.browser.service.DeviceProfileService;
import com.snmp.browser.service.impl.DeviceProfileServiceImpl;
import com.snmp.browser.util.IdParser;
import io.vertx.core.AbstractVerticle;
import io.vertx.core.Promise;
import io.vertx.core.eventbus.Message;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.sqlclient.Pool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ConfigVerticle extends AbstractVerticle {

    private static final Logger log = LoggerFactory.getLogger(ConfigVerticle.class);

    private DeviceProfileRepository repository;
    private DeviceProfileService profileService;

    public ConfigVerticle() {}

    public ConfigVerticle(DeviceProfileRepository repository) {
        this.repository = repository;
    }

    @Override
    public void start(Promise<Void> startPromise) {
        if (this.repository == null) {
            JsonObject pgConfig = config().getJsonObject("postgres");
            if (pgConfig == null) {
                startPromise.fail("FATAL: Missing mandatory 'postgres' configuration block in application.json");
                return;
            }

            CredentialCipher cipher = new CredentialCipher();
            try {
                Pool pool = DatabaseConfig.createPgPool(vertx, pgConfig);
                this.repository = new PostgresDeviceProfileRepository(pool, cipher);
                log.info("Connecting to PostgreSQL at {}:{}/{}...",
                    pgConfig.getString("host", "localhost"),
                    pgConfig.getInteger("port", 5432),
                    pgConfig.getString("database", "postgres"));
            } catch (Exception ex) {
                log.error("FATAL: Failed to initialize PostgreSQL pool: {}", ex.getMessage(), ex);
                startPromise.fail(ex);
                return;
            }
        }

        // Initialize Repository (verifies schema & creates table if needed)
        this.repository.init()
            .onSuccess(v -> {
                this.profileService = new DeviceProfileServiceImpl(this.repository);

                // Register Event Bus handlers
                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.CONFIG_TARGET_SAVE, this::handleSave);
                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.CONFIG_TARGET_GET, this::handleGet);
                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.CONFIG_TARGET_LIST, this::handleList);
                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.CONFIG_TARGET_DELETE, this::handleDelete);
                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.CONFIG_TARGET_TEST, this::handleTestConnection);

                log.info("ConfigVerticle successfully connected to PostgreSQL");
                startPromise.complete();
            })
            .onFailure(err -> {
                log.error("FATAL: PostgreSQL connection failed or database unreachable: {}", err.getMessage());
                startPromise.fail(err);
            });
    }

    @Override
    public void stop(Promise<Void> stopPromise) {
        if (repository != null) {
            repository.close().onComplete(ar -> stopPromise.complete());
        } else {
            stopPromise.complete();
        }
    }

    private void handleSave(Message<JsonObject> message) {
        JsonObject body = message.body();
        if (body == null) {
            message.fail(400, "Request body cannot be null");
            return;
        }

        try {
            DeviceProfile profile = body.mapTo(DeviceProfile.class);
            profileService.saveProfile(profile)
                .onSuccess(saved -> {
                    vertx.eventBus().publish(EventBusAddresses.CONFIG_TARGET_CHANGED, new JsonObject()
                        .put("action", "SAVE").put("id", saved.getId()));
                    message.reply(JsonObject.mapFrom(saved.toMasked()));
                })
                .onFailure(err -> message.fail(500, err.getMessage()));
        } catch (Exception e) {
            message.fail(400, "Invalid profile payload: " + e.getMessage());
        }
    }

    private void handleGet(Message<JsonObject> message) {
        JsonObject body = message.body();
        Long id;
        try {
            id = IdParser.parseRequired(body != null ? body.getValue("id") : null, "id");
        } catch (IllegalArgumentException e) {
            message.fail(400, e.getMessage());
            return;
        }
        boolean unmasked = body != null && body.getBoolean("unmasked", false);

        profileService.getProfile(id, unmasked)
            .onSuccess(profile -> {
                if (profile == null) {
                    message.fail(404, "Profile not found with id: " + id);
                } else {
                    message.reply(JsonObject.mapFrom(profile));
                }
            })
            .onFailure(err -> message.fail(400, err.getMessage()));
    }

    private void handleList(Message<JsonObject> message) {
        profileService.listProfiles()
            .onSuccess(list -> {
                JsonArray array = new JsonArray();
                for (DeviceProfile p : list) {
                    array.add(JsonObject.mapFrom(p));
                }
                message.reply(new JsonObject().put("profiles", array).put("total", array.size()));
            })
            .onFailure(err -> message.fail(500, err.getMessage()));
    }

    private void handleDelete(Message<JsonObject> message) {
        JsonObject body = message.body();
        Long id;
        try {
            id = IdParser.parseRequired(body != null ? body.getValue("id") : null, "id");
        } catch (IllegalArgumentException e) {
            message.fail(400, e.getMessage());
            return;
        }

        profileService.deleteProfile(id)
            .onSuccess(deleted -> {
                if (Boolean.TRUE.equals(deleted)) {
                    vertx.eventBus().publish(EventBusAddresses.CONFIG_TARGET_CHANGED, new JsonObject()
                        .put("action", "DELETE").put("id", id));
                    message.reply(new JsonObject().put("success", true).put("deletedId", id));
                } else {
                    message.fail(404, "Profile not found with id: " + id);
                }
            })
            .onFailure(err -> message.fail(400, err.getMessage()));
    }

    private void handleTestConnection(Message<JsonObject> message) {
        profileService.testConnection(message.body(), vertx)
            .onSuccess(message::reply)
            .onFailure(err -> message.fail(500, err.getMessage()));
    }
}
