package com.snmp.browser.testutil;

import com.snmp.browser.model.MibModule;
import com.snmp.browser.model.MibNode;
import com.snmp.browser.repository.MibRepository;
import io.vertx.core.Future;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory Mock MibRepository strictly for unit and integration tests.
 */
public class MockMibRepository implements MibRepository {

    private final AtomicLong seq = new AtomicLong(1L);
    private final Map<Long, MibModule> modules = new ConcurrentHashMap<>();
    private final Map<String, MibNode> nodes = new ConcurrentHashMap<>();

    @Override
    public Future<Void> init() {
        return Future.succeededFuture();
    }

    @Override
    public Future<MibModule> saveModuleWithNodes(MibModule module, List<MibNode> parsedNodes, String rawContent) {
        modules.values().removeIf(m -> m.getName().equals(module.getName()));
        nodes.values().removeIf(n -> module.getName().equals(n.getModule()));

        if (module.getId() == null) {
            module.setId(seq.getAndIncrement());
        }
        modules.put(module.getId(), module);
        if (parsedNodes != null) {
            for (MibNode n : parsedNodes) {
                nodes.put(n.getOid(), n);
            }
        }
        return Future.succeededFuture(module);
    }

    @Override
    public Future<List<MibModule>> findAllModules() {
        return Future.succeededFuture(new ArrayList<>(modules.values()));
    }

    @Override
    public Future<Boolean> deleteModuleById(Long id) {
        MibModule removed = modules.remove(id);
        if (removed == null) {
            return Future.succeededFuture(false);
        }
        nodes.values().removeIf(n -> removed.getName().equals(n.getModule()));
        return Future.succeededFuture(true);
    }

    @Override
    public Future<List<MibNode>> findChildrenByParentOid(String parentOid) {
        List<MibNode> out = new ArrayList<>();
        String p = parentOid == null ? "" : parentOid;
        for (MibNode n : nodes.values()) {
            String np = n.getParentOid() == null ? "" : n.getParentOid();
            if (p.equals(np)) {
                out.add(n);
            }
        }
        out.sort(Comparator.comparingLong(MibNode::getArc));
        return Future.succeededFuture(out);
    }

    @Override
    public Future<MibNode> findNodeByOid(String oid) {
        return Future.succeededFuture(nodes.get(oid));
    }

    @Override
    public Future<MibNode> findNodeByName(String name) {
        for (MibNode n : nodes.values()) {
            if (n.getName() != null && n.getName().equalsIgnoreCase(name)) {
                return Future.succeededFuture(n);
            }
        }
        return Future.succeededFuture(null);
    }

    @Override
    public Future<List<MibNode>> searchNodes(String query, int limit) {
        String q = query.toLowerCase();
        List<MibNode> out = new ArrayList<>();
        for (MibNode n : nodes.values()) {
            if ((n.getName() != null && n.getName().toLowerCase().contains(q))
                || (n.getOid() != null && n.getOid().startsWith(q))
                || (n.getModule() != null && n.getModule().toLowerCase().contains(q))) {
                out.add(n);
                if (out.size() >= limit) break;
            }
        }
        return Future.succeededFuture(out);
    }

    @Override
    public Future<Void> close() {
        modules.clear();
        nodes.clear();
        return Future.succeededFuture();
    }
}
