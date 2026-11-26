package com.snmp.browser;

import io.vertx.core.DeploymentOptions;
import io.vertx.core.Vertx;
import io.vertx.core.VertxOptions;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Files;

/**
 * Single-point bootstrap application.
 * Run this class directly (via IDE 'Run', `java -jar ...`, or `mvn compile exec:java`)
 * to boot up the complete Reactive SNMP MIB Browser Server.
 */
public class Main
{

    private static final Logger log = LoggerFactory.getLogger(com.snmp.browser.Main.class);

    public static void main(String[] args) {
        JsonObject config = loadConfiguration();

        // Configure Vert.x instance
        VertxOptions vertxOptions = new VertxOptions()
            .setBlockedThreadCheckInterval(2000)
            .setMaxEventLoopExecuteTime(5000_000_000L); // 5 seconds warning threshold

        Vertx vertx = Vertx.vertx(vertxOptions);

        // Register clean JVM shutdown hook
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("Shutdown signal received. Gracefully closing Vert.x...");
            vertx.close().onComplete(ar -> log.info("Server shutdown complete."));
        }));

        // Deploy Main Orchestrator Verticle
        DeploymentOptions deploymentOptions = new DeploymentOptions().setConfig(config);

        vertx.deployVerticle(new MainVerticle(), deploymentOptions)
            .onSuccess(id -> {
                int httpPort = config.getInteger("http.port", 8085);
                JsonObject pg = config.getJsonObject("postgres", new JsonObject());
                String pgInfo = String.format("PostgreSQL (host=%s, port=%d, db=%s, user=%s)",
                    pg.getString("host", "localhost"),
                    pg.getInteger("port", 5432),
                    pg.getString("database", "postgres"),
                    pg.getString("user", "postgres"));
            })
            .onFailure(err -> {
                log.error("FATAL: Failed to start server: {}", err.getMessage(), err);
                System.exit(1);
            });
    }

    private static JsonObject loadConfiguration() {
        JsonObject config = new JsonObject();

        // 1. Try loading from file (conf/application.json)
        File[] candidatePaths = {
            new File("conf/application.json"),
            new File("server/src/main/resources/conf/application.json"),
            new File("../conf/application.json")
        };

        for (File candidate : candidatePaths) {
            if (candidate.exists() && candidate.isFile()) {
                try {
                    String content = Files.readString(candidate.toPath());
                    config = new JsonObject(content);
                    log.info("Loaded configuration from: {}", candidate.getAbsolutePath());
                    break;
                } catch (Exception e) {
                    log.warn("Failed to read config file at {}: {}", candidate.getAbsolutePath(), e.getMessage());
                }
            }
        }

        // 2. Override with Environment Variables / System Properties
        String envPort = System.getenv("HTTP_PORT");
        if (envPort != null && !envPort.isBlank()) {
            config.put("http.port", Integer.parseInt(envPort));
        } else if (System.getProperty("http.port") != null) {
            config.put("http.port", Integer.getInteger("http.port"));
        } else if (!config.containsKey("http.port")) {
            config.put("http.port", 8085);
        }

        // Postgres overrides
        JsonObject pgConfig = config.getJsonObject("postgres", new JsonObject());
        if (System.getenv("PG_ENABLED") != null) {
            pgConfig.put("enabled", Boolean.parseBoolean(System.getenv("PG_ENABLED")));
        }
        if (System.getenv("PG_HOST") != null) {
            pgConfig.put("host", System.getenv("PG_HOST"));
        }
        if (System.getenv("PG_PORT") != null) {
            pgConfig.put("port", Integer.parseInt(System.getenv("PG_PORT")));
        }
        if (System.getenv("PG_DATABASE") != null) {
            pgConfig.put("database", System.getenv("PG_DATABASE"));
        }
        if (System.getenv("PG_USER") != null) {
            pgConfig.put("user", System.getenv("PG_USER"));
        }
        if (System.getenv("PG_PASSWORD") != null) {
            pgConfig.put("password", System.getenv("PG_PASSWORD"));
        }
        config.put("postgres", pgConfig);

        return config;
    }
}
