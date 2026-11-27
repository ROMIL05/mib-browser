package com.snmp.browser;

import com.snmp.browser.testutil.MockDeviceProfileRepository;
import com.snmp.browser.testutil.MockMibRepository;
import com.snmp.browser.testutil.MockSnmpUdpAgent;
import com.snmp.browser.util.AdaptiveScanPlanner;
import com.snmp.browser.verticle.config.ConfigVerticle;
import com.snmp.browser.verticle.executor.GoProcessExecutorVerticle;
import com.snmp.browser.verticle.http.HttpServerVerticle;
import com.snmp.browser.verticle.mib.MibVerticle;
import com.snmp.browser.verticle.scanner.ScannerVerticle;
import io.vertx.core.CompositeFuture;
import io.vertx.core.DeploymentOptions;
import io.vertx.core.Future;
import io.vertx.core.Promise;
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
import java.net.InetAddress;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(VertxExtension.class)
public class TableAndScannerIntegrationTest {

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
        mockAgent.setRequiredCommunity("campus-ro");

        // Populate IF-MIB::ifTable rows (indexes 1, 2, 3)
        mockAgent.putInt("1.3.6.1.2.1.2.2.1.1.1", 1);
        mockAgent.putInt("1.3.6.1.2.1.2.2.1.1.2", 2);
        mockAgent.putInt("1.3.6.1.2.1.2.2.1.1.3", 3);
        mockAgent.putString("1.3.6.1.2.1.2.2.1.2.1", "lo");
        mockAgent.putString("1.3.6.1.2.1.2.2.1.2.2", "eth0");
        mockAgent.putString("1.3.6.1.2.1.2.2.1.2.3", "eth1");
        mockAgent.putInt("1.3.6.1.2.1.2.2.1.8.1", 1); // up(1)
        mockAgent.putInt("1.3.6.1.2.1.2.2.1.8.2", 1); // up(1)
        mockAgent.putInt("1.3.6.1.2.1.2.2.1.8.3", 2); // down(2)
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
    @DisplayName("P3 Test: SNMP Table Viewer (Pivot, Filter, Search, Sort) & Discovery Scanner")
    void testTableViewerAndDiscoveryEndpoints(Vertx vertx, VertxTestContext testContext) {
        int testPort = 18089;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions workerOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), workerOpts)
            .compose(id1 -> vertx.deployVerticle(new ConfigVerticle(new MockDeviceProfileRepository()), standardOpts))
            .compose(id2 -> vertx.deployVerticle(new MibVerticle(new MockMibRepository()), standardOpts))
            .compose(id3 -> vertx.deployVerticle(new ScannerVerticle(), standardOpts))
            .compose(id4 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(deployed -> {
                HttpClient client = vertx.createHttpClient();

                JsonObject target = new JsonObject()
                    .put("host", "127.0.0.1")
                    .put("port", mockAgent.getPort())
                    .put("version", "v2c")
                    .put("community", "campus-ro");

                // 1. SNMP Table Viewer with filter (up) + sort (ifDescr desc)
                JsonObject tableReq = new JsonObject()
                    .put("target", target)
                    .put("tableOid", "ifTable")
                    .put("filters", new JsonObject().put("ifOperStatus", "up"))
                    .put("sortBy", "ifDescr")
                    .put("sortOrder", "desc");

                requestJson(client, HttpMethod.POST, testPort, "/api/v1/snmp/table", tableReq)
                    .compose(tblRes -> {
                        assertEquals(200, tblRes.getInteger("_httpStatus"));
                        JsonObject data = tblRes.getJsonObject("_body").getJsonObject("data");
                        assertEquals("ifTable", data.getString("tableName"));
                        assertEquals(3, data.getInteger("totalRows"));
                        assertEquals(2, data.getInteger("filteredRows"));
                        assertEquals(2, data.getInteger("rowCount"));

                        JsonArray rows = data.getJsonArray("rows");
                        // Sorted by ifDescr DESC: "lo" comes before "eth0"
                        assertEquals("lo", rows.getJsonObject(0).getJsonObject("cells").getJsonObject("ifDescr").getString("value"));
                        assertEquals("eth0", rows.getJsonObject(1).getJsonObject("cells").getJsonObject("ifDescr").getString("value"));
                        assertEquals("up(1)", rows.getJsonObject(1).getJsonObject("cells").getJsonObject("ifOperStatus").getString("formattedValue"));

                        // 2. Credential / Community Checker against 127.0.0.1
                        JsonObject credReq = new JsonObject()
                            .put("ipRange", "127.0.0.1")
                            .put("port", mockAgent.getPort())
                            .put("version", "v2c")
                            .put("communities", new JsonArray(List.of("public", "campus-ro", "private")))
                            .put("timeoutMs", 250)
                            .put("retries", 0);

                        return requestJson(client, HttpMethod.POST, testPort, "/api/v1/scanner/credentials", credReq);
                    })
                    .compose(credRes -> {
                        assertEquals(200, credRes.getInteger("_httpStatus"));
                        JsonObject data = credRes.getJsonObject("_body").getJsonObject("data");
                        assertEquals(1, data.getInteger("matchedHosts"));
                        JsonObject host = data.getJsonArray("hosts").getJsonObject(0);
                        assertEquals("campus-ro", host.getString("primaryCommunity"));
                        assertEquals("test-switch-01", host.getString("sysName"));

                        // 3. MIB Scanner with named OIDs
                        JsonObject scanReq = new JsonObject()
                            .put("ipRange", "127.0.0.1")
                            .put("port", mockAgent.getPort())
                            .put("version", "v2c")
                            .put("community", "campus-ro")
                            .put("oids", new JsonArray(List.of("sysDescr.0", "sysName.0")))
                            .put("timeoutMs", 400);

                        return requestJson(client, HttpMethod.POST, testPort, "/api/v1/scanner/scan", scanReq);
                    })
                    .compose(scanRes -> {
                        assertEquals(200, scanRes.getInteger("_httpStatus"));
                        JsonObject body = scanRes.getJsonObject("_body");
                        String jobId = body.getString("jobId");
                        assertNotNull(jobId);

                        JsonObject data = body.getJsonObject("data");
                        assertEquals(1, data.getInteger("reachableHosts"));
                        JsonArray metrics = data.getJsonArray("hosts").getJsonObject(0).getJsonArray("metrics");
                        assertEquals(2, metrics.size());
                        assertEquals("sysDescr.0", metrics.getJsonObject(0).getString("name"));

                        // 4. SNMP Range Ping + Check Job Status
                        JsonObject pingReq = new JsonObject()
                            .put("ipRange", "127.0.0.1")
                            .put("port", mockAgent.getPort())
                            .put("version", "v2c")
                            .put("community", "campus-ro")
                            .put("timeoutMs", 400);

                        return requestJson(client, HttpMethod.POST, testPort, "/api/v1/scanner/ping", pingReq)
                            .compose(pingRes -> {
                                assertEquals(200, pingRes.getInteger("_httpStatus"));
                                JsonObject pingData = pingRes.getJsonObject("_body").getJsonObject("data");
                                assertEquals(1, pingData.getInteger("reachableHosts"));
                                JsonObject host = pingData.getJsonArray("hosts").getJsonObject(0);
                                assertEquals("test-switch-01", host.getString("sysName"));
                                assertFalse(host.containsKey("metrics"), "PingRange response should stay lightweight without metrics[]");
                                return requestJson(client, HttpMethod.GET, testPort, "/api/v1/scanner/jobs/" + jobId, null);
                            });
                    })
                    .onComplete(testContext.succeeding(jobRes -> {
                        testContext.verify(() -> {
                            assertEquals(200, jobRes.getInteger("_httpStatus"));
                            JsonObject jobBody = jobRes.getJsonObject("_body");
                            assertEquals("COMPLETED", jobBody.getString("status"));
                            JsonObject plan = jobBody.getJsonObject("resourcePlan");
                            assertNotNull(plan);
                            assertTrue(plan.getInteger("concurrency") >= 16);
                            assertTrue(plan.getInteger("cpuCores") >= 1);

                            // Verify dynamic scaling reduces per-scan concurrency under active scan pressure
                            AdaptiveScanPlanner.ScanPlan singleScan = AdaptiveScanPlanner.computePlan(null, true, 0, null);
                            AdaptiveScanPlanner.ScanPlan busyScan = AdaptiveScanPlanner.computePlan(null, true, 4, null);
                            assertTrue(busyScan.getConcurrency() < singleScan.getConcurrency(),
                                "Busy concurrency (" + busyScan.getConcurrency() + ") should scale below idle (" + singleScan.getConcurrency() + ")");
                            assertEquals(500, singleScan.getTimeoutMs());

                            testContext.completeNow();
                        });
                    }));
            }));
    }

    @Test
    @DisplayName("P3 Scale Test: In-Flight Job Deduplication, Validation, and ReachableOnly Sweep")
    void testInFlightDeduplicationAndValidation(Vertx vertx, VertxTestContext testContext) {
        int testPort = 18090;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions workerOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), workerOpts)
            .compose(id1 -> vertx.deployVerticle(new ScannerVerticle(), standardOpts))
            .compose(id2 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(deployed -> {
                HttpClient client = vertx.createHttpClient();

                // 1. MIB Scanner without OIDs must fail validation cleanly (HTTP 400)
                JsonObject invalidScan = new JsonObject()
                    .put("ipRange", "127.0.0.1")
                    .put("port", mockAgent.getPort());

                requestJson(client, HttpMethod.POST, testPort, "/api/v1/scanner/scan", invalidScan)
                    .compose(errRes -> {
                        assertEquals(400, errRes.getInteger("_httpStatus"));

                        // 2. Two identical async scans fired back-to-back share a single RUNNING job
                        // Also verify unknown client field 'concurrency' is cleanly ignored by Vert.x
                        JsonObject asyncPing = new JsonObject()
                            .put("ipRange", "127.0.0.1-127.0.0.8")
                            .put("port", mockAgent.getPort())
                            .put("version", "v2c")
                            .put("community", "campus-ro")
                            .put("concurrency", 4)
                            .put("reachableOnly", true)
                            .put("timeoutMs", 400)
                            .put("async", true);

                        return CompositeFuture.all(
                            requestJson(client, HttpMethod.POST, testPort, "/api/v1/scanner/ping", asyncPing),
                            requestJson(client, HttpMethod.POST, testPort, "/api/v1/scanner/ping", asyncPing)
                        );
                    })
                    .compose(cf -> {
                        JsonObject first = cf.resultAt(0);
                        JsonObject second = cf.resultAt(1);
                        assertEquals(202, first.getInteger("_httpStatus"));
                        assertEquals(202, second.getInteger("_httpStatus"));

                        String idA = first.getJsonObject("_body").getString("jobId");
                        String idB = second.getJsonObject("_body").getString("jobId");
                        assertEquals(idA, idB);
                        assertFalse(first.getJsonObject("_body").getBoolean("deduplicated"));
                        assertTrue(second.getJsonObject("_body").getBoolean("deduplicated"));

                        return requestJson(client, HttpMethod.GET, testPort, "/api/v1/scanner/jobs", null);
                    })
                    .onComplete(testContext.succeeding(listRes -> {
                        testContext.verify(() -> {
                            assertEquals(200, listRes.getInteger("_httpStatus"));
                            assertEquals(1, listRes.getJsonObject("_body").getInteger("count"));
                        });

                        // 3. Delayed sync in-flight deduplication reports accurate caller-specific executionTimeMs
                        try {
                            DatagramSocket blackhole = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
                            JsonObject slowPing = new JsonObject()
                                .put("ipRange", "127.0.0.1")
                                .put("port", blackhole.getLocalPort())
                                .put("version", "v2c")
                                .put("community", "campus-ro")
                                .put("timeoutMs", 700)
                                .put("retries", 0)
                                .put("async", false);

                            Future<JsonObject> f1 = requestJson(client, HttpMethod.POST, testPort, "/api/v1/scanner/ping", slowPing);
                            Promise<JsonObject> delayedPromise = Promise.promise();
                            vertx.setTimer(250, tId ->
                                requestJson(client, HttpMethod.POST, testPort, "/api/v1/scanner/ping", slowPing)
                                    .onComplete(delayedPromise)
                            );

                            CompositeFuture.all(f1, delayedPromise.future())
                                .eventually(ar -> {
                                    blackhole.close();
                                    return Future.succeededFuture();
                                })
                                .onComplete(testContext.succeeding(pair -> {
                                    testContext.verify(() -> {
                                        JsonObject b1 = pair.<JsonObject>resultAt(0).getJsonObject("_body");
                                        JsonObject b2 = pair.<JsonObject>resultAt(1).getJsonObject("_body");
                                        assertEquals(b1.getString("jobId"), b2.getString("jobId"));
                                        assertFalse(b1.getBoolean("deduplicated"));
                                        assertTrue(b2.getBoolean("deduplicated"));
                                        long t1 = b1.getLong("executionTimeMs");
                                        long t2 = b2.getLong("executionTimeMs");
                                        assertTrue(t1 >= 600, "Initiator caller time should reflect full scan: " + t1);
                                        assertTrue(t2 < t1 - 150, "Joined caller executionTimeMs (" + t2 + ") should be shorter than initiator (" + t1 + ")");
                                        testContext.completeNow();
                                    });
                                }));
                        } catch (Exception e) {
                            testContext.failNow(e);
                        }
                    }));
            }));
    }
}
