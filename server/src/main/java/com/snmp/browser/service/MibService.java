package com.snmp.browser.service;

import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;

/**
 * Enterprise Service Interface for MIB File Management (Upload, Parse, Delete)
 * and MIB Explorer / OID Browser (Tree, Lookup, Search).
 */
public interface MibService {

    Future<JsonObject> uploadAndParseMib(String fileName, String rawContent);

    Future<JsonObject> listModules();

    Future<Boolean> deleteModule(String id);

    Future<JsonObject> getTreeNodes(String parentOid);

    Future<JsonObject> lookupOidOrName(String query);

    Future<JsonObject> searchMib(String query, int limit);
}
