package com.snmp.browser.config;

import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;
import io.vertx.pgclient.PgConnectOptions;
import io.vertx.sqlclient.Pool;
import io.vertx.sqlclient.PoolOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class DatabaseConfig {

    private static final Logger log = LoggerFactory.getLogger(DatabaseConfig.class);

    private static final String DDL_SCHEMA = """
        CREATE TABLE IF NOT EXISTS device_profiles (
            id VARCHAR(64) PRIMARY KEY,
            name VARCHAR(255) NOT NULL,
            host VARCHAR(255) NOT NULL,
            port INT NOT NULL DEFAULT 161,
            version VARCHAR(32) NOT NULL DEFAULT 'v2c',
            community TEXT,
            v3_config JSONB,
            timeout_ms INT NOT NULL DEFAULT 3000,
            retries INT NOT NULL DEFAULT 1,
            created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
        );

        CREATE TABLE IF NOT EXISTS mib_modules (
            id VARCHAR(64) PRIMARY KEY,
            name VARCHAR(255) NOT NULL UNIQUE,
            file_name VARCHAR(255) NOT NULL,
            oid VARCHAR(255),
            description TEXT,
            organization VARCHAR(255),
            node_count INT NOT NULL DEFAULT 0,
            raw_content TEXT,
            uploaded_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
        );

        CREATE TABLE IF NOT EXISTS mib_nodes (
            oid VARCHAR(255) PRIMARY KEY,
            parent_oid VARCHAR(255),
            arc BIGINT NOT NULL DEFAULT 0,
            name VARCHAR(255) NOT NULL,
            module_name VARCHAR(255) NOT NULL,
            kind VARCHAR(64),
            access VARCHAR(64),
            status VARCHAR(64),
            syntax VARCHAR(128),
            units VARCHAR(128),
            hint VARCHAR(128),
            description TEXT,
            enums JSONB
        );

        CREATE INDEX IF NOT EXISTS idx_mib_nodes_parent ON mib_nodes(parent_oid);
        CREATE INDEX IF NOT EXISTS idx_mib_nodes_module ON mib_nodes(module_name);
        CREATE INDEX IF NOT EXISTS idx_mib_nodes_name ON mib_nodes(LOWER(name));

        CREATE TABLE IF NOT EXISTS trap_forward_targets (
            id VARCHAR(64) PRIMARY KEY,
            name VARCHAR(255) NOT NULL,
            type VARCHAR(32) NOT NULL,
            endpoint VARCHAR(512) NOT NULL,
            enabled BOOLEAN NOT NULL DEFAULT TRUE,
            headers JSONB,
            created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
        );

        CREATE TABLE IF NOT EXISTS trap_profiles (
            id VARCHAR(64) PRIMARY KEY,
            name VARCHAR(255) NOT NULL,
            trap_oid VARCHAR(255) NOT NULL,
            severity VARCHAR(32) NOT NULL DEFAULT 'INFO',
            description TEXT,
            enabled BOOLEAN NOT NULL DEFAULT TRUE,
            forward_target_ids JSONB,
            created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
            updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
        );

        CREATE TABLE IF NOT EXISTS received_traps (
            id VARCHAR(64) PRIMARY KEY,
            received_at TIMESTAMPTZ NOT NULL,
            source_ip VARCHAR(128) NOT NULL,
            device_id VARCHAR(64),
            device_name VARCHAR(255),
            version VARCHAR(16) NOT NULL,
            is_inform BOOLEAN NOT NULL DEFAULT FALSE,
            enterprise VARCHAR(255),
            generic_trap INT DEFAULT 0,
            specific_trap INT DEFAULT 0,
            trap_oid VARCHAR(255),
            trap_name VARCHAR(255),
            severity VARCHAR(32) NOT NULL DEFAULT 'INFO',
            matched_profile_id VARCHAR(64),
            matched_profile_name VARCHAR(255),
            variables JSONB,
            forwarded_count INT NOT NULL DEFAULT 0
        );

        CREATE INDEX IF NOT EXISTS idx_received_traps_ts ON received_traps(received_at DESC);
        CREATE INDEX IF NOT EXISTS idx_received_traps_source ON received_traps(source_ip);
        CREATE INDEX IF NOT EXISTS idx_received_traps_oid ON received_traps(trap_oid);
        CREATE INDEX IF NOT EXISTS idx_received_traps_severity ON received_traps(severity);
        """;

    public static Pool createPgPool(Vertx vertx, JsonObject pgConfig) {
        PgConnectOptions connectOptions = new PgConnectOptions()
            .setHost(pgConfig.getString("host", "localhost"))
            .setPort(pgConfig.getInteger("port", 5432))
            .setDatabase(pgConfig.getString("database", "postgres"))
            .setUser(pgConfig.getString("user", "postgres"))
            .setPassword(pgConfig.getString("password", "postgres"))
            .setConnectTimeout(3000);

        PoolOptions poolOptions = new PoolOptions()
            .setMaxSize(pgConfig.getInteger("maxSize", 5));

        return Pool.pool(vertx, connectOptions, poolOptions);
    }

    public static Future<Void> initializeSchema(Pool pool) {
        log.info("Verifying PostgreSQL database schema...");
        return pool.query(DDL_SCHEMA).execute()
            .map(res -> {
                log.info("PostgreSQL schema verified successfully (device_profiles, mib_*, trap_* tables ready)");
                return (Void) null;
            });
    }
}
