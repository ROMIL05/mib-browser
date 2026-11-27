package com.snmp.browser.verticle.http;

import com.snmp.browser.handler.ConnectionHandler;
import com.snmp.browser.handler.HealthHandler;
import com.snmp.browser.handler.MibHandler;
import com.snmp.browser.handler.ScannerHandler;
import com.snmp.browser.handler.SnmpOperationHandler;
import com.snmp.browser.service.impl.SnmpOperationServiceImpl;
import io.vertx.core.AbstractVerticle;
import io.vertx.core.Promise;
import io.vertx.core.http.HttpMethod;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.handler.BodyHandler;
import io.vertx.ext.web.handler.CorsHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;

/**
 * HTTP REST Gateway Verticle.
 * Declaratively defines routes and delegates execution to dedicated Handlers.
 */
public class HttpServerVerticle extends AbstractVerticle {

    private static final Logger log = LoggerFactory.getLogger(HttpServerVerticle.class);

    @Override
    public void start(Promise<Void> startPromise) {
        int port = resolveHttpPort();
        Router router = Router.router(vertx);

        // 1. CORS Configuration for Client SPAs
        router.route().handler(CorsHandler.create()
            .addOrigin("*")
            .allowedMethods(Set.of(HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE, HttpMethod.OPTIONS))
            .allowedHeaders(Set.of("Content-Type", "Authorization", "X-Requested-With")));

        // 2. Global Body Handler
        router.route().handler(BodyHandler.create());

        // 3. Initialize Controller Handlers
        HealthHandler healthHandler = new HealthHandler();
        ConnectionHandler connectionHandler = new ConnectionHandler(vertx);
        SnmpOperationHandler snmpHandler = new SnmpOperationHandler(new SnmpOperationServiceImpl(vertx));
        MibHandler mibHandler = new MibHandler(vertx);
        ScannerHandler scannerHandler = new ScannerHandler(vertx);

        // 4. Route Mapping
        router.get("/api/v1/health").handler(healthHandler);

        router.post("/api/v1/connections").handler(connectionHandler::handleCreate);
        router.get("/api/v1/connections").handler(connectionHandler::handleList);
        router.get("/api/v1/connections/:id").handler(connectionHandler::handleGet);
        router.put("/api/v1/connections/:id").handler(connectionHandler::handleUpdate);
        router.delete("/api/v1/connections/:id").handler(connectionHandler::handleDelete);
        router.post("/api/v1/connections/:id/test").handler(connectionHandler::handleTestSaved);
        router.post("/api/v1/connections/test-adhoc").handler(connectionHandler::handleTestAdhoc);

        router.post("/api/v1/snmp/get").handler(snmpHandler::handleGet);
        router.post("/api/v1/snmp/getnext").handler(snmpHandler::handleGetNext);
        router.post("/api/v1/snmp/getbulk").handler(snmpHandler::handleGetBulk);
        router.post("/api/v1/snmp/walk").handler(snmpHandler::handleWalk);
        router.post("/api/v1/snmp/set").handler(snmpHandler::handleSet);
        router.post("/api/v1/snmp/ping").handler(snmpHandler::handlePing);
        router.post("/api/v1/snmp/table").handler(snmpHandler::handleTable);

        router.post("/api/v1/mib/upload").handler(mibHandler::handleUpload);
        router.get("/api/v1/mib/modules").handler(mibHandler::handleListModules);
        router.delete("/api/v1/mib/modules/:id").handler(mibHandler::handleDeleteModule);
        router.get("/api/v1/mib/tree").handler(mibHandler::handleTree);
        router.get("/api/v1/mib/lookup").handler(mibHandler::handleLookup);
        router.get("/api/v1/mib/search").handler(mibHandler::handleSearch);

        router.post("/api/v1/scanner/scan").handler(scannerHandler::handleScan);
        router.post("/api/v1/scanner/ping").handler(scannerHandler::handlePingRange);
        router.post("/api/v1/scanner/credentials").handler(scannerHandler::handleCheckCredentials);
        router.get("/api/v1/scanner/jobs").handler(scannerHandler::handleListJobs);
        router.get("/api/v1/scanner/jobs/:id").handler(scannerHandler::handleJobStatus);

        // 5. Start Server
        vertx.createHttpServer()
            .requestHandler(router)
            .listen(port)
            .onSuccess(server -> {
                log.info("HTTP REST Gateway listening on port {}", server.actualPort());
                startPromise.complete();
            })
            .onFailure(err -> {
                log.error("Failed to bind HTTP server to port {}", port, err);
                startPromise.fail(err);
            });
    }

    private int resolveHttpPort() {
        if (config().containsKey("http.port")) {
            return config().getInteger("http.port");
        }
        String sysProp = System.getProperty("http.port");
        if (sysProp != null && !sysProp.isBlank()) {
            return Integer.parseInt(sysProp);
        }
        String envPort = System.getenv("HTTP_PORT");
        if (envPort != null && !envPort.isBlank()) {
            return Integer.parseInt(envPort);
        }
        return 8085;
    }
}
