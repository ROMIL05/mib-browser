package com.snmp.browser.verticle.http;

import com.snmp.browser.handler.ConnectionHandler;
import com.snmp.browser.handler.HealthHandler;
import com.snmp.browser.handler.MibHandler;
import com.snmp.browser.handler.PollingHandler;
import com.snmp.browser.handler.ScannerHandler;
import com.snmp.browser.handler.SnmpOperationHandler;
import com.snmp.browser.handler.TrapHandler;
import com.snmp.browser.service.impl.SnmpOperationServiceImpl;
import com.snmp.browser.verticle.ws.PollingWebSocketHandler;
import com.snmp.browser.verticle.ws.TrapWebSocketHandler;
import io.vertx.core.AbstractVerticle;
import io.vertx.core.Promise;
import io.vertx.core.http.HttpMethod;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.handler.BodyHandler;
import io.vertx.ext.web.handler.CorsHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;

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

        // 2. HTTP Access Logging (method, URI, status code, durationMs)
        router.route().handler(ctx -> {
            long startMs = System.currentTimeMillis();
            String method = ctx.request().method().name();
            String uri = ctx.request().uri();
            String clientIp = ctx.request().remoteAddress() != null
                ? ctx.request().remoteAddress().host() : "unknown";

            ctx.addBodyEndHandler(v -> {
                int status = ctx.response().getStatusCode();
                long elapsed = System.currentTimeMillis() - startMs;
                if (status >= 500) {
                    log.error("HTTP {} {} -> {} ({} ms) [{}]", method, uri, status, elapsed, clientIp);
                } else if (status >= 400) {
                    log.warn("HTTP {} {} -> {} ({} ms) [{}]", method, uri, status, elapsed, clientIp);
                } else {
                    log.info("HTTP {} {} -> {} ({} ms) [{}]", method, uri, status, elapsed, clientIp);
                }
            });
            ctx.next();
        });

        // 3. Global Body Handler & Failure Handler
        router.route().handler(BodyHandler.create());
        router.route().failureHandler(ctx -> {
            Throwable failure = ctx.failure();
            int code = ctx.statusCode() > 0 ? ctx.statusCode() : 500;
            String msg = failure != null ? failure.getMessage() : "Unhandled HTTP request error";
            log.error("Unhandled HTTP failure {} {} -> {} : {}",
                ctx.request().method(), ctx.request().uri(), code, msg, failure);
            if (!ctx.response().ended()) {
                ctx.response()
                    .setStatusCode(code)
                    .putHeader("Content-Type", "application/json")
                    .end(new io.vertx.core.json.JsonObject()
                        .put("status", "ERROR")
                        .put("statusCode", code)
                        .put("message", msg)
                        .encode());
            }
        });

        // 4. Initialize Controller Handlers
        HealthHandler healthHandler = new HealthHandler();
        ConnectionHandler connectionHandler = new ConnectionHandler(vertx);
        SnmpOperationHandler snmpHandler = new SnmpOperationHandler(new SnmpOperationServiceImpl(vertx));
        MibHandler mibHandler = new MibHandler(vertx);
        ScannerHandler scannerHandler = new ScannerHandler(vertx);
        PollingHandler pollingHandler = new PollingHandler(vertx);
        TrapHandler trapHandler = new TrapHandler(vertx);
        PollingWebSocketHandler pollingWsHandler = new PollingWebSocketHandler(vertx);
        TrapWebSocketHandler trapWsHandler = new TrapWebSocketHandler(vertx);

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

        router.post("/api/v1/polling/sessions").handler(pollingHandler::handleCreateSession);
        router.get("/api/v1/polling/sessions").handler(pollingHandler::handleListSessions);
        router.get("/api/v1/polling/sessions/:id/samples").handler(pollingHandler::handleGetSamples);
        router.delete("/api/v1/polling/sessions/:id").handler(pollingHandler::handleDeleteSession);

        // Trap Listener control & config (register static routes before /api/v1/traps/:id)
        router.get("/api/v1/traps/listener/status").handler(trapHandler::handleListenerStatus);
        router.post("/api/v1/traps/listener/start").handler(trapHandler::handleListenerStart);
        router.post("/api/v1/traps/listener/stop").handler(trapHandler::handleListenerStop);
        router.put("/api/v1/traps/listener/config").handler(trapHandler::handleListenerConfig);

        // Trap Viewer
        router.get("/api/v1/traps").handler(trapHandler::handleListTraps);
        router.get("/api/v1/traps/:id").handler(trapHandler::handleGetTrap);
        router.delete("/api/v1/traps").handler(trapHandler::handleClearTraps);

        // Trap Profiles
        router.post("/api/v1/trap-profiles").handler(trapHandler::handleSaveProfile);
        router.get("/api/v1/trap-profiles").handler(trapHandler::handleListProfiles);
        router.put("/api/v1/trap-profiles/:id").handler(trapHandler::handleSaveProfile);
        router.delete("/api/v1/trap-profiles/:id").handler(trapHandler::handleDeleteProfile);

        // Trap Forward Targets
        router.post("/api/v1/trap-forward-targets").handler(trapHandler::handleSaveForwardTarget);
        router.get("/api/v1/trap-forward-targets").handler(trapHandler::handleListForwardTargets);
        router.put("/api/v1/trap-forward-targets/:id").handler(trapHandler::handleSaveForwardTarget);
        router.delete("/api/v1/trap-forward-targets/:id").handler(trapHandler::handleDeleteForwardTarget);

        // 5. Start HTTP & WebSocket Server
        vertx.createHttpServer()
            .webSocketHandler(ws -> {
                String path = ws.path();
                if ("/ws/polling".equals(path) || "/api/v1/ws/polling".equals(path)) {
                    pollingWsHandler.handle(ws);
                } else if ("/ws/traps".equals(path) || "/api/v1/ws/traps".equals(path)) {
                    trapWsHandler.handle(ws);
                } else {
                    log.warn("Rejected WebSocket connection on unknown path: {}", path);
                    ws.reject(404);
                }
            })
            .requestHandler(router)
            .listen(port)
            .onSuccess(server -> {
                log.info("HTTP & WebSocket Gateway listening on port {} (/ws/polling, /ws/traps ready)", server.actualPort());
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
