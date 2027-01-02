package com.snmp.browser.verticle.mib;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.config.DatabaseConfig;
import com.snmp.browser.repository.MibRepository;
import com.snmp.browser.repository.impl.PostgresMibRepository;
import com.snmp.browser.service.MibService;
import com.snmp.browser.service.impl.MibServiceImpl;
import com.snmp.browser.util.IdParser;
import io.vertx.core.AbstractVerticle;
import io.vertx.core.Promise;
import io.vertx.core.eventbus.Message;
import io.vertx.core.json.JsonObject;
import io.vertx.sqlclient.Pool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.NoSuchElementException;

/**
 * Vert.x Verticle acting as the Event Bus Adapter for MIB File Management
 * and MIB Explorer operations.
 */
public class MibVerticle extends AbstractVerticle {

    private static final Logger log = LoggerFactory.getLogger(MibVerticle.class);

    private MibRepository repository;
    private MibService mibService;

    public MibVerticle() {}

    public MibVerticle(MibRepository repository) {
        this.repository = repository;
    }

    @Override
    public void start(Promise<Void> startPromise) {
        if (this.repository == null) {
            JsonObject pgConfig = config().getJsonObject("postgres");
            if (pgConfig == null) {
                startPromise.fail("FATAL: Missing mandatory 'postgres' configuration block for MibVerticle");
                return;
            }
            Pool pool = DatabaseConfig.createPgPool(vertx, pgConfig);
            this.repository = new PostgresMibRepository(pool);
        }

        this.repository.init()
            .onSuccess(v -> {
                this.mibService = new MibServiceImpl(vertx, this.repository);

                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.MIB_UPLOAD, this::handleUpload);
                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.MIB_LIST, this::handleList);
                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.MIB_DELETE, this::handleDelete);
                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.MIB_TREE, this::handleTree);
                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.MIB_RESOLVE_OID, this::handleLookup);
                vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.MIB_SEARCH, this::handleSearch);

                log.info("✓ MibVerticle successfully started");
                startPromise.complete();
            })
            .onFailure(err -> {
                log.error("FATAL: MibVerticle failed to initialize repository: {}", err.getMessage());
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

    private void handleUpload(Message<JsonObject> message) {
        JsonObject body = message.body();
        if (body == null) {
            message.fail(400, "Request body cannot be null");
            return;
        }
        String fileName = body.getString("fileName");
        String content = body.getString("content");

        mibService.uploadAndParseMib(fileName, content)
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleList(Message<JsonObject> message) {
        mibService.listModules()
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleDelete(Message<JsonObject> message) {
        Long id;
        try {
            id = IdParser.parseRequired(message.body() != null ? message.body().getValue("id") : null, "id");
        } catch (IllegalArgumentException e) {
            message.fail(400, e.getMessage());
            return;
        }
        mibService.deleteModule(id)
            .onSuccess(deleted -> {
                if (Boolean.TRUE.equals(deleted)) {
                    message.reply(new JsonObject().put("success", true).put("deletedId", id));
                } else {
                    message.fail(404, "MIB module not found with id: " + id);
                }
            })
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleTree(Message<JsonObject> message) {
        String parentOid = message.body() != null ? message.body().getString("parentOid", "") : "";
        mibService.getTreeNodes(parentOid)
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleLookup(Message<JsonObject> message) {
        String query = message.body() != null ? message.body().getString("query", "") : "";
        mibService.lookupOidOrName(query)
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleSearch(Message<JsonObject> message) {
        JsonObject body = message.body() != null ? message.body() : new JsonObject();
        String query = body.getString("query", "");
        int limit = body.getInteger("limit", 50);
        mibService.searchMib(query, limit)
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void failWithCode(Message<JsonObject> message, Throwable err) {
        if (err instanceof IllegalArgumentException) {
            message.fail(400, err.getMessage());
        } else if (err instanceof NoSuchElementException) {
            message.fail(404, err.getMessage());
        } else {
            message.fail(500, err.getMessage());
        }
    }
}
