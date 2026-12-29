package com.snmp.browser.service.impl;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.MibModule;
import com.snmp.browser.model.MibNode;
import com.snmp.browser.model.RequestEnvelope;
import com.snmp.browser.model.RequestParams;
import com.snmp.browser.repository.MibRepository;
import com.snmp.browser.service.MibService;
import io.vertx.core.CompositeFuture;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

public class MibServiceImpl implements MibService {

    private static final Logger log = LoggerFactory.getLogger(MibServiceImpl.class);

    private final Vertx vertx;
    private final MibRepository repository;

    public MibServiceImpl(Vertx vertx, MibRepository repository) {
        this.vertx = vertx;
        this.repository = repository;
    }

    @Override
    public Future<JsonObject> uploadAndParseMib(String fileName, String rawContent) {
        if (fileName == null || fileName.isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("fileName is required"));
        }
        if (rawContent == null || rawContent.isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("MIB file content cannot be empty"));
        }

        Path tempPath;
        try {
            tempPath = Files.createTempFile("mib-upload-", ".mib");
        } catch (Exception e) {
            return Future.failedFuture(e);
        }

        return vertx.fileSystem().writeFile(tempPath.toString(), Buffer.buffer(rawContent))
            .compose(v -> {
                log.info("Parsing uploaded MIB file='{}' ({} bytes)", fileName, rawContent.length());
                RequestParams params = new RequestParams();
                params.setMibFilePath(tempPath.toString());
                return requestGoEngine("PARSE_MIB", params, 10000);
            })
            .eventually(ar -> vertx.fileSystem().delete(tempPath.toString()))
            .compose(goResp -> {
                if (!"SUCCESS".equalsIgnoreCase(goResp.getString("status"))) {
                    JsonObject err = goResp.getJsonObject("error", new JsonObject());
                    String msg = err.getString("message", "MIB parsing failed");
                    String details = err.getString("details", "");
                    return Future.failedFuture(new IllegalArgumentException(
                        details.isBlank() ? msg : msg + ": " + details));
                }

                JsonObject data = goResp.getJsonObject("data", new JsonObject());
                MibModule module = new MibModule();
                module.setName(data.getString("moduleName"));
                module.setFileName(fileName);
                module.setOid(data.getString("oid"));
                module.setDescription(data.getString("description"));
                module.setOrganization(data.getString("organization"));
                module.setNodeCount(data.getInteger("nodeCount", 0));
                module.setBuiltIn(false);

                JsonArray nodesArr = data.getJsonArray("nodes", new JsonArray());
                List<MibNode> nodes = new ArrayList<>(nodesArr.size());
                for (int i = 0; i < nodesArr.size(); i++) {
                    nodes.add(nodesArr.getJsonObject(i).mapTo(MibNode.class));
                }

                return repository.saveModuleWithNodes(module, nodes, rawContent)
                    .map(saved -> {
                        log.info("Saved custom MIB module '{}' (id={}, nodes={})",
                            saved.getName(), saved.getId(), saved.getNodeCount());
                        return new JsonObject()
                            .put("module", JsonObject.mapFrom(saved))
                            .put("diagnostics", data.getJsonArray("diagnostics", new JsonArray()));
                    });
            });
    }

    @Override
    public Future<JsonObject> listModules() {
        Future<JsonObject> builtInFuture = requestGoEngine("MIB_LIST_MODULES", null, 5000);
        Future<List<MibModule>> customFuture = repository.findAllModules();

        return CompositeFuture.all(builtInFuture, customFuture)
            .map(cf -> {
                JsonObject builtInResp = cf.resultAt(0);
                List<MibModule> customList = cf.resultAt(1);

                JsonArray combined = new JsonArray();
                if ("SUCCESS".equalsIgnoreCase(builtInResp.getString("status"))) {
                    JsonArray builtInArr = builtInResp.getJsonObject("data", new JsonObject())
                        .getJsonArray("modules");
                    if (builtInArr != null) {
                        combined.addAll(builtInArr);
                    }
                }
                for (MibModule custom : customList) {
                    combined.add(JsonObject.mapFrom(custom));
                }
                return new JsonObject()
                    .put("modules", combined)
                    .put("count", combined.size());
            });
    }

    @Override
    public Future<Boolean> deleteModule(Long id) {
        if (id == null || id <= 0) {
            return Future.failedFuture(new IllegalArgumentException("Module id must be a valid positive integer"));
        }
        return repository.deleteModuleById(id)
            .map(deleted -> {
                log.info("Delete custom MIB module id={} deleted={}", id, deleted);
                return deleted;
            });
    }

    @Override
    public Future<JsonObject> getTreeNodes(String parentOid) {
        String cleanParent = parentOid == null ? "" : parentOid.trim().replaceFirst("^\\.", "");

        RequestParams params = new RequestParams();
        params.setParentOid(cleanParent);

        Future<JsonObject> builtInFuture = requestGoEngine("MIB_TREE", params, 5000);
        Future<List<MibNode>> customFuture = repository.findChildrenByParentOid(cleanParent);

        return CompositeFuture.all(builtInFuture, customFuture)
            .map(cf -> {
                JsonObject builtInResp = cf.resultAt(0);
                List<MibNode> customNodes = cf.resultAt(1);

                Map<String, MibNode> merged = new LinkedHashMap<>();
                if ("SUCCESS".equalsIgnoreCase(builtInResp.getString("status"))) {
                    JsonArray builtInArr = builtInResp.getJsonObject("data", new JsonObject())
                        .getJsonArray("nodes");
                    if (builtInArr != null) {
                        for (int i = 0; i < builtInArr.size(); i++) {
                            MibNode n = builtInArr.getJsonObject(i).mapTo(MibNode.class);
                            merged.put(n.getOid(), n);
                        }
                    }
                }
                for (MibNode custom : customNodes) {
                    merged.put(custom.getOid(), custom);
                }

                // Hide RFC null-identifier arc "0" (and its child "0.0" zeroDotZero) from root tree browsing;
                // it remains available via MIB_LOOKUP for RFC decoding.
                if (cleanParent.isEmpty()) {
                    merged.remove("0");
                }

                List<MibNode> sorted = new ArrayList<>(merged.values());
                sorted.sort(Comparator.comparingLong(MibNode::getArc));

                JsonArray arr = new JsonArray();
                for (MibNode n : sorted) {
                    arr.add(JsonObject.mapFrom(n));
                }
                return new JsonObject()
                    .put("parentOid", cleanParent)
                    .put("nodes", arr)
                    .put("count", arr.size());
            });
    }

    @Override
    public Future<JsonObject> lookupOidOrName(String query) {
        if (query == null || query.isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("OID or symbol query is required"));
        }
        String trimmed = query.trim().replaceFirst("^\\.", "");
        boolean numeric = trimmed.chars().allMatch(c -> (c >= '0' && c <= '9') || c == '.');

        Future<MibNode> customLookup = numeric
            ? lookupCustomByPrefix(trimmed)
            : repository.findNodeByName(trimmed);

        return customLookup.compose(customNode -> {
            if (customNode != null) {
                String suffix = "";
                String fullName = customNode.getName();
                if (numeric && trimmed.length() > customNode.getOid().length()) {
                    suffix = trimmed.substring(customNode.getOid().length() + 1);
                    fullName = customNode.getName() + "." + suffix;
                }
                JsonObject res = new JsonObject()
                    .put("requestedOid", trimmed)
                    .put("matchedOid", customNode.getOid())
                    .put("fullName", fullName)
                    .put("node", JsonObject.mapFrom(customNode));
                if (!suffix.isBlank()) {
                    res.put("suffix", suffix);
                }
                return Future.succeededFuture(res);
            }

            RequestParams params = new RequestParams();
            params.setQuery(trimmed);
            return requestGoEngine("MIB_LOOKUP", params, 5000).compose(goResp -> {
                if (!"SUCCESS".equalsIgnoreCase(goResp.getString("status"))) {
                    JsonObject err = goResp.getJsonObject("error", new JsonObject());
                    String code = err.getString("code", "");
                    if ("NO_SUCH_NAME".equals(code)) {
                        return Future.failedFuture(new NoSuchElementException(err.getString("message", "OID not found")));
                    }
                    return Future.failedFuture(new IllegalStateException(err.getString("message", "Lookup failed")));
                }
                return Future.succeededFuture(goResp.getJsonObject("data"));
            });
        });
    }

    @Override
    public Future<JsonObject> searchMib(String query, int limit) {
        if (query == null || query.isBlank()) {
            return Future.failedFuture(new IllegalArgumentException("Search query 'q' is required"));
        }
        int effectiveLimit = (limit <= 0 || limit > 200) ? 50 : limit;

        RequestParams params = new RequestParams();
        params.setQuery(query.trim());
        params.setLimit(effectiveLimit);

        Future<JsonObject> builtInFuture = requestGoEngine("MIB_SEARCH", params, 5000);
        Future<List<MibNode>> customFuture = repository.searchNodes(query.trim(), effectiveLimit);

        return CompositeFuture.all(builtInFuture, customFuture)
            .map(cf -> {
                JsonObject builtInResp = cf.resultAt(0);
                List<MibNode> customNodes = cf.resultAt(1);

                Map<String, MibNode> merged = new LinkedHashMap<>();
                for (MibNode custom : customNodes) {
                    merged.put(custom.getOid(), custom);
                }
                if ("SUCCESS".equalsIgnoreCase(builtInResp.getString("status"))) {
                    JsonArray builtInArr = builtInResp.getJsonObject("data", new JsonObject())
                        .getJsonArray("nodes");
                    if (builtInArr != null) {
                        for (int i = 0; i < builtInArr.size(); i++) {
                            MibNode n = builtInArr.getJsonObject(i).mapTo(MibNode.class);
                            merged.putIfAbsent(n.getOid(), n);
                        }
                    }
                }

                JsonArray arr = new JsonArray();
                int count = 0;
                for (MibNode n : merged.values()) {
                    if (count >= effectiveLimit) break;
                    arr.add(JsonObject.mapFrom(n));
                    count++;
                }
                return new JsonObject()
                    .put("query", query.trim())
                    .put("nodes", arr)
                    .put("count", arr.size());
            });
    }

    private Future<MibNode> lookupCustomByPrefix(String oid) {
        return repository.findNodeByOid(oid).compose(exact -> {
            if (exact != null) {
                return Future.succeededFuture(exact);
            }
            int lastDot = oid.lastIndexOf('.');
            if (lastDot <= 0) {
                return Future.succeededFuture(null);
            }
            return lookupCustomByPrefix(oid.substring(0, lastDot));
        });
    }

    private Future<JsonObject> requestGoEngine(String action, RequestParams params, int timeoutMs) {
        RequestEnvelope env = new RequestEnvelope(
            "mib-" + UUID.randomUUID(),
            action,
            timeoutMs,
            0,
            null,
            params
        );
        Promise<JsonObject> promise = Promise.promise();
        vertx.eventBus().<JsonObject>request(EventBusAddresses.PROCESS_EXECUTE, JsonObject.mapFrom(env), ar -> {
            if (ar.succeeded()) {
                promise.complete(ar.result().body());
            } else {
                promise.fail(ar.cause());
            }
        });
        return promise.future();
    }
}
