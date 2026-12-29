package com.snmp.browser;

import com.snmp.browser.testutil.MockMibRepository;
import com.snmp.browser.verticle.executor.GoProcessExecutorVerticle;
import com.snmp.browser.verticle.http.HttpServerVerticle;
import com.snmp.browser.verticle.mib.MibVerticle;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.File;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(VertxExtension.class)
public class MibIntegrationTest {

    private static String binaryPath;

    @BeforeAll
    static void setupBinaryPath() {
        File bin = new File("../engine/bin/snmp-engine");
        if (!bin.exists()) {
            bin = new File("engine/bin/snmp-engine");
        }
        assertTrue(bin.exists(), "Go binary must exist at: " + bin.getAbsolutePath());
        binaryPath = bin.getAbsolutePath();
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
    @DisplayName("P2 Test: Embedded MIB Explorer (Modules, Tree, Lookup, Search)")
    void testEmbeddedMibExplorer(Vertx vertx, VertxTestContext testContext) {
        int testPort = 18087;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions workerOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), workerOpts)
            .compose(id1 -> vertx.deployVerticle(new MibVerticle(new MockMibRepository()), standardOpts))
            .compose(id2 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(deployed -> {
                HttpClient client = vertx.createHttpClient();

                // 1. GET /api/v1/mib/modules
                requestJson(client, HttpMethod.GET, testPort, "/api/v1/mib/modules", null)
                    .compose(res -> {
                        assertEquals(200, res.getInteger("_httpStatus"));
                        JsonObject body = res.getJsonObject("_body");
                        assertTrue(body.getInteger("count") >= 10);

                        // 2. GET /api/v1/mib/tree?parentOid=1.3.6.1.2.1.1
                        return requestJson(client, HttpMethod.GET, testPort, "/api/v1/mib/tree?parentOid=1.3.6.1.2.1.1", null);
                    })
                    .compose(treeRes -> {
                        assertEquals(200, treeRes.getInteger("_httpStatus"));
                        JsonObject body = treeRes.getJsonObject("_body");
                        assertTrue(body.getInteger("count") >= 5);

                        // 3. GET /api/v1/mib/lookup?oid=1.3.6.1.2.1.1.1.0
                        return requestJson(client, HttpMethod.GET, testPort, "/api/v1/mib/lookup?oid=1.3.6.1.2.1.1.1.0", null);
                    })
                    .compose(lookupRes -> {
                        assertEquals(200, lookupRes.getInteger("_httpStatus"));
                        JsonObject body = lookupRes.getJsonObject("_body");
                        assertEquals("sysDescr.0", body.getString("fullName"));
                        assertEquals("SNMPv2-MIB", body.getJsonObject("node").getString("module"));

                        // 4. GET /api/v1/mib/search?q=ifInOctets&limit=10
                        return requestJson(client, HttpMethod.GET, testPort, "/api/v1/mib/search?q=ifInOctets&limit=10", null);
                    })
                    .onComplete(testContext.succeeding(searchRes -> {
                        testContext.verify(() -> {
                            assertEquals(200, searchRes.getInteger("_httpStatus"));
                            JsonArray nodes = searchRes.getJsonObject("_body").getJsonArray("nodes");
                            assertFalse(nodes.isEmpty());
                            assertEquals("1.3.6.1.2.1.2.2.1.10", nodes.getJsonObject(0).getString("oid"));
                            testContext.completeNow();
                        });
                    }));
            }));
    }

    @Test
    @DisplayName("P2 Test: Custom MIB File Upload, Compilation (gomib), Lookup, and Deletion")
    void testCustomMibUploadLifecycle(Vertx vertx, VertxTestContext testContext) {
        int testPort = 18088;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions workerOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);

        String customMib = """
            DEMO-CORP-MIB DEFINITIONS ::= BEGIN

            IMPORTS
                MODULE-IDENTITY, OBJECT-TYPE, enterprises
                    FROM SNMPv2-SMI
                DisplayString
                    FROM SNMPv2-TC;

            demoCorpMIB MODULE-IDENTITY
                LAST-UPDATED "202611260000Z"
                ORGANIZATION "Demo Corp"
                CONTACT-INFO "ops@democorp.local"
                DESCRIPTION  "Custom enterprise MIB."
                ::= { enterprises 88888 }

            demoHealth OBJECT-TYPE
                SYNTAX      INTEGER { healthy(1), warning(2), down(3) }
                MAX-ACCESS  read-only
                STATUS      current
                DESCRIPTION "Device health status."
                ::= { demoCorpMIB 1 }

            END
            """;

        vertx.deployVerticle(new GoProcessExecutorVerticle(), workerOpts)
            .compose(id1 -> vertx.deployVerticle(new MibVerticle(new MockMibRepository()), standardOpts))
            .compose(id2 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(deployed -> {
                HttpClient client = vertx.createHttpClient();

                JsonObject uploadPayload = new JsonObject()
                    .put("fileName", "DEMO-CORP-MIB.mib")
                    .put("content", customMib);

                // 1. Upload & parse custom MIB
                requestJson(client, HttpMethod.POST, testPort, "/api/v1/mib/upload", uploadPayload)
                    .compose(upRes -> {
                        assertEquals(201, upRes.getInteger("_httpStatus"));
                        JsonObject mod = upRes.getJsonObject("_body").getJsonObject("module");
                        assertEquals("DEMO-CORP-MIB", mod.getString("name"));
                        assertTrue(mod.getInteger("nodeCount") >= 2);
                        Long modId = mod.getLong("id");
                        assertNotNull(modId);
                        assertTrue(modId > 0);

                        // 2. Lookup custom enterprise OID with instance .0
                        return requestJson(client, HttpMethod.GET, testPort, "/api/v1/mib/lookup?oid=1.3.6.1.4.1.88888.1.0", null)
                            .compose(lookupRes -> {
                                assertEquals(200, lookupRes.getInteger("_httpStatus"));
                                JsonObject body = lookupRes.getJsonObject("_body");
                                assertEquals("demoHealth.0", body.getString("fullName"));
                                assertEquals("DEMO-CORP-MIB", body.getJsonObject("node").getString("module"));
                                assertEquals(3, body.getJsonObject("node").getJsonArray("enums").size());

                                // 3. Search custom symbol
                                return requestJson(client, HttpMethod.GET, testPort, "/api/v1/mib/search?q=demoHealth", null);
                            })
                            .compose(searchRes -> {
                                assertEquals(200, searchRes.getInteger("_httpStatus"));
                                assertEquals(1, searchRes.getJsonObject("_body").getInteger("count"));

                                // 4. Delete custom module
                                return requestJson(client, HttpMethod.DELETE, testPort, "/api/v1/mib/modules/" + modId, null);
                            })
                            .compose(delRes -> {
                                assertEquals(200, delRes.getInteger("_httpStatus"));
                                assertTrue(delRes.getJsonObject("_body").getBoolean("success"));

                                // 5. Verify deleted symbol returns 404 (numeric OID still resolves prefix 1.3.6.1.4.1 = enterprises)
                                return requestJson(client, HttpMethod.GET, testPort, "/api/v1/mib/lookup?oid=demoHealth", null);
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
}
