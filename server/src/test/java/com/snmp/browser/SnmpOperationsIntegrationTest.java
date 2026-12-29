package com.snmp.browser;

import com.snmp.browser.testutil.MockDeviceProfileRepository;
import com.snmp.browser.testutil.MockSnmpUdpAgent;
import com.snmp.browser.verticle.config.ConfigVerticle;
import com.snmp.browser.verticle.executor.GoProcessExecutorVerticle;
import com.snmp.browser.verticle.http.HttpServerVerticle;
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
import java.net.DatagramSocket;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(VertxExtension.class)
public class SnmpOperationsIntegrationTest {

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
    }

    @AfterAll
    static void tearDown() {
        if (mockAgent != null) {
            mockAgent.close();
        }
    }

    private Future<JsonObject> postJson(HttpClient client, int port, String path, JsonObject body) {
        return client.request(HttpMethod.POST, port, "localhost", path)
            .compose(req -> {
                req.putHeader("Content-Type", "application/json");
                return req.send(Buffer.buffer(body.encode()));
            })
            .compose(resp -> resp.body().map(b -> new JsonObject()
                .put("_httpStatus", resp.statusCode())
                .put("_body", new JsonObject(b.toString()))));
    }

    @Test
    @DisplayName("P1 End-to-End Test: GET, GETNEXT, GETBULK, WALK, SET, PING via Profile & Ad-hoc")
    void testAllCoreSnmpOperationsOverHttp(Vertx vertx, VertxTestContext testContext) {
        int testPort = 18085;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions workerOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), workerOpts)
            .compose(id1 -> vertx.deployVerticle(new ConfigVerticle(new MockDeviceProfileRepository()), standardOpts))
            .compose(id2 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(deployed -> {
                HttpClient client = vertx.createHttpClient();

                // 1. Save a DeviceProfile pointing to our local MockSnmpUdpAgent
                JsonObject profilePayload = new JsonObject()
                    .put("name", "Mock-Switch-01")
                    .put("host", "127.0.0.1")
                    .put("port", mockAgent.getPort())
                    .put("version", "v2c")
                    .put("community", "public")
                    .put("timeoutMs", 2000);

                postJson(client, testPort, "/api/v1/connections", profilePayload)
                    .compose(res -> {
                        assertEquals(201, res.getInteger("_httpStatus"));
                        Long profileId = res.getJsonObject("_body").getLong("id");
                        assertNotNull(profileId);
                        assertTrue(profileId > 0);
                        assertNotNull(profileId);

                        // 2. SNMP PING using profileId
                        return postJson(client, testPort, "/api/v1/snmp/ping", new JsonObject().put("profileId", profileId))
                            .compose(pingRes -> {
                                assertEquals(200, pingRes.getInteger("_httpStatus"));
                                JsonObject body = pingRes.getJsonObject("_body");
                                assertEquals("SUCCESS", body.getString("status"));
                                assertTrue(body.getJsonObject("data").getBoolean("reachable"));
                                assertEquals("Linux Test-Switch 6.8.0", body.getJsonObject("data").getString("sysDescr"));

                                // 3. SNMP GET using profileId
                                return postJson(client, testPort, "/api/v1/snmp/get", new JsonObject()
                                    .put("profileId", profileId)
                                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1.1.0", "1.3.6.1.2.1.1.3.0"))));
                            })
                            .compose(getRes -> {
                                assertEquals(200, getRes.getInteger("_httpStatus"));
                                JsonObject data = getRes.getJsonObject("_body").getJsonObject("data");
                                assertEquals(2, data.getInteger("count"));

                                // 4. SNMP GETNEXT (Ad-hoc target)
                                return postJson(client, testPort, "/api/v1/snmp/getnext", new JsonObject()
                                    .put("target", new JsonObject()
                                        .put("host", "127.0.0.1")
                                        .put("port", mockAgent.getPort())
                                        .put("version", "v2c")
                                        .put("community", "public"))
                                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1.1.0"))));
                            })
                            .compose(nextRes -> {
                                assertEquals(200, nextRes.getInteger("_httpStatus"));
                                JsonArray results = nextRes.getJsonObject("_body").getJsonObject("data").getJsonArray("results");
                                assertEquals("1.3.6.1.2.1.1.3.0", results.getJsonObject(0).getString("oid"));

                                // 5. SNMP GETBULK
                                return postJson(client, testPort, "/api/v1/snmp/getbulk", new JsonObject()
                                    .put("profileId", profileId)
                                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1")))
                                    .put("nonRepeaters", 0)
                                    .put("maxRepetitions", 4));
                            })
                            .compose(bulkRes -> {
                                assertEquals(200, bulkRes.getInteger("_httpStatus"));
                                assertEquals(4, bulkRes.getJsonObject("_body").getJsonObject("data").getInteger("count"));

                                // 6. SNMP WALK
                                return postJson(client, testPort, "/api/v1/snmp/walk", new JsonObject()
                                    .put("profileId", profileId)
                                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1"))));
                            })
                            .compose(walkRes -> {
                                assertEquals(200, walkRes.getInteger("_httpStatus"));
                                assertEquals(4, walkRes.getJsonObject("_body").getJsonObject("data").getInteger("count"));

                                // 7. SNMP SET & verify value mutated
                                return postJson(client, testPort, "/api/v1/snmp/set", new JsonObject()
                                    .put("profileId", profileId)
                                    .put("setVariables", new JsonArray().add(new JsonObject()
                                        .put("oid", "1.3.6.1.2.1.1.5.0")
                                        .put("type", "OctetString")
                                        .put("value", "prod-core-router"))));
                            })
                            .compose(setRes -> {
                                assertEquals(200, setRes.getInteger("_httpStatus"));
                                JsonArray results = setRes.getJsonObject("_body").getJsonObject("data").getJsonArray("results");
                                assertEquals("prod-core-router", results.getJsonObject(0).getString("value"));

                                return postJson(client, testPort, "/api/v1/snmp/get", new JsonObject()
                                    .put("profileId", profileId)
                                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1.5.0"))));
                            })
                            .compose(verifyGetRes -> {
                                JsonArray results = verifyGetRes.getJsonObject("_body").getJsonObject("data").getJsonArray("results");
                                assertEquals("prod-core-router", results.getJsonObject(0).getString("value"));

                                // 8. Validation errors (400 missing OIDs, 404 unknown profileId)
                                return postJson(client, testPort, "/api/v1/snmp/get", new JsonObject()
                                    .put("profileId", profileId));
                            })
                            .compose(badReqRes -> {
                                assertEquals(400, badReqRes.getInteger("_httpStatus"));
                                return postJson(client, testPort, "/api/v1/snmp/get", new JsonObject()
                                    .put("profileId", "999999")
                                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1.1.0"))));
                            });
                    })
                    .onComplete(testContext.succeeding(notFoundRes -> {
                        testContext.verify(() -> {
                            assertEquals(404, notFoundRes.getInteger("_httpStatus"));
                            testContext.completeNow();
                        });
                    }));
            }));
    }

    @Test
    @DisplayName("P1 Error Mapping Test: Unreachable UDP Port returns structured SNMP error")
    void testUnreachableTargetErrorEnvelope(Vertx vertx, VertxTestContext testContext) throws Exception {
        int closedPort;
        try (DatagramSocket tmp = new DatagramSocket(0)) {
            closedPort = tmp.getLocalPort();
        }

        int testPort = 18086;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions workerOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), workerOpts)
            .compose(id1 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(deployed -> {
                HttpClient client = vertx.createHttpClient();
                JsonObject req = new JsonObject()
                    .put("target", new JsonObject()
                        .put("host", "127.0.0.1")
                        .put("port", closedPort)
                        .put("version", "v2c")
                        .put("community", "public"))
                    .put("oids", new JsonArray(List.of("1.3.6.1.2.1.1.1.0")))
                    .put("timeoutMs", 300)
                    .put("retries", 0);

                postJson(client, testPort, "/api/v1/snmp/get", req)
                    .onComplete(testContext.succeeding(res -> {
                        testContext.verify(() -> {
                            assertEquals(200, res.getInteger("_httpStatus"));
                            JsonObject body = res.getJsonObject("_body");
                            assertEquals("ERROR", body.getString("status"));
                            String code = body.getJsonObject("error").getString("code");
                            assertTrue(code.equals("CONNECTION_REFUSED") || code.equals("SNMP_TIMEOUT"),
                                "Expected CONNECTION_REFUSED or SNMP_TIMEOUT, got " + code);
                            testContext.completeNow();
                        });
                    }));
            }));
    }
}
