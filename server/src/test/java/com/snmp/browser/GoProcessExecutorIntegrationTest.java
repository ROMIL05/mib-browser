package com.snmp.browser;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.RequestEnvelope;
import com.snmp.browser.model.RequestParams;
import com.snmp.browser.model.SnmpTarget;
import com.snmp.browser.testutil.MockSnmpUdpAgent;
import com.snmp.browser.verticle.executor.GoProcessExecutorVerticle;
import io.vertx.core.DeploymentOptions;
import io.vertx.core.Vertx;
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
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(VertxExtension.class)
public class GoProcessExecutorIntegrationTest {

    private static String binaryPath;
    private static MockSnmpUdpAgent mockAgent;

    @BeforeAll
    static void setup() throws Exception {
        File bin = new File("../engine/bin/snmp-engine");
        if (!bin.exists()) {
            bin = new File("engine/bin/snmp-engine");
        }
        assertTrue(bin.exists(), "Go binary must exist before running test: " + bin.getAbsolutePath());
        assertTrue(bin.canExecute(), "Go binary must be executable: " + bin.getAbsolutePath());
        binaryPath = bin.getAbsolutePath();
        mockAgent = new MockSnmpUdpAgent();
    }

    @AfterAll
    static void tearDown() {
        if (mockAgent != null) {
            mockAgent.close();
        }
    }

    @Test
    @DisplayName("P0/P1 Bridge Test: Live SNMP_PING Roundtrip via Stdin/Stdout IPC")
    void testSnmpPingBridgeRoundtrip(Vertx vertx, VertxTestContext testContext) {
        JsonObject config = new JsonObject().put("engine.binary.path", binaryPath);
        DeploymentOptions options = new DeploymentOptions()
            .setWorker(true)
            .setWorkerPoolSize(2)
            .setConfig(config);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), options, testContext.succeeding(id -> {
            String testReqId = "req-test-" + UUID.randomUUID();
            SnmpTarget target = new SnmpTarget("127.0.0.1", mockAgent.getPort(), "v2c", "public", null);
            RequestEnvelope request = new RequestEnvelope(
                testReqId,
                "SNMP_PING",
                3000,
                1,
                target,
                null
            );

            vertx.eventBus().<JsonObject>request(
                EventBusAddresses.PROCESS_EXECUTE,
                JsonObject.mapFrom(request),
                testContext.succeeding(reply -> {
                    testContext.verify(() -> {
                        JsonObject res = reply.body();
                        assertNotNull(res, "Response body should not be null");
                        assertEquals(testReqId, res.getString("requestId"), "Request ID must match");
                        assertEquals("SUCCESS", res.getString("status"), "Status must be SUCCESS");
                        assertNull(res.getJsonObject("error"), "Error should be null");

                        JsonObject data = res.getJsonObject("data");
                        assertNotNull(data, "Data block should be populated");
                        assertTrue(data.getBoolean("reachable"));
                        assertEquals("HEALTHY", data.getString("status"));
                        assertEquals("127.0.0.1", data.getString("targetHost"));
                        assertEquals("Linux Test-Switch 6.8.0", data.getString("sysDescr"));
                        testContext.completeNow();
                    });
                })
            );
        }));
    }

    @Test
    @DisplayName("P1 Bridge Test: Real SNMP_GET with Target & Params Serialization")
    void testSnmpGetActionBridge(Vertx vertx, VertxTestContext testContext) {
        JsonObject config = new JsonObject().put("engine.binary.path", binaryPath);
        DeploymentOptions options = new DeploymentOptions()
            .setWorker(true)
            .setWorkerPoolSize(2)
            .setConfig(config);

        vertx.deployVerticle(new GoProcessExecutorVerticle(), options, testContext.succeeding(id -> {
            String testReqId = "req-get-" + UUID.randomUUID();
            SnmpTarget target = new SnmpTarget("127.0.0.1", mockAgent.getPort(), "v2c", "public", null);
            RequestParams params = new RequestParams(
                List.of("1.3.6.1.2.1.1.1.0", "1.3.6.1.2.1.1.3.0"),
                null, null, null, null, null, null, null
            );
            RequestEnvelope request = new RequestEnvelope(
                testReqId,
                "SNMP_GET",
                2000,
                1,
                target,
                params
            );

            vertx.eventBus().<JsonObject>request(
                EventBusAddresses.PROCESS_EXECUTE,
                JsonObject.mapFrom(request),
                testContext.succeeding(reply -> {
                    testContext.verify(() -> {
                        JsonObject res = reply.body();
                        assertNotNull(res);
                        assertEquals("SUCCESS", res.getString("status"));
                        assertEquals(testReqId, res.getString("requestId"));

                        JsonObject data = res.getJsonObject("data");
                        assertNotNull(data);
                        assertEquals(2, data.getInteger("count"));
                        JsonArray results = data.getJsonArray("results");
                        assertEquals("1.3.6.1.2.1.1.1.0", results.getJsonObject(0).getString("oid"));
                        assertEquals("Linux Test-Switch 6.8.0", results.getJsonObject(0).getString("value"));
                        testContext.completeNow();
                    });
                })
            );
        }));
    }
}
