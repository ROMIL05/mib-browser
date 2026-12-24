package com.snmp.browser.verticle.polling;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.PollingRequest;
import com.snmp.browser.service.impl.PollingServiceImpl;
import io.vertx.core.AbstractVerticle;
import io.vertx.core.Promise;
import io.vertx.core.eventbus.Message;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.NoSuchElementException;

/**
 * Vert.x Event Bus Adapter Verticle for live SNMP polling and time-series graphing sessions.
 */
public class PollingVerticle extends AbstractVerticle {

    private static final Logger log = LoggerFactory.getLogger(PollingVerticle.class);

    private PollingServiceImpl pollingService;
    private JsonObject pollingConfigOverride;

    public PollingVerticle() {}

    public PollingVerticle(JsonObject pollingConfigOverride) {
        this.pollingConfigOverride = pollingConfigOverride;
    }

    @Override
    public void start(Promise<Void> startPromise) {
        JsonObject pollingConfig = pollingConfigOverride != null
            ? pollingConfigOverride
            : config().getJsonObject("polling", new JsonObject());
        this.pollingService = new PollingServiceImpl(vertx, pollingConfig);

        vertx.eventBus().<JsonObject>consumer(EventBusAddresses.POLLING_SUBSCRIBE, this::handleSubscribe);
        vertx.eventBus().<JsonObject>consumer(EventBusAddresses.POLLING_UNSUBSCRIBE, this::handleUnsubscribe);
        vertx.eventBus().<JsonObject>consumer(EventBusAddresses.POLLING_LIST, this::handleList);
        vertx.eventBus().<JsonObject>consumer(EventBusAddresses.POLLING_SAMPLES, this::handleSamples);

        log.info("✓ PollingVerticle successfully started");
        startPromise.complete();
    }

    @Override
    public void stop(Promise<Void> stopPromise) {
        if (pollingService != null) {
            pollingService.stopAll().onComplete(ar -> stopPromise.complete());
        } else {
            stopPromise.complete();
        }
    }

    private void handleSubscribe(Message<JsonObject> message) {
        JsonObject body = message.body();
        if (body == null) {
            message.fail(400, "Polling subscribe payload cannot be null");
            return;
        }
        PollingRequest request;
        try {
            request = body.mapTo(PollingRequest.class);
        } catch (Exception e) {
            message.fail(400, "Malformed polling subscribe payload: " + e.getMessage());
            return;
        }

        pollingService.subscribe(request)
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleUnsubscribe(Message<JsonObject> message) {
        JsonObject body = message.body() != null ? message.body() : new JsonObject();
        String subscriberId = body.getString("subscriberId");
        boolean all = body.getBoolean("unsubscribeAll", false);

        if (all) {
            pollingService.unsubscribeAllForSubscriber(subscriberId)
                .onSuccess(message::reply)
                .onFailure(err -> failWithCode(message, err));
            return;
        }

        String sessionId = body.getString("sessionId");
        pollingService.unsubscribe(sessionId, subscriberId)
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleList(Message<JsonObject> message) {
        pollingService.listSessions()
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleSamples(Message<JsonObject> message) {
        String sessionId = message.body() != null ? message.body().getString("sessionId") : null;
        pollingService.getSessionSamples(sessionId)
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
