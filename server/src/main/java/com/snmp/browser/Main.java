package com.snmp.browser;

import io.vertx.core.DeploymentOptions;
import io.vertx.core.Vertx;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Files;

public class Main
{

    private static final Logger log = LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) {
        JsonObject config = loadConfiguration();

        Vertx vertx = Vertx.vertx();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("Shutdown signal received. Gracefully closing Vert.x...");
            vertx.close().onComplete(ar -> log.info("Server shutdown complete."));
        }));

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
                log.info("SNMP MIB Browser Server READY on http://localhost:{} | {}", httpPort, pgInfo);
            })
            .onFailure(err -> {
                log.error("FATAL: Failed to start server: {}", err.getMessage(), err);
                System.exit(1);
            });
    }

    private static JsonObject loadConfiguration() {
        JsonObject config = new JsonObject();

        // loading from file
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

        return config;
    }
}
