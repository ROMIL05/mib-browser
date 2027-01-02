package com.snmp.browser.verticle.ws;

import com.snmp.browser.bus.EventBusAddresses;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.MessageConsumer;
import io.vertx.core.http.ServerWebSocket;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PollingWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(PollingWebSocketHandler.class);

    private final Vertx vertx;

    public PollingWebSocketHandler(Vertx vertx) {
        this.vertx = vertx;
    }

    public void handle(ServerWebSocket ws) {
        String path = ws.path();
        if (!"/ws/polling".equals(path) && !"/api/v1/ws/polling".equals(path)) {
            log.warn("Rejected WebSocket connection on unknown path: {}", path);
            ws.reject(404);
            return;
        }

        String wsId = "ws-" + UUID.randomUUID();
        Map<String, MessageConsumer<JsonObject>> topicConsumers = new ConcurrentHashMap<>();
        log.info("WebSocket connected [{}] path={} query={}", wsId, path, ws.query());

        ws.textMessageHandler(msgText -> {
            JsonObject msg;
            try {
                msg = new JsonObject(msgText);
            } catch (Exception e) {
                writeFrame(ws, new JsonObject()
                    .put("type", "ERROR")
                    .put("message", "Invalid WebSocket JSON payload"));
                return;
            }

            String action = msg.getString("action", "SUBSCRIBE").toUpperCase();
            switch (action) {
                case "SUBSCRIBE" -> subscribeClient(ws, wsId, msg, topicConsumers);
                case "UNSUBSCRIBE" -> unsubscribeClient(ws, wsId, msg.getString("sessionId"), topicConsumers);
                case "PING" -> writeFrame(ws, new JsonObject()
                    .put("type", "PONG")
                    .put("timestamp", System.currentTimeMillis()));
                default -> writeFrame(ws, new JsonObject()
                    .put("type", "ERROR")
                    .put("message", "Unsupported WebSocket action: " + action));
            }
        });

        ws.closeHandler(v -> cleanupClient(wsId, topicConsumers));
        ws.exceptionHandler(err -> {
            log.warn("WebSocket error on [{}]: {}", wsId, err.getMessage());
            cleanupClient(wsId, topicConsumers);
        });

        // Auto-subscribe if ?sessionId=... was supplied on the WebSocket URL
        String querySessionId = extractQueryParam(ws.query(), "sessionId");
        if (querySessionId != null && !querySessionId.isBlank()) {
            subscribeClient(ws, wsId, new JsonObject().put("sessionId", querySessionId), topicConsumers);
        } else {
            writeFrame(ws, new JsonObject()
                .put("type", "CONNECTED")
                .put("subscriberId", wsId)
                .put("message", "Send {\"action\":\"SUBSCRIBE\", \"profileId\"|\"target\", \"oids\":[...], \"pollIntervalMs\":10000} (min 5000ms)"));
        }
    }

    private void subscribeClient(
        ServerWebSocket ws,
        String wsId,
        JsonObject subscribeBody,
        Map<String, MessageConsumer<JsonObject>> topicConsumers
    ) {
        JsonObject payload = subscribeBody.copy();
        payload.remove("action");
        payload.put("subscriberId", wsId);

        vertx.eventBus().<JsonObject>request(EventBusAddresses.POLLING_SUBSCRIBE, payload, ar -> {
            if (ar.failed()) {
                writeFrame(ws, new JsonObject()
                    .put("type", "ERROR")
                    .put("message", ar.cause().getMessage()));
                return;
            }

            JsonObject sessionInfo = ar.result().body();
            String sessionId = sessionInfo.getString("sessionId");
            String topic = sessionInfo.getString("topic");

            if (!topicConsumers.containsKey(sessionId) && !ws.isClosed()) {
                MessageConsumer<JsonObject> consumer = vertx.eventBus().<JsonObject>localConsumer(topic, busMsg -> {
                    if (!ws.isClosed() && busMsg.body() != null) {
                        writeFrame(ws, busMsg.body());
                    }
                });
                topicConsumers.put(sessionId, consumer);
            }

            JsonArray history = sessionInfo.getJsonArray("samples", new JsonArray());
            JsonObject ack = sessionInfo.copy();
            ack.remove("samples");
            ack.put("type", "SUBSCRIBED");
            writeFrame(ws, ack);

            if (!history.isEmpty()) {
                writeFrame(ws, new JsonObject()
                    .put("type", "HISTORY")
                    .put("sessionId", sessionId)
                    .put("samples", history));
            }
        });
    }

    private void unsubscribeClient(
        ServerWebSocket ws,
        String wsId,
        String sessionId,
        Map<String, MessageConsumer<JsonObject>> topicConsumers
    ) {
        if (sessionId == null || sessionId.isBlank()) {
            writeFrame(ws, new JsonObject().put("type", "ERROR").put("message", "sessionId is required to unsubscribe"));
            return;
        }
        MessageConsumer<JsonObject> consumer = topicConsumers.remove(sessionId);
        if (consumer != null) {
            consumer.unregister();
        }
        vertx.eventBus().<JsonObject>request(
            EventBusAddresses.POLLING_UNSUBSCRIBE,
            new JsonObject().put("sessionId", sessionId).put("subscriberId", wsId),
            ar -> {
                if (!ws.isClosed()) {
                    writeFrame(ws, new JsonObject()
                        .put("type", "UNSUBSCRIBED")
                        .put("sessionId", sessionId));
                }
            }
        );
    }

    private void cleanupClient(String wsId, Map<String, MessageConsumer<JsonObject>> topicConsumers) {
        for (MessageConsumer<JsonObject> c : topicConsumers.values()) {
            c.unregister();
        }
        topicConsumers.clear();
        vertx.eventBus().request(
            EventBusAddresses.POLLING_UNSUBSCRIBE,
            new JsonObject().put("subscriberId", wsId).put("unsubscribeAll", true),
            ar -> log.info("WebSocket disconnected & cleaned up [{}]", wsId)
        );
    }

    private void writeFrame(ServerWebSocket ws, JsonObject json) {
        if (!ws.isClosed()) {
            ws.writeTextMessage(json.encode());
        }
    }

    private String extractQueryParam(String query, String key) {
        if (query == null || query.isBlank()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) {
                return pair.substring(eq + 1);
            }
        }
        return null;
    }
}
