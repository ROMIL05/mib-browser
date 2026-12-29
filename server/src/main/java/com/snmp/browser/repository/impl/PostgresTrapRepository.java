package com.snmp.browser.repository.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.snmp.browser.config.DatabaseConfig;
import com.snmp.browser.model.ReceivedTrap;
import com.snmp.browser.model.TrapForwardTarget;
import com.snmp.browser.model.TrapProfile;
import com.snmp.browser.repository.TrapRepository;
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
import java.util.Map;

public class PostgresTrapRepository implements TrapRepository {

    private static final Logger log = LoggerFactory.getLogger(PostgresTrapRepository.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private final Pool pool;

    private static final String INSERT_PROFILE_SQL = """
        INSERT INTO trap_profiles (name, trap_oid, severity, description, enabled, forward_target_ids, created_at, updated_at)
        VALUES ($1, $2, $3, $4, $5, $6::jsonb, $7, $8)
        RETURNING id;
        """;

    private static final String UPDATE_PROFILE_SQL = """
        UPDATE trap_profiles SET
            name = $2,
            trap_oid = $3,
            severity = $4,
            description = $5,
            enabled = $6,
            forward_target_ids = $7::jsonb,
            updated_at = $8
        WHERE id = $1
        RETURNING id;
        """;

    private static final String INSERT_TARGET_SQL = """
        INSERT INTO trap_forward_targets (name, type, endpoint, enabled, headers, created_at, updated_at)
        VALUES ($1, $2, $3, $4, $5::jsonb, $6, $7)
        RETURNING id;
        """;

    private static final String UPDATE_TARGET_SQL = """
        UPDATE trap_forward_targets SET
            name = $2,
            type = $3,
            endpoint = $4,
            enabled = $5,
            headers = $6::jsonb,
            updated_at = $7
        WHERE id = $1
        RETURNING id;
        """;

    private static final String INSERT_TRAP_SQL = """
        INSERT INTO received_traps (
            received_at, source_ip, device_id, device_name, version, is_inform,
            enterprise, generic_trap, specific_trap, trap_oid, trap_name, severity,
            matched_profile_id, matched_profile_name, variables, forwarded_count
        ) VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15::jsonb, $16)
        RETURNING id;
        """;

    public PostgresTrapRepository(Pool pool) {
        this.pool = pool;
    }

    @Override
    public Future<Void> init() {
        return DatabaseConfig.initializeSchema(pool);
    }

    @Override
    public Future<TrapProfile> saveProfile(TrapProfile p) {
        String fwdJson = toJsonOrNull(p.getForwardTargetIds());
        OffsetDateTime now = Instant.now().atOffset(ZoneOffset.UTC);
        if (p.getId() == null) {
            Tuple args = Tuple.of(
                p.getName(), p.getTrapOid(), p.getSeverity(),
                p.getDescription(), p.isEnabled(), fwdJson,
                p.getCreatedAt().atOffset(ZoneOffset.UTC), now
            );
            return pool.preparedQuery(INSERT_PROFILE_SQL).execute(args)
                .map(rows -> {
                    if (rows.size() > 0) {
                        p.setId(rows.iterator().next().getLong("id"));
                    }
                    log.debug("Inserted trap profile id={} trapOid={}", p.getId(), p.getTrapOid());
                    return p;
                });
        }
        Tuple args = Tuple.of(
            p.getId(), p.getName(), p.getTrapOid(), p.getSeverity(),
            p.getDescription(), p.isEnabled(), fwdJson, now
        );
        return pool.preparedQuery(UPDATE_PROFILE_SQL).execute(args)
            .map(rows -> {
                log.debug("Updated trap profile id={} trapOid={}", p.getId(), p.getTrapOid());
                return p;
            });
    }

    @Override
    public Future<List<TrapProfile>> findAllProfiles() {
        return pool.query("SELECT * FROM trap_profiles ORDER BY name ASC").execute()
            .map(rows -> {
                List<TrapProfile> list = new ArrayList<>();
                for (Row r : rows) {
                    TrapProfile p = new TrapProfile();
                    p.setId(r.getLong("id"));
                    p.setName(r.getString("name"));
                    p.setTrapOid(r.getString("trap_oid"));
                    p.setSeverity(r.getString("severity"));
                    p.setDescription(r.getString("description"));
                    p.setEnabled(Boolean.TRUE.equals(r.getBoolean("enabled")));
                    Object fwd = r.getValue("forward_target_ids");
                    if (fwd != null) {
                        try {
                            p.setForwardTargetIds(mapper.readValue(fwd.toString(), new TypeReference<List<Long>>() {}));
                        } catch (Exception ignored) {}
                    }
                    p.setCreatedAt(toInstant(r.getOffsetDateTime("created_at")));
                    p.setUpdatedAt(toInstant(r.getOffsetDateTime("updated_at")));
                    list.add(p);
                }
                return list;
            });
    }

    @Override
    public Future<Boolean> deleteProfile(Long id) {
        return pool.preparedQuery("DELETE FROM trap_profiles WHERE id = $1").execute(Tuple.of(id))
            .map(rows -> rows.rowCount() > 0);
    }

    @Override
    public Future<TrapForwardTarget> saveForwardTarget(TrapForwardTarget t) {
        String headersJson = toJsonOrNull(t.getHeaders());
        OffsetDateTime now = Instant.now().atOffset(ZoneOffset.UTC);
        if (t.getId() == null) {
            Tuple args = Tuple.of(
                t.getName(), t.getType(), t.getEndpoint(),
                t.isEnabled(), headersJson,
                t.getCreatedAt().atOffset(ZoneOffset.UTC), now
            );
            return pool.preparedQuery(INSERT_TARGET_SQL).execute(args)
                .map(rows -> {
                    if (rows.size() > 0) {
                        t.setId(rows.iterator().next().getLong("id"));
                    }
                    log.debug("Inserted trap forward target id={} type={}", t.getId(), t.getType());
                    return t;
                });
        }
        Tuple args = Tuple.of(
            t.getId(), t.getName(), t.getType(), t.getEndpoint(),
            t.isEnabled(), headersJson, now
        );
        return pool.preparedQuery(UPDATE_TARGET_SQL).execute(args)
            .map(rows -> {
                log.debug("Updated trap forward target id={} type={}", t.getId(), t.getType());
                return t;
            });
    }

    @Override
    public Future<List<TrapForwardTarget>> findAllForwardTargets() {
        return pool.query("SELECT * FROM trap_forward_targets ORDER BY name ASC").execute()
            .map(rows -> {
                List<TrapForwardTarget> list = new ArrayList<>();
                for (Row r : rows) {
                    TrapForwardTarget t = new TrapForwardTarget();
                    t.setId(r.getLong("id"));
                    t.setName(r.getString("name"));
                    t.setType(r.getString("type"));
                    t.setEndpoint(r.getString("endpoint"));
                    t.setEnabled(Boolean.TRUE.equals(r.getBoolean("enabled")));
                    Object hdr = r.getValue("headers");
                    if (hdr != null) {
                        try {
                            t.setHeaders(mapper.readValue(hdr.toString(), new TypeReference<Map<String, String>>() {}));
                        } catch (Exception ignored) {}
                    }
                    t.setCreatedAt(toInstant(r.getOffsetDateTime("created_at")));
                    t.setUpdatedAt(toInstant(r.getOffsetDateTime("updated_at")));
                    list.add(t);
                }
                return list;
            });
    }

    @Override
    public Future<Boolean> deleteForwardTarget(Long id) {
        return pool.preparedQuery("DELETE FROM trap_forward_targets WHERE id = $1").execute(Tuple.of(id))
            .map(rows -> rows.rowCount() > 0);
    }

    @Override
    public Future<ReceivedTrap> saveTrap(ReceivedTrap t) {
        String varsJson = toJsonOrNull(t.getVariables());
        Tuple args = Tuple.tuple()
            .addOffsetDateTime(t.getReceivedAt().atOffset(ZoneOffset.UTC))
            .addString(t.getSourceIp())
            .addLong(t.getDeviceId())
            .addString(t.getDeviceName())
            .addString(t.getVersion())
            .addBoolean(t.isInform())
            .addString(t.getEnterprise())
            .addInteger(t.getGenericTrap())
            .addInteger(t.getSpecificTrap())
            .addString(t.getTrapOid())
            .addString(t.getTrapName())
            .addString(t.getSeverity())
            .addLong(t.getMatchedProfileId())
            .addString(t.getMatchedProfileName())
            .addString(varsJson)
            .addInteger(t.getForwardedCount());
        return pool.preparedQuery(INSERT_TRAP_SQL).execute(args).map(rows -> {
            if (rows.size() > 0) {
                t.setId(rows.iterator().next().getLong("id"));
            }
            return t;
        });
    }

    @Override
    public Future<Void> updateTrapForwardedCount(Long trapId, int forwardedCount) {
        return pool.preparedQuery("UPDATE received_traps SET forwarded_count = $1 WHERE id = $2")
            .execute(Tuple.of(forwardedCount, trapId))
            .mapEmpty();
    }

    @Override
    public Future<List<ReceivedTrap>> queryTraps(
        String sourceIp, String trapOid, String severity, String search, int limit, int offset
    ) {
        StringBuilder sql = new StringBuilder("SELECT * FROM received_traps WHERE 1=1");
        Tuple params = Tuple.tuple();
        int idx = 1;

        if (sourceIp != null && !sourceIp.isBlank()) {
            sql.append(" AND source_ip = $").append(idx++);
            params.addString(sourceIp.trim());
        }
        if (trapOid != null && !trapOid.isBlank()) {
            sql.append(" AND trap_oid LIKE $").append(idx++);
            params.addString(trapOid.trim() + "%");
        }
        if (severity != null && !severity.isBlank()) {
            sql.append(" AND UPPER(severity) = UPPER($").append(idx++).append(")");
            params.addString(severity.trim());
        }
        if (search != null && !search.isBlank()) {
            String pattern = "%" + search.trim() + "%";
            sql.append(" AND (LOWER(COALESCE(trap_name,'')) LIKE LOWER($").append(idx)
                .append(") OR LOWER(COALESCE(trap_oid,'')) LIKE LOWER($").append(idx)
                .append(") OR LOWER(COALESCE(device_name,'')) LIKE LOWER($").append(idx)
                .append(") OR LOWER(source_ip) LIKE LOWER($").append(idx).append("))");
            params.addString(pattern);
            idx++;
        }

        int effLimit = Math.max(1, Math.min(500, limit <= 0 ? 50 : limit));
        int effOffset = Math.max(0, offset);
        sql.append(" ORDER BY received_at DESC LIMIT $").append(idx++).append(" OFFSET $").append(idx);
        params.addInteger(effLimit);
        params.addInteger(effOffset);

        return pool.preparedQuery(sql.toString()).execute(params)
            .map(rows -> {
                List<ReceivedTrap> list = new ArrayList<>();
                for (Row r : rows) {
                    list.add(mapTrapRow(r));
                }
                return list;
            });
    }

    @Override
    public Future<ReceivedTrap> findTrapById(Long id) {
        return pool.preparedQuery("SELECT * FROM received_traps WHERE id = $1").execute(Tuple.of(id))
            .map(rows -> rows.size() == 0 ? null : mapTrapRow(rows.iterator().next()));
    }

    @Override
    public Future<Integer> clearTraps() {
        return pool.query("DELETE FROM received_traps").execute().map(io.vertx.sqlclient.RowSet::rowCount);
    }

    @Override
    public Future<Void> close() {
        return pool.close();
    }

    private ReceivedTrap mapTrapRow(Row r) {
        ReceivedTrap t = new ReceivedTrap();
        t.setId(r.getLong("id"));
        t.setReceivedAt(toInstant(r.getOffsetDateTime("received_at")));
        t.setSourceIp(r.getString("source_ip"));
        t.setDeviceId(r.getLong("device_id"));
        t.setDeviceName(r.getString("device_name"));
        t.setVersion(r.getString("version"));
        t.setInform(Boolean.TRUE.equals(r.getBoolean("is_inform")));
        t.setEnterprise(r.getString("enterprise"));
        Integer gen = r.getInteger("generic_trap");
        t.setGenericTrap(gen != null ? gen : 0);
        Integer spec = r.getInteger("specific_trap");
        t.setSpecificTrap(spec != null ? spec : 0);
        t.setTrapOid(r.getString("trap_oid"));
        t.setTrapName(r.getString("trap_name"));
        t.setSeverity(r.getString("severity"));
        t.setMatchedProfileId(r.getLong("matched_profile_id"));
        t.setMatchedProfileName(r.getString("matched_profile_name"));
        Integer fwdCount = r.getInteger("forwarded_count");
        t.setForwardedCount(fwdCount != null ? fwdCount : 0);
        Object vars = r.getValue("variables");
        if (vars != null) {
            try {
                t.setVariables(mapper.readValue(vars.toString(), new TypeReference<>() {}));
            } catch (Exception ignored) {}
        }
        return t;
    }

    private String toJsonOrNull(Object value) {
        if (value == null) return null;
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            return null;
        }
    }

    private Instant toInstant(OffsetDateTime dt) {
        return dt != null ? dt.toInstant() : Instant.now();
    }
}
