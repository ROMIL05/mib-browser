package com.snmp.browser.config;

import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;
import io.vertx.pgclient.PgConnectOptions;
import io.vertx.sqlclient.Pool;
import io.vertx.sqlclient.PoolOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Database Configuration & Connection Pool Manager.
 */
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
                log.info("PostgreSQL schema verified successfully ('device_profiles' table ready)");
                return (Void) null;
            });
    }
}
