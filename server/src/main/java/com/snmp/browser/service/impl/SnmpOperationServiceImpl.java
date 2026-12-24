package com.snmp.browser.service.impl;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.DeviceProfile;
import com.snmp.browser.model.RequestEnvelope;
import com.snmp.browser.model.RequestParams;
import com.snmp.browser.model.SnmpQueryRequest;
import com.snmp.browser.model.SnmpTableRequest;
import com.snmp.browser.model.SnmpTarget;
import com.snmp.browser.service.SnmpOperationService;
import com.snmp.browser.util.MibSymbolResolver;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.eventbus.ReplyException;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

public class SnmpOperationServiceImpl implements SnmpOperationService {

    private static final Logger log = LoggerFactory.getLogger(SnmpOperationServiceImpl.class);

    private final Vertx vertx;

    public SnmpOperationServiceImpl(Vertx vertx) {
        this.vertx = vertx;
    }

    @Override
    public Future<JsonObject> executeOperation(String action, SnmpQueryRequest request) {
        if (request == null) {
            return Future.failedFuture(new IllegalArgumentException("Request payload cannot be null"));
        }

        String validationError = validateOperationParams(action, request);
        if (validationError != null) {
            return Future.failedFuture(new IllegalArgumentException(validationError));
        }

        return resolveExecutionContext(request.getProfileId(), request.getTarget(), request.getTimeoutMs(), request.getRetries())
            .compose(ctx -> {
                RequestParams params = new RequestParams(
                    request.getOids(),
                    request.getNonRepeaters(),
                    request.getMaxRepetitions(),
                    request.getSetVariables(),
                    null, null, null, null
                );

                RequestEnvelope envelope = new RequestEnvelope(
                    "snmp-" + UUID.randomUUID(),
                    action,
                    ctx.timeoutMs,
                    ctx.retries,
                    ctx.target,
                    params
                );
                log.info("Executing {} target={}:{} oids={}", action,
                    ctx.target.getHost(), ctx.target.getPort(),
                    request.getOids() != null ? request.getOids().size() : 0);
                return sendToGoEngine(envelope);
            });
    }

    @Override
    public Future<JsonObject> executeTable(SnmpTableRequest request) {
        if (request == null) {
            return Future.failedFuture(new IllegalArgumentException("Request payload cannot be null"));
        }
        String targetErr = validateTargetRef(request.getProfileId(), request.getTarget());
        if (targetErr != null) {
            return Future.failedFuture(new IllegalArgumentException(targetErr));
        }
        if (request.getTableOid() == null || request.getTableOid().isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("Field 'tableOid' is required for SNMP_TABLE"));
        }

        Future<String> resolvedTableOid = MibSymbolResolver.resolveOid(vertx, request.getTableOid().trim());
        Future<ResolvedContext> ctxFuture = resolveExecutionContext(
            request.getProfileId(), request.getTarget(), request.getTimeoutMs(), request.getRetries()
        );

        return resolvedTableOid.compose(effectiveOid ->
            ctxFuture.compose(ctx -> {
                RequestParams params = new RequestParams();
                params.setOids(List.of(effectiveOid));
                RequestEnvelope envelope = new RequestEnvelope(
                    "tbl-" + UUID.randomUUID(),
                    "SNMP_TABLE",
                    ctx.timeoutMs,
                    ctx.retries,
                    ctx.target,
                    params
                );
                log.info("Executing SNMP_TABLE target={}:{} tableOid={}",
                    ctx.target.getHost(), ctx.target.getPort(), effectiveOid);
                return sendToGoEngine(envelope).map(goResp -> {
                    if ("SUCCESS".equalsIgnoreCase(goResp.getString("status"))) {
                        JsonObject data = goResp.getJsonObject("data");
                        if (data != null) {
                            applyTableTransforms(data, request);
                            log.info("SNMP_TABLE tableOid={} totalRows={} filteredRows={} returnedRows={}",
                                effectiveOid, data.getInteger("totalRows"),
                                data.getInteger("filteredRows"), data.getInteger("rowCount"));
                        }
                    }
                    return goResp;
                });
            })
        );
    }

    private void applyTableTransforms(JsonObject data, SnmpTableRequest req) {
        JsonArray rawRows = data.getJsonArray("rows");
        if (rawRows == null) {
            data.put("rows", new JsonArray());
            data.put("totalRows", 0);
            data.put("filteredRows", 0);
            data.put("rowCount", 0);
            return;
        }

        int totalRows = rawRows.size();
        List<JsonObject> rows = new ArrayList<>(totalRows);
        for (int i = 0; i < rawRows.size(); i++) {
            JsonObject row = rawRows.getJsonObject(i);
            if (matchesFilters(row, req.getFilters()) && matchesSearch(row, req.getSearch())) {
                rows.add(row);
            }
        }

        int filteredCount = rows.size();
        if (req.getSortBy() != null && !req.getSortBy().isBlank()) {
            boolean desc = "desc".equalsIgnoreCase(req.getSortOrder());
            String sortCol = req.getSortBy().trim();
            rows.sort((a, b) -> {
                int cmp = compareRowValues(a, b, sortCol);
                return desc ? -cmp : cmp;
            });
        }

        int offset = req.getOffset() != null && req.getOffset() > 0 ? req.getOffset() : 0;
        int limit = req.getLimit() != null && req.getLimit() > 0 ? req.getLimit() : rows.size();
        int from = Math.min(offset, rows.size());
        int to = Math.min(from + limit, rows.size());

        JsonArray outRows = new JsonArray();
        for (int i = from; i < to; i++) {
            outRows.add(rows.get(i));
        }

        data.put("rows", outRows);
        data.put("totalRows", totalRows);
        data.put("filteredRows", filteredCount);
        data.put("rowCount", outRows.size());
    }

    private boolean matchesFilters(JsonObject row, Map<String, String> filters) {
        if (filters == null || filters.isEmpty()) {
            return true;
        }
        JsonObject cells = row.getJsonObject("cells", new JsonObject());
        for (Map.Entry<String, String> entry : filters.entrySet()) {
            String expected = entry.getValue();
            if (expected == null || expected.isBlank()) {
                continue;
            }
            String needle = expected.trim().toLowerCase(Locale.ROOT);
            String col = entry.getKey();

            String actual = "index".equalsIgnoreCase(col)
                ? row.getString("index", "")
                : extractCellText(cells.getJsonObject(col));

            if (!actual.toLowerCase(Locale.ROOT).contains(needle)) {
                return false;
            }
        }
        return true;
    }

    private boolean matchesSearch(JsonObject row, String search) {
        if (search == null || search.isBlank()) {
            return true;
        }
        String needle = search.trim().toLowerCase(Locale.ROOT);
        if (row.getString("index", "").toLowerCase(Locale.ROOT).contains(needle)) {
            return true;
        }
        JsonObject cells = row.getJsonObject("cells", new JsonObject());
        for (String key : cells.fieldNames()) {
            if (extractCellText(cells.getJsonObject(key)).toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private String extractCellText(JsonObject cell) {
        if (cell == null) {
            return "";
        }
        String formatted = cell.getString("formattedValue");
        if (formatted != null && !formatted.isBlank()) {
            return formatted;
        }
        Object val = cell.getValue("value");
        return val != null ? String.valueOf(val) : "";
    }

    private int compareRowValues(JsonObject rowA, JsonObject rowB, String sortCol) {
        String va = "index".equalsIgnoreCase(sortCol)
            ? rowA.getString("index", "")
            : extractCellSortValue(rowA.getJsonObject("cells", new JsonObject()).getJsonObject(sortCol));
        String vb = "index".equalsIgnoreCase(sortCol)
            ? rowB.getString("index", "")
            : extractCellSortValue(rowB.getJsonObject("cells", new JsonObject()).getJsonObject(sortCol));

        if ("index".equalsIgnoreCase(sortCol)) {
            return compareOidLikeStrings(va, vb);
        }
        try {
            return new BigDecimal(va).compareTo(new BigDecimal(vb));
        } catch (NumberFormatException ignored) {
            return va.compareToIgnoreCase(vb);
        }
    }

    private String extractCellSortValue(JsonObject cell) {
        if (cell == null) {
            return "";
        }
        Object raw = cell.getValue("value");
        if (raw != null) {
            return String.valueOf(raw);
        }
        String fmt = cell.getString("formattedValue");
        return fmt != null ? fmt : "";
    }

    private int compareOidLikeStrings(String a, String b) {
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.min(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            try {
                int cmp = Long.compare(Long.parseLong(pa[i]), Long.parseLong(pb[i]));
                if (cmp != 0) return cmp;
            } catch (NumberFormatException e) {
                int cmp = pa[i].compareToIgnoreCase(pb[i]);
                if (cmp != 0) return cmp;
            }
        }
        return Integer.compare(pa.length, pb.length);
    }

    private Future<JsonObject> sendToGoEngine(RequestEnvelope envelope) {
        Promise<JsonObject> promise = Promise.promise();
        vertx.eventBus().<JsonObject>request(
            EventBusAddresses.PROCESS_EXECUTE,
            JsonObject.mapFrom(envelope),
            ar -> {
                if (ar.succeeded()) {
                    promise.complete(ar.result().body());
                } else {
                    promise.fail(ar.cause());
                }
            }
        );
        return promise.future();
    }

    private String validateTargetRef(String profileId, SnmpTarget target) {
        boolean hasProfileId = profileId != null && !profileId.isBlank();
        boolean hasTargetHost = target != null && target.getHost() != null && !target.getHost().isBlank();
        if (!hasProfileId && !hasTargetHost) {
            return "Either 'profileId' or 'target.host' must be provided";
        }
        return null;
    }

    private String validateOperationParams(String action, SnmpQueryRequest request) {
        String targetErr = validateTargetRef(request.getProfileId(), request.getTarget());
        if (targetErr != null) {
            return targetErr;
        }

        return switch (action) {
            case "SNMP_GET", "SNMP_GETNEXT", "SNMP_GETBULK", "SNMP_WALK" -> {
                if (request.getOids() == null || request.getOids().isEmpty()) {
                    yield "At least one OID in 'oids' is required for " + action;
                }
                yield null;
            }
            case "SNMP_SET" -> {
                if (request.getSetVariables() == null || request.getSetVariables().isEmpty()) {
                    yield "At least one variable in 'setVariables' is required for SNMP_SET";
                }
                yield null;
            }
            case "SNMP_PING" -> null;
            default -> "Unsupported SNMP action: " + action;
        };
    }

    private Future<ResolvedContext> resolveExecutionContext(
        String profileId, SnmpTarget target, Integer reqTimeoutMs, Integer reqRetries
    ) {
        if (profileId != null && !profileId.isBlank()) {
            Promise<ResolvedContext> promise = Promise.promise();
            JsonObject lookup = new JsonObject().put("id", profileId).put("unmasked", true);

            vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_GET, lookup, ar -> {
                if (ar.succeeded()) {
                    DeviceProfile profile = ar.result().body().mapTo(DeviceProfile.class);
                    int timeout = reqTimeoutMs != null && reqTimeoutMs > 0 ? reqTimeoutMs : profile.getTimeoutMs();
                    int retries = reqRetries != null && reqRetries >= 0 ? reqRetries : profile.getRetries();
                    promise.complete(new ResolvedContext(profile.toSnmpTarget(), timeout, retries));
                } else {
                    Throwable cause = ar.cause();
                    if (cause instanceof ReplyException replyEx && replyEx.failureCode() == 404) {
                        promise.fail(new NoSuchElementException(replyEx.getMessage()));
                    } else {
                        promise.fail(cause);
                    }
                }
            });
            return promise.future();
        }

        int timeout = reqTimeoutMs != null && reqTimeoutMs > 0 ? reqTimeoutMs : 3000;
        int retries = reqRetries != null && reqRetries >= 0 ? reqRetries : 1;
        return Future.succeededFuture(new ResolvedContext(target, timeout, retries));
    }

    private static final class ResolvedContext {
        final SnmpTarget target;
        final int timeoutMs;
        final int retries;

        ResolvedContext(SnmpTarget target, int timeoutMs, int retries) {
            this.target = target;
            this.timeoutMs = timeoutMs;
            this.retries = retries;
        }
    }
}
