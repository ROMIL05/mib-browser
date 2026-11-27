package com.snmp.browser.repository.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.snmp.browser.config.DatabaseConfig;
import com.snmp.browser.model.MibEnumValue;
import com.snmp.browser.model.MibModule;
import com.snmp.browser.model.MibNode;
import com.snmp.browser.repository.MibRepository;
import io.vertx.core.Future;
import io.vertx.sqlclient.Pool;
import io.vertx.sqlclient.Row;
import io.vertx.sqlclient.Tuple;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Reactive PostgreSQL implementation of MibRepository using atomic transactions and batch inserts.
 */
public class PostgresMibRepository implements MibRepository {

    private static final Logger log = LoggerFactory.getLogger(PostgresMibRepository.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private final Pool pool;

    private static final String UPSERT_MODULE_SQL = """
        INSERT INTO mib_modules (id, name, file_name, oid, description, organization, node_count, raw_content, uploaded_at)
        VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
        ON CONFLICT (name) DO UPDATE SET
            file_name = EXCLUDED.file_name,
            oid = EXCLUDED.oid,
            description = EXCLUDED.description,
            organization = EXCLUDED.organization,
            node_count = EXCLUDED.node_count,
            raw_content = EXCLUDED.raw_content,
            uploaded_at = EXCLUDED.uploaded_at
        RETURNING id;
        """;

    private static final String INSERT_NODE_SQL = """
        INSERT INTO mib_nodes (oid, parent_oid, arc, name, module_name, kind, access, status, syntax, units, hint, description, enums)
        VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13::jsonb)
        ON CONFLICT (oid) DO UPDATE SET
            parent_oid = EXCLUDED.parent_oid,
            arc = EXCLUDED.arc,
            name = EXCLUDED.name,
            module_name = EXCLUDED.module_name,
            kind = EXCLUDED.kind,
            access = EXCLUDED.access,
            status = EXCLUDED.status,
            syntax = EXCLUDED.syntax,
            units = EXCLUDED.units,
            hint = EXCLUDED.hint,
            description = EXCLUDED.description,
            enums = EXCLUDED.enums;
        """;

    public PostgresMibRepository(Pool pool) {
        this.pool = pool;
    }

    @Override
    public Future<Void> init() {
        return DatabaseConfig.initializeSchema(pool);
    }

    @Override
    public Future<MibModule> saveModuleWithNodes(MibModule module, List<MibNode> nodes, String rawContent) {
        return pool.withTransaction(conn -> {
            Tuple modTuple = Tuple.of(
                module.getId(),
                module.getName(),
                module.getFileName(),
                module.getOid(),
                module.getDescription(),
                module.getOrganization(),
                module.getNodeCount(),
                rawContent,
                module.getUploadedAt().atOffset(ZoneOffset.UTC)
            );

            return conn.preparedQuery(UPSERT_MODULE_SQL).execute(modTuple)
                .compose(rows -> {
                    if (rows.size() > 0) {
                        module.setId(rows.iterator().next().getString("id"));
                    }
                    return conn.preparedQuery("DELETE FROM mib_nodes WHERE module_name = $1")
                        .execute(Tuple.of(module.getName()));
                })
                .compose(deleted -> {
                    if (nodes == null || nodes.isEmpty()) {
                        return Future.succeededFuture();
                    }
                    List<Tuple> batch = new ArrayList<>(nodes.size());
                    for (MibNode n : nodes) {
                        String enumsJson = null;
                        if (n.getEnums() != null && !n.getEnums().isEmpty()) {
                            try {
                                enumsJson = mapper.writeValueAsString(n.getEnums());
                            } catch (Exception ignored) {}
                        }
                        batch.add(Tuple.of(
                            n.getOid(),
                            n.getParentOid(),
                            n.getArc(),
                            n.getName(),
                            n.getModule() != null ? n.getModule() : module.getName(),
                            n.getKind(),
                            n.getAccess(),
                            n.getStatus(),
                            n.getSyntax(),
                            n.getUnits(),
                            n.getHint(),
                            n.getDescription(),
                            enumsJson
                        ));
                    }
                    return conn.preparedQuery(INSERT_NODE_SQL).executeBatch(batch);
                })
                .map(res -> {
                    log.debug("Persisted MIB module '{}' with {} nodes into PostgreSQL", module.getName(),
                        nodes != null ? nodes.size() : 0);
                    return module;
                });
        });
    }

    @Override
    public Future<List<MibModule>> findAllModules() {
        return pool.query("SELECT id, name, file_name, oid, description, organization, node_count, uploaded_at FROM mib_modules ORDER BY name ASC")
            .execute()
            .map(rows -> {
                List<MibModule> list = new ArrayList<>();
                for (Row r : rows) {
                    MibModule m = new MibModule();
                    m.setId(r.getString("id"));
                    m.setName(r.getString("name"));
                    m.setFileName(r.getString("file_name"));
                    m.setOid(r.getString("oid"));
                    m.setDescription(r.getString("description"));
                    m.setOrganization(r.getString("organization"));
                    m.setNodeCount(r.getInteger("node_count"));
                    m.setBuiltIn(false);
                    OffsetDateTime dt = r.getOffsetDateTime("uploaded_at");
                    m.setUploadedAt(dt != null ? dt.toInstant() : Instant.now());
                    list.add(m);
                }
                return list;
            });
    }

    @Override
    public Future<Boolean> deleteModuleById(String id) {
        return pool.withTransaction(conn ->
            conn.preparedQuery("SELECT name FROM mib_modules WHERE id = $1").execute(Tuple.of(id))
                .compose(rows -> {
                    if (rows.size() == 0) {
                        return Future.succeededFuture(false);
                    }
                    String modName = rows.iterator().next().getString("name");
                    return conn.preparedQuery("DELETE FROM mib_nodes WHERE module_name = $1").execute(Tuple.of(modName))
                        .compose(v -> conn.preparedQuery("DELETE FROM mib_modules WHERE id = $1").execute(Tuple.of(id)))
                        .map(delRes -> delRes.rowCount() > 0);
                })
        );
    }

    @Override
    public Future<List<MibNode>> findChildrenByParentOid(String parentOid) {
        String sql = (parentOid == null || parentOid.isBlank())
            ? "SELECT * FROM mib_nodes WHERE parent_oid IS NULL OR parent_oid = '' ORDER BY arc ASC"
            : "SELECT * FROM mib_nodes WHERE parent_oid = $1 ORDER BY arc ASC";

        Future<io.vertx.sqlclient.RowSet<Row>> queryFuture = (parentOid == null || parentOid.isBlank())
            ? pool.query(sql).execute()
            : pool.preparedQuery(sql).execute(Tuple.of(parentOid));

        return queryFuture.map(this::mapRowsToNodes);
    }

    @Override
    public Future<MibNode> findNodeByOid(String oid) {
        return pool.preparedQuery("SELECT * FROM mib_nodes WHERE oid = $1").execute(Tuple.of(oid))
            .map(rows -> rows.size() == 0 ? null : mapRowToNode(rows.iterator().next()));
    }

    @Override
    public Future<MibNode> findNodeByName(String name) {
        return pool.preparedQuery("SELECT * FROM mib_nodes WHERE LOWER(name) = LOWER($1) LIMIT 1").execute(Tuple.of(name))
            .map(rows -> rows.size() == 0 ? null : mapRowToNode(rows.iterator().next()));
    }

    @Override
    public Future<List<MibNode>> searchNodes(String query, int limit) {
        String pattern = "%" + query.trim() + "%";
        return pool.preparedQuery("""
            SELECT * FROM mib_nodes
            WHERE LOWER(name) LIKE LOWER($1) OR oid LIKE $2 OR LOWER(module_name) LIKE LOWER($1)
            ORDER BY name ASC LIMIT $3
            """)
            .execute(Tuple.of(pattern, query.trim() + "%", limit))
            .map(this::mapRowsToNodes);
    }

    @Override
    public Future<Void> close() {
        return pool.close();
    }

    private List<MibNode> mapRowsToNodes(io.vertx.sqlclient.RowSet<Row> rows) {
        List<MibNode> list = new ArrayList<>();
        for (Row row : rows) {
            list.add(mapRowToNode(row));
        }
        return list;
    }

    private MibNode mapRowToNode(Row r) {
        MibNode n = new MibNode();
        n.setOid(r.getString("oid"));
        n.setParentOid(r.getString("parent_oid"));
        n.setArc(r.getLong("arc"));
        n.setName(r.getString("name"));
        n.setModule(r.getString("module_name"));
        n.setKind(r.getString("kind"));
        n.setAccess(r.getString("access"));
        n.setStatus(r.getString("status"));
        n.setSyntax(r.getString("syntax"));
        n.setUnits(r.getString("units"));
        n.setHint(r.getString("hint"));
        n.setDescription(r.getString("description"));

        Object enumsRaw = r.getValue("enums");
        if (enumsRaw != null) {
            try {
                List<MibEnumValue> enums = mapper.readValue(enumsRaw.toString(), new TypeReference<>() {});
                n.setEnums(enums);
            } catch (Exception ignored) {}
        }
        return n;
    }
}
