package com.snmp.browser;

import com.snmp.browser.testutil.MockMibRepository;
import com.snmp.browser.testutil.MockSnmpUdpAgent;
import com.snmp.browser.verticle.executor.GoProcessExecutorVerticle;
import com.snmp.browser.verticle.http.HttpServerVerticle;
import com.snmp.browser.verticle.mib.MibVerticle;
import com.snmp.browser.verticle.polling.PollingVerticle;
import io.vertx.core.DeploymentOptions;
import io.vertx.core.Future;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.junit5.VertxExtension;
import io.vertx.junit5.VertxTestContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(VertxExtension.class)
public class PollingWebSocketIntegrationTest {

    private static String binaryPath;
    private static MockSnmpUdpAgent mockAgent;

    @BeforeAll
    static void setup() throws Exception {
        File bin = new File("../engine/bin/snmp-engine");
        if (!bin.exists()) {
            bin = new File("engine/bin/snmp-engine");
        }
        assertTrue(bin.exists(), "Go binary must exist at: " + bin.getAbsolutePath());
        binaryPath = bin.getAbsolutePath();

        mockAgent = new MockSnmpUdpAgent();
        mockAgent.putCounter32("1.3.6.1.2.1.2.2.1.10.1", 1000);
    }

    @AfterAll
    static void tearDown() {
        if (mockAgent != null) {
            mockAgent.close();
        }
    }

    private Future<JsonObject> requestJson(HttpClient client, HttpMethod method, int port, String path, JsonObject body) {
        return client.request(method, port, "localhost", path)
            .compose(req -> {
                if (body != null) {
                    req.putHeader("Content-Type", "application/json");
                    return req.send(Buffer.buffer(body.encode()));
                }
                return req.send();
            })
            .compose(resp -> resp.body().map(b -> new JsonObject()
                .put("_httpStatus", resp.statusCode())
                .put("_body", new JsonObject(b.toString()))));
    }

    @Test
    @DisplayName("P4 Test: Enforce Minimum Polling Interval Guardrail (Reject < 5000ms)")
    void testRejectShortPollingInterval(Vertx vertx, VertxTestContext testContext) {
        int testPort = 18093;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions workerOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), workerOpts)
            .compose(id1 -> vertx.deployVerticle(new PollingVerticle(), standardOpts))
            .compose(id2 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(deployed -> {
                HttpClient client = vertx.createHttpClient();
                JsonObject tooFastReq = new JsonObject()
                    .put("target", new JsonObject()
                        .put("host", "127.0.0.1")
                        .put("port", mockAgent.getPort())
                        .put("version", "v2c")
                        .put("community", "public"))
                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1.3.0")))
                    .put("pollIntervalMs", 1000);

                requestJson(client, HttpMethod.POST, testPort, "/api/v1/polling/sessions", tooFastReq)
                    .onComplete(testContext.succeeding(res -> {
                        testContext.verify(() -> {
                            assertEquals(400, res.getInteger("_httpStatus"));
                            assertTrue(res.getJsonObject("_body").getString("message").contains("5000ms"));
                            testContext.completeNow();
                        });
                    }));
            }));
    }

    @Test
    @DisplayName("P4 Test: Live WebSocket Periodic SNMP_GET Polling, Counter32 Rate, & Cleanup")
    void testLiveWebSocketPollingStreamAndCleanup(Vertx vertx, VertxTestContext testContext) {
        int testPort = 18091;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions workerOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);
        // Override minIntervalMs solely to keep automated test execution fast
        JsonObject testPollingCfg = new JsonObject().put("minIntervalMs", 500);

        mockAgent.putCounter32("1.3.6.1.2.1.2.2.1.10.1", 1000);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), workerOpts)
            .compose(id1 -> vertx.deployVerticle(new MibVerticle(new MockMibRepository()), standardOpts))
            .compose(id2 -> vertx.deployVerticle(new PollingVerticle(testPollingCfg), standardOpts))
            .compose(id3 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(deployed -> {
                HttpClient client = vertx.createHttpClient();
                List<JsonObject> metricFrames = new ArrayList<>();

                client.webSocket(testPort, "localhost", "/ws/polling")
                    .onComplete(testContext.succeeding(ws -> {
                        ws.textMessageHandler(raw -> {
                            JsonObject frame = new JsonObject(raw);
                            String type = frame.getString("type");
                            String streamType = frame.getString("streamType");

                            if ("CONNECTED".equals(type)) {
                                JsonObject sub = new JsonObject()
                                    .put("action", "SUBSCRIBE")
                                    .put("target", new JsonObject()
                                        .put("host", "127.0.0.1")
                                        .put("port", mockAgent.getPort())
                                        .put("version", "v2c")
                                        .put("community", "public"))
                                    .put("oids", new JsonArray(List.of("ifInOctets.1")))
                                    .put("pollIntervalMs", 500);
                                ws.writeTextMessage(sub.encode());
                                return;
                            }

                            if ("HISTORY".equals(type)) {
                                JsonArray hist = frame.getJsonArray("samples", new JsonArray());
                                for (int i = 0; i < hist.size(); i++) {
                                    JsonObject h = hist.getJsonObject(i);
                                    if ("METRIC".equals(h.getString("streamType"))) {
                                        metricFrames.add(h);
                                    }
                                }
                                if (metricFrames.size() == 1) {
                                    mockAgent.putCounter32("1.3.6.1.2.1.2.2.1.10.1", 2500);
                                }
                                return;
                            }

                            if ("METRIC".equals(streamType)) {
                                metricFrames.add(frame);
                                if (metricFrames.size() == 1) {
                                    // Bump Counter32 before next periodic Go SNMP_GET tick
                                    mockAgent.putCounter32("1.3.6.1.2.1.2.2.1.10.1", 2500);
                                } else if (metricFrames.size() >= 2) {
                                    testContext.verify(() -> {
                                        JsonObject m0 = metricFrames.get(0);
                                        JsonObject m1 = metricFrames.get(1);
                                        assertEquals("ifInOctets.1", m0.getString("name"));
                                        assertEquals(1000.0, m0.getDouble("numericValue"));
                                        assertNull(m0.getDouble("ratePerSec"));
                                        assertEquals(2500.0, m1.getDouble("numericValue"));
                                        assertNotNull(m1.getDouble("ratePerSec"));
                                        assertTrue(m1.getDouble("ratePerSec") > 0);
                                    });
                                    ws.close().onComplete(v ->
                                        vertx.setTimer(150, t ->
                                            requestJson(client, HttpMethod.GET, testPort, "/api/v1/polling/sessions", null)
                                                .onComplete(testContext.succeeding(listRes -> {
                                                    testContext.verify(() -> {
                                                        assertEquals(200, listRes.getInteger("_httpStatus"));
                                                        assertEquals(0, listRes.getJsonObject("_body").getInteger("count"));
                                                        testContext.completeNow();
                                                    });
                                                }))
                                        )
                                    );
                                }
                            }
                        });
                    }));
            }));
    }

    @Test
    @DisplayName("P4 Test: REST Periodic Polling Session Lifecycle, Sample Buffer, and Stop")
    void testRestPollingSessionAndSamples(Vertx vertx, VertxTestContext testContext) {
        int testPort = 18092;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions workerOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);
        JsonObject testPollingCfg = new JsonObject().put("minIntervalMs", 500);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), workerOpts)
            .compose(id1 -> vertx.deployVerticle(new MibVerticle(new MockMibRepository()), standardOpts))
            .compose(id2 -> vertx.deployVerticle(new PollingVerticle(testPollingCfg), standardOpts))
            .compose(id3 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(deployed -> {
                HttpClient client = vertx.createHttpClient();

                JsonObject createReq = new JsonObject()
                    .put("target", new JsonObject()
                        .put("host", "127.0.0.1")
                        .put("port", mockAgent.getPort())
                        .put("version", "v2c")
                        .put("community", "public"))
                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1.3.0")))
                    .put("pollIntervalMs", 500);

                requestJson(client, HttpMethod.POST, testPort, "/api/v1/polling/sessions", createReq)
                    .compose(res -> {
                        assertEquals(201, res.getInteger("_httpStatus"));
                        JsonObject body = res.getJsonObject("_body");
                        assertEquals("VERTX_PERIODIC_SNMP_GET", body.getString("mode"));
                        String sessionId = body.getString("sessionId");
                        assertNotNull(sessionId);

                        io.vertx.core.Promise<JsonObject> delayed = io.vertx.core.Promise.promise();
                        vertx.setTimer(700, t ->
                            requestJson(client, HttpMethod.GET, testPort, "/api/v1/polling/sessions/" + sessionId + "/samples", null)
                                .onComplete(delayed)
                        );
                        return delayed.future().compose(samplesRes -> {
                            assertEquals(200, samplesRes.getInteger("_httpStatus"));
                            JsonObject samplesBody = samplesRes.getJsonObject("_body");
                            assertTrue(samplesBody.getInteger("sampleCount") >= 1,
                                "Expected buffered samples >= 1, got: " + samplesBody);
                            return requestJson(client, HttpMethod.DELETE, testPort, "/api/v1/polling/sessions/" + sessionId, null);
                        });
                    })
                    .onComplete(testContext.succeeding(delRes -> {
                        testContext.verify(() -> {
                            assertEquals(200, delRes.getInteger("_httpStatus"));
                            assertTrue(delRes.getJsonObject("_body").getBoolean("stopped"));
                            testContext.completeNow();
                        });
                    }));
            }));
    }

    @Test
    @DisplayName("P4 Test: Reject Garbage Text, Non-Numeric String OID, and NoSuchInstance Without Creating Session")
    void testRejectInvalidAndNonNumericOids(Vertx vertx, VertxTestContext testContext) {
        int testPort = 18095;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions workerOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);
        JsonObject testPollingCfg = new JsonObject().put("minIntervalMs", 500);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), workerOpts)
            .compose(id1 -> vertx.deployVerticle(new MibVerticle(new MockMibRepository()), standardOpts))
            .compose(id2 -> vertx.deployVerticle(new PollingVerticle(testPollingCfg), standardOpts))
            .compose(id3 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(deployed -> {
                HttpClient client = vertx.createHttpClient();
                JsonObject baseTarget = new JsonObject()
                    .put("host", "127.0.0.1")
                    .put("port", mockAgent.getPort())
                    .put("version", "v2c")
                    .put("community", "public");

                JsonObject garbageReq = new JsonObject()
                    .put("target", baseTarget)
                    .put("oids", new JsonArray(List.of("asdfghjkl-garbage")))
                    .put("pollIntervalMs", 5000);

                JsonObject nonNumericReq = new JsonObject()
                    .put("target", baseTarget)
                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1.1.0")))
                    .put("pollIntervalMs", 5000);

                JsonObject noSuchInstanceReq = new JsonObject()
                    .put("target", baseTarget)
                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1.3")))
                    .put("pollIntervalMs", 5000);

                requestJson(client, HttpMethod.POST, testPort, "/api/v1/polling/sessions", garbageReq)
                    .compose(res1 -> {
                        assertEquals(400, res1.getInteger("_httpStatus"));
                        assertTrue(res1.getJsonObject("_body").getString("message").contains("Invalid OID"));
                        return requestJson(client, HttpMethod.POST, testPort, "/api/v1/polling/sessions", nonNumericReq);
                    })
                    .compose(res2 -> {
                        assertEquals(400, res2.getInteger("_httpStatus"));
                        assertTrue(res2.getJsonObject("_body").getString("message").contains("non-numeric"));
                        return requestJson(client, HttpMethod.POST, testPort, "/api/v1/polling/sessions", noSuchInstanceReq);
                    })
                    .compose(res3 -> {
                        assertEquals(400, res3.getInteger("_httpStatus"));
                        String msg3 = res3.getJsonObject("_body").getString("message");
                        assertTrue(msg3.contains("NoSuchInstance") || msg3.contains("NoSuchObject"),
                            "Expected NoSuchInstance or NoSuchObject, got: " + msg3);
                        return requestJson(client, HttpMethod.GET, testPort, "/api/v1/polling/sessions", null);
                    })
                    .onComplete(testContext.succeeding(listRes -> {
                        testContext.verify(() -> {
                            assertEquals(200, listRes.getInteger("_httpStatus"));
                            assertEquals(0, listRes.getJsonObject("_body").getInteger("count"));
                            testContext.completeNow();
                        });
                    }));
            }));
    }
}
