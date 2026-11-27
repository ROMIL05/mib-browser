package com.snmp.browser.util;

import com.snmp.browser.bus.EventBusAddresses;
import io.vertx.core.CompositeFuture;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Resolves MIB symbol names (including custom PostgreSQL MIB symbols with optional instance suffix)
 * into numeric OIDs via EventBus before dispatching requests to the Go engine.
 */
public final class MibSymbolResolver {

    private MibSymbolResolver() {}

    public static boolean isNumericOid(String value) {
        if (value == null) return false;
        String clean = value.trim();
        if (clean.startsWith(".")) {
            clean = clean.substring(1);
        }
        if (clean.isEmpty()) return false;
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            if ((c < '0' || c > '9') && c != '.') {
                return false;
            }
        }
        return true;
    }

    public static Future<String> resolveOid(Vertx vertx, String oidOrName) {
        if (oidOrName == null || oidOrName.isBlank()) {
            return Future.succeededFuture(oidOrName);
        }
        String clean = oidOrName.trim();
        if (clean.startsWith(".")) {
            clean = clean.substring(1);
        }
        if (isNumericOid(clean)) {
            return Future.succeededFuture(clean);
        }

        // Split optional numeric suffix (e.g. "customHealth.0" -> prefix "customHealth", suffix ".0")
        String symbol = clean;
        String suffix = "";
        int dot = clean.indexOf('.');
        if (dot > 0) {
            String candidateSuffix = clean.substring(dot + 1);
            if (isNumericOid(candidateSuffix)) {
                symbol = clean.substring(0, dot);
                suffix = "." + candidateSuffix;
            }
        }

        final String original = clean;
        final String effectiveSuffix = suffix;
        Promise<String> promise = Promise.promise();
        vertx.eventBus().<JsonObject>request(
            EventBusAddresses.MIB_RESOLVE_OID,
            new JsonObject().put("query", symbol),
            ar -> {
                if (ar.succeeded() && ar.result().body() != null) {
                    String matched = ar.result().body().getString("matchedOid");
                    if (matched != null && !matched.isBlank()) {
                        promise.complete(matched + effectiveSuffix);
                        return;
                    }
                }
                promise.complete(original);
            }
        );
        return promise.future();
    }

    public static Future<List<String>> resolveOids(Vertx vertx, List<String> oids) {
        if (oids == null || oids.isEmpty()) {
            return Future.succeededFuture(oids);
        }
        List<Future> futures = new ArrayList<>(oids.size());
        for (String oid : oids) {
            futures.add(resolveOid(vertx, oid));
        }
        return CompositeFuture.all(futures).map(cf -> {
            List<String> resolved = new ArrayList<>(oids.size());
            for (int i = 0; i < cf.size(); i++) {
                resolved.add(cf.resultAt(i));
            }
            return resolved;
        });
    }
}
