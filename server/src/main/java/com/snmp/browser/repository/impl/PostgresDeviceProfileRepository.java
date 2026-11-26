package com.snmp.browser.repository.impl;

import com.snmp.browser.config.DatabaseConfig;
import com.snmp.browser.model.DeviceProfile;
import com.snmp.browser.model.V3Config;
import com.snmp.browser.repository.DeviceProfileRepository;
import com.snmp.browser.security.CredentialCipher;
import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;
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
 * PostgreSQL implementation of DeviceProfileRepository using reactive non-blocking SQL.
 */
public class PostgresDeviceProfileRepository implements DeviceProfileRepository {

    private static final Logger log = LoggerFactory.getLogger(PostgresDeviceProfileRepository.class);

    private final Pool pool;
    private final CredentialCipher cipher;

    private static final String UPSERT_SQL = """
        INSERT INTO device_profiles (id, name, host, port, version, community, v3_config, timeout_ms, retries, created_at, updated_at)
        VALUES ($1, $2, $3, $4, $5, $6, $7::jsonb, $8, $9, $10, $11)
        ON CONFLICT (id) DO UPDATE SET
            name = EXCLUDED.name,
            host = EXCLUDED.host,
            port = EXCLUDED.port,
            version = EXCLUDED.version,
            community = EXCLUDED.community,
            v3_config = EXCLUDED.v3_config,
            timeout_ms = EXCLUDED.timeout_ms,
            retries = EXCLUDED.retries,
            updated_at = EXCLUDED.updated_at;
        """;

    private static final String SELECT_BY_ID_SQL = "SELECT * FROM device_profiles WHERE id = $1";
    private static final String SELECT_ALL_SQL = "SELECT * FROM device_profiles ORDER BY name ASC";
    private static final String DELETE_BY_ID_SQL = "DELETE FROM device_profiles WHERE id = $1";

    public PostgresDeviceProfileRepository(Pool pool, CredentialCipher cipher) {
        this.pool = pool;
        this.cipher = cipher;
    }

    @Override
    public Future<Void> init() {
        return DatabaseConfig.initializeSchema(pool);
    }

    @Override
    public Future<DeviceProfile> save(DeviceProfile profile) {
        String encComm = cipher.encrypt(profile.getCommunity());
        String v3JsonStr = null;

        if (profile.getV3() != null) {
            V3Config encV3 = new V3Config(
                profile.getV3().getSecurityName(),
                profile.getV3().getSecurityLevel(),
                profile.getV3().getAuthProtocol(),
                cipher.encrypt(profile.getV3().getAuthPassword()),
                profile.getV3().getPrivProtocol(),
                cipher.encrypt(profile.getV3().getPrivPassword()),
                profile.getV3().getContextName(),
                profile.getV3().getEngineId()
            );
            v3JsonStr = JsonObject.mapFrom(encV3).encode();
        }

        Tuple tuple = Tuple.of(
            profile.getId(),
            profile.getName(),
            profile.getHost(),
            profile.getPort(),
            profile.getVersion(),
            encComm,
            v3JsonStr,
            profile.getTimeoutMs(),
            profile.getRetries(),
            profile.getCreatedAt().atOffset(ZoneOffset.UTC),
            profile.getUpdatedAt().atOffset(ZoneOffset.UTC)
        );

        return pool.preparedQuery(UPSERT_SQL).execute(tuple)
            .map(res -> {
                log.debug("Persisted device profile to PostgreSQL: id={}", profile.getId());
                return profile;
            });
    }

    @Override
    public Future<DeviceProfile> findById(String id) {
        return pool.preparedQuery(SELECT_BY_ID_SQL).execute(Tuple.of(id))
            .map(rows -> {
                if (rows.size() == 0) {
                    return null;
                }
                return mapRowToProfile(rows.iterator().next());
            });
    }

    @Override
    public Future<List<DeviceProfile>> findAll() {
        return pool.query(SELECT_ALL_SQL).execute()
            .map(rows -> {
                List<DeviceProfile> list = new ArrayList<>();
                for (Row row : rows) {
                    list.add(mapRowToProfile(row));
                }
                return list;
            });
    }

    @Override
    public Future<Boolean> deleteById(String id) {
        return pool.preparedQuery(DELETE_BY_ID_SQL).execute(Tuple.of(id))
            .map(res -> res.rowCount() > 0);
    }

    @Override
    public Future<Void> close() {
        return pool.close();
    }

    private DeviceProfile mapRowToProfile(Row row) {
        String id = row.getString("id");
        String name = row.getString("name");
        String host = row.getString("host");
        int port = row.getInteger("port");
        String version = row.getString("version");
        String community = cipher.decrypt(row.getString("community"));

        V3Config v3 = null;
        Object v3Raw = row.getValue("v3_config");
        if (v3Raw != null) {
            JsonObject v3Json = new JsonObject(v3Raw.toString());
            v3 = new V3Config(
                v3Json.getString("securityName"),
                v3Json.getString("securityLevel"),
                v3Json.getString("authProtocol"),
                cipher.decrypt(v3Json.getString("authPassword")),
                v3Json.getString("privProtocol"),
                cipher.decrypt(v3Json.getString("privPassword")),
                v3Json.getString("contextName"),
                v3Json.getString("engineId")
            );
        }

        OffsetDateTime createdAt = row.getOffsetDateTime("created_at");
        OffsetDateTime updatedAt = row.getOffsetDateTime("updated_at");

        return new DeviceProfile(
            id, name, host, port, version, community, v3,
            row.getInteger("timeout_ms"),
            row.getInteger("retries"),
            createdAt != null ? createdAt.toInstant() : Instant.now(),
            updatedAt != null ? updatedAt.toInstant() : Instant.now()
        );
    }
}
