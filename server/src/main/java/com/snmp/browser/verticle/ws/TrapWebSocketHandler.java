package com.snmp.browser.verticle.ws;

import com.snmp.browser.bus.EventBusAddresses;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.MessageConsumer;
import io.vertx.core.http.ServerWebSocket;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * WebSocket handler for live SNMP Trap streaming (/ws/traps and /api/v1/ws/traps).
 * Subscribing or closing a socket only attaches/detaches an Event Bus consumer;
 * it never stops the always-on Go LISTEN_TRAPS daemon.
 */
public class TrapWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(TrapWebSocketHandler.class);

    private final Vertx vertx;

    public TrapWebSocketHandler(Vertx vertx) {
        this.vertx = vertx;
    }

    public void handle(ServerWebSocket ws) {
        String path = ws.path();
        if (!"/ws/traps".equals(path) && !"/api/v1/ws/traps".equals(path)) {
            log.warn("Rejected Trap WebSocket connection on unknown path: {}", path);
            ws.reject(404);
            return;
        }

        String wsId = "trap-ws-" + UUID.randomUUID();
        AtomicReference<FilterCriteria> filterRef = new AtomicReference<>(new FilterCriteria(
            extractQueryParam(ws.query(), "severity"),
            extractQueryParam(ws.query(), "sourceIp"),
            extractQueryParam(ws.query(), "trapOid")
        ));

        log.info("Trap WebSocket connected [{}] path={} query={}", wsId, path, ws.query());

        MessageConsumer<JsonObject> consumer = vertx.eventBus().<JsonObject>consumer(
            EventBusAddresses.TRAP_INCOMING_STREAM,
            busMsg -> {
                if (ws.isClosed() || busMsg.body() == null) {
                    return;
                }
                JsonObject trap = busMsg.body();
                if (filterRef.get().matches(trap)) {
                    writeFrame(ws, trap);
                }
            }
        );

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

            String action = msg.getString("action", "PING").toUpperCase(Locale.ROOT);
            switch (action) {
                case "PING" -> writeFrame(ws, new JsonObject()
                    .put("type", "PONG")
                    .put("timestamp", System.currentTimeMillis()));
                case "FILTER" -> {
                    FilterCriteria updated = new FilterCriteria(
                        msg.getString("severity"),
                        msg.getString("sourceIp"),
                        msg.getString("trapOid")
                    );
                    filterRef.set(updated);
                    writeFrame(ws, new JsonObject()
                        .put("type", "FILTER_UPDATED")
                        .put("filters", updated.toJson()));
                }
                default -> writeFrame(ws, new JsonObject()
                    .put("type", "ERROR")
                    .put("message", "Unsupported WebSocket action: " + action));
            }
        });

        ws.closeHandler(v -> {
            consumer.unregister();
            log.info("Trap WebSocket disconnected & unsubscribed [{}]", wsId);
        });
        ws.exceptionHandler(err -> {
            log.warn("Trap WebSocket error on [{}]: {}", wsId, err.getMessage());
            consumer.unregister();
        });

        writeFrame(ws, new JsonObject()
            .put("type", "CONNECTED")
            .put("subscriberId", wsId)
            .put("filters", filterRef.get().toJson())
            .put("message", "Subscribed to live SNMP traps. Optional actions: FILTER, PING"));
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
                String raw = pair.substring(eq + 1);
                return URLDecoder.decode(raw, StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static final class FilterCriteria {
        final String severity;
        final String sourceIp;
        final String trapOidPrefix;

        FilterCriteria(String severity, String sourceIp, String trapOid) {
            this.severity = normalize(severity);
            this.sourceIp = normalize(sourceIp);
            this.trapOidPrefix = normalizeOidPrefix(trapOid);
        }

        boolean matches(JsonObject trap) {
            if (severity != null) {
                String tSev = trap.getString("severity", "");
                if (!severity.equalsIgnoreCase(tSev)) {
                    return false;
                }
            }
            if (sourceIp != null) {
                String tIp = trap.getString("sourceIp", "");
                if (!sourceIp.equals(tIp)) {
                    return false;
                }
            }
            if (trapOidPrefix != null) {
                String tOid = trap.getString("trapOid", "");
                if (tOid.startsWith(".")) {
                    tOid = tOid.substring(1);
                }
                if (!tOid.equals(trapOidPrefix) && !tOid.startsWith(trapOidPrefix + ".")) {
                    return false;
                }
            }
            return true;
        }

        JsonObject toJson() {
            JsonObject obj = new JsonObject();
            if (severity != null) obj.put("severity", severity.toUpperCase(Locale.ROOT));
            if (sourceIp != null) obj.put("sourceIp", sourceIp);
            if (trapOidPrefix != null) obj.put("trapOid", trapOidPrefix);
            return obj;
        }

        private static String normalize(String v) {
            return (v == null || v.isBlank()) ? null : v.trim();
        }

        private static String normalizeOidPrefix(String v) {
            String n = normalize(v);
            if (n == null) return null;
            if (n.startsWith(".")) n = n.substring(1);
            if (n.endsWith(".*")) n = n.substring(0, n.length() - 2);
            return n.isBlank() ? null : n;
        }
    }
}
