package com.snmp.browser;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.DeviceProfile;
import com.snmp.browser.model.V3Config;
import com.snmp.browser.security.CredentialCipher;
import com.snmp.browser.verticle.config.ConfigVerticle;
import com.snmp.browser.verticle.executor.GoProcessExecutorVerticle;
import com.snmp.browser.verticle.http.HttpServerVerticle;
import com.snmp.browser.testutil.MockDeviceProfileRepository;
import com.snmp.browser.testutil.MockSnmpUdpAgent;
import io.vertx.core.DeploymentOptions;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(VertxExtension.class)
public class ConnectionManagerIntegrationTest {

    private static String binaryPath;
    private static MockSnmpUdpAgent mockAgent;

    @BeforeAll
    static void setupBinaryPath() throws Exception {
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

    @Test
    @DisplayName("Unit Test: AES-GCM-256 Credential Encryption & Decryption")
    void testCredentialCipher() {
        CredentialCipher cipher = new CredentialCipher();
        String plain = "mySecretCommunityString2026!#$";

        String encrypted = cipher.encrypt(plain);
        assertNotNull(encrypted);
        assertTrue(encrypted.startsWith("ENC:"), "Encrypted text must have ENC: prefix");
        assertNotEquals(plain, encrypted);

        String decrypted = cipher.decrypt(encrypted);
        assertEquals(plain, decrypted, "Decrypted text must match original plaintext");
    }

    @Test
    @DisplayName("Integration Test: Event Bus DeviceProfile CRUD & Credential Masking")
    void testConfigVerticleCrud(Vertx vertx, VertxTestContext testContext) {
        JsonObject config = new JsonObject()
            .put("engine.binary.path", binaryPath);

        DeploymentOptions options = new DeploymentOptions().setConfig(config);

        vertx.deployVerticle(new ConfigVerticle(new MockDeviceProfileRepository()), options, testContext.succeeding(id -> {
            // 1. Create Profile with SNMPv2c Community
            JsonObject newProfile = new JsonObject()
                .put("name", "Core-Router-US-East")
                .put("host", "192.168.10.1")
                .put("port", 161)
                .put("version", "v2c")
                .put("community", "SuperSecretCommunity999")
                .put("timeoutMs", 2500)
                .put("retries", 2);

            vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_SAVE, newProfile, testContext.succeeding(saveReply -> {
                JsonObject saved = saveReply.body();
                testContext.verify(() -> {
                    assertNotNull(saved.getLong("id"));
                    assertTrue(saved.getLong("id") > 0);
                    assertEquals("Core-Router-US-East", saved.getString("name"));
                    assertEquals("********", saved.getString("community"), "Community must be masked in save response");
                });

                Long profileId = saved.getLong("id");

                // 2. Fetch Profile by ID (Masked by default)
                vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_GET, new JsonObject().put("id", profileId), testContext.succeeding(getReply -> {
                    JsonObject fetched = getReply.body();
                    testContext.verify(() -> {
                        assertEquals("********", fetched.getString("community"));
                    });

                    // 3. Fetch Profile by ID (Unmasked for internal engine use)
                    vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_GET, new JsonObject().put("id", profileId).put("unmasked", true), testContext.succeeding(unmaskedReply -> {
                        JsonObject unmasked = unmaskedReply.body();
                        testContext.verify(() -> {
                            assertEquals("SuperSecretCommunity999", unmasked.getString("community"), "Internal unmasked request must retrieve true secret");
                        });

                        // 4. List all Profiles
                        vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_LIST, new JsonObject(), testContext.succeeding(listReply -> {
                            JsonObject listRes = listReply.body();
                            testContext.verify(() -> {
                                assertTrue(listRes.getInteger("total") >= 1);
                                JsonArray profiles = listRes.getJsonArray("profiles");
                                assertEquals("********", profiles.getJsonObject(0).getString("community"));
                            });

                            // 5. Delete Profile
                            vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_DELETE, new JsonObject().put("id", profileId), testContext.succeeding(delReply -> {
                                testContext.verify(() -> {
                                    assertTrue(delReply.body().getBoolean("success"));
                                });

                                // 6. Verify 404 on subsequent get
                                vertx.eventBus().<JsonObject>request(EventBusAddresses.CONFIG_TARGET_GET, new JsonObject().put("id", profileId), testContext.failing(err -> {
                                    testContext.verify(() -> {
                                        assertTrue(err.getMessage().contains("not found"));
                                        testContext.completeNow();
                                    });
                                }));
                            }));
                        }));
                    }));
                }));
            }));
        }));
    }

    @Test
    @DisplayName("Integration Test: End-to-End REST APIs & Reachability Probe via Go Engine")
    void testRestApiAndReachabilityProbe(Vertx vertx, VertxTestContext testContext) {
        int testPort = 18080;
        JsonObject config = new JsonObject()
            .put("http.port", testPort)
            .put("engine.binary.path", binaryPath);

        DeploymentOptions executorOpts = new DeploymentOptions().setWorker(true).setConfig(config);
        DeploymentOptions standardOpts = new DeploymentOptions().setConfig(config);

        // Deploy GoProcessExecutorVerticle, ConfigVerticle (with Mock repo for testing), and HttpServerVerticle
        vertx.deployVerticle(new GoProcessExecutorVerticle(), executorOpts)
            .compose(id1 -> vertx.deployVerticle(new ConfigVerticle(new MockDeviceProfileRepository()), standardOpts))
            .compose(id2 -> vertx.deployVerticle(new HttpServerVerticle(), standardOpts))
            .onComplete(testContext.succeeding(res -> {
                HttpClient client = vertx.createHttpClient();

                // 1. Test Health Endpoint
                client.request(HttpMethod.GET, testPort, "localhost", "/api/v1/health")
                    .compose(req -> req.send())
                    .compose(resp -> {
                        assertEquals(200, resp.statusCode());
                        return resp.body();
                    })
                    .compose(body -> {
                        JsonObject health = new JsonObject(body.toString());
                        assertEquals("UP", health.getString("status"));

                        // 2. POST /api/v1/connections (Create Profile)
                        JsonObject payload = new JsonObject()
                            .put("name", "Distribution-Switch-01")
                            .put("host", "127.0.0.1")
                            .put("port", mockAgent.getPort())
                            .put("version", "v2c")
                            .put("community", "public")
                            .put("timeoutMs", 2000);

                        return client.request(HttpMethod.POST, testPort, "localhost", "/api/v1/connections")
                            .compose(req -> {
                                req.putHeader("Content-Type", "application/json");
                                return req.send(Buffer.buffer(payload.encode()));
                            });
                    })
                    .compose(resp -> {
                        assertEquals(201, resp.statusCode());
                        return resp.body();
                    })
                    .compose(body -> {
                        JsonObject saved = new JsonObject(body.toString());
                        Long profileId = saved.getLong("id");
                        assertNotNull(profileId);
                        assertTrue(profileId > 0);
                        assertEquals("********", saved.getString("community"));

                        // 3. POST /api/v1/connections/:id/test (Reachability probe through Go binary)
                        return client.request(HttpMethod.POST, testPort, "localhost", "/api/v1/connections/" + profileId + "/test")
                            .compose(req -> req.send());
                    })
                    .compose(resp -> {
                        assertEquals(200, resp.statusCode());
                        return resp.body();
                    })
                    .onComplete(testContext.succeeding(body -> {
                        testContext.verify(() -> {
                            JsonObject probeResult = new JsonObject(body.toString());
                            assertEquals("SUCCESS", probeResult.getString("status"));
                            JsonObject data = probeResult.getJsonObject("data");
                            assertNotNull(data);
                            assertTrue(data.getBoolean("reachable"));
                            assertEquals("HEALTHY", data.getString("status"));
                            assertEquals("127.0.0.1", data.getString("targetHost"));
                            testContext.completeNow();
                        });
                    }));
            }));
    }
}
