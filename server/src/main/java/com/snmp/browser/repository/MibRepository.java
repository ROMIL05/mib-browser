package com.snmp.browser.repository;

import com.snmp.browser.model.MibModule;
import com.snmp.browser.model.MibNode;
import io.vertx.core.Future;

import java.util.List;

/**
 * Repository Interface for custom uploaded MIB modules and parsed OID nodes.
 */
public interface MibRepository {

    Future<Void> init();

    Future<MibModule> saveModuleWithNodes(MibModule module, List<MibNode> nodes, String rawContent);

    Future<List<MibModule>> findAllModules();

    Future<Boolean> deleteModuleById(String id);

    Future<List<MibNode>> findChildrenByParentOid(String parentOid);

    Future<MibNode> findNodeByOid(String oid);

    Future<MibNode> findNodeByName(String name);

    Future<List<MibNode>> searchNodes(String query, int limit);

    Future<Void> close();
}
