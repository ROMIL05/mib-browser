package com.snmp.browser;

import com.snmp.browser.testutil.MockDeviceProfileRepository;
import com.snmp.browser.testutil.MockTrapRepository;
import com.snmp.browser.verticle.config.ConfigVerticle;
import com.snmp.browser.verticle.http.HttpServerVerticle;
import com.snmp.browser.verticle.trap.TrapEngineVerticle;
import io.vertx.core.DeploymentOptions;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.datagram.DatagramSocket;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.HttpServer;
import io.vertx.core.http.WebSocket;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.junit5.VertxExtension;
import io.vertx.junit5.VertxTestContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(VertxExtension.class)
public class TrapSuiteIntegrationTest {

    private static String binaryPath;

    @BeforeAll
    static void setup() {
        File bin = new File("../engine/bin/snmp-engine");
        if (!bin.exists()) {
            bin = new File("engine/bin/snmp-engine");
        }
        assertTrue(bin.exists(), "Go binary must exist at: " + bin.getAbsolutePath());
        binaryPath = bin.getAbsolutePath();
    }

    private int findFreeTcpPort() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private int findFreeUdpPort() throws Exception {
        try (java.net.DatagramSocket s = new java.net.DatagramSocket(0)) {
            return s.getLocalPort();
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

    private Future<Void> waitForListenerRunning(Vertx vertx, HttpClient client, int httpPort, int retriesLeft) {
        Promise<Void> promise = Promise.promise();
        requestJson(client, HttpMethod.GET, httpPort, "/api/v1/traps/listener/status", null)
            .onSuccess(res -> {
                if (Boolean.TRUE.equals(res.getJsonObject("_body").getBoolean("running"))) {
                    promise.complete();
                } else if (retriesLeft <= 0) {
                    promise.fail("Trap listener daemon did not reach running=true in time");
                } else {
                    vertx.setTimer(150, id ->
                        waitForListenerRunning(vertx, client, httpPort, retriesLeft - 1)
                            .onComplete(promise));
                }
            })
            .onFailure(err -> {
                if (retriesLeft <= 0) {
                    promise.fail(err);
                } else {
                    vertx.setTimer(150, id ->
                        waitForListenerRunning(vertx, client, httpPort, retriesLeft - 1)
                            .onComplete(promise));
                }
            });
        return promise.future();
    }

    private void sendV2cLinkDownTrap(int trapPort) throws Exception {
        byte[] packet = buildV2cLinkDownTrapPacket("public");
        try (java.net.DatagramSocket sock = new java.net.DatagramSocket()) {
            DatagramPacket dp = new DatagramPacket(
                packet, packet.length, InetAddress.getByName("127.0.0.1"), trapPort
            );
            sock.send(dp);
        }
    }

    private static byte[] berTlv(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        if (content.length < 128) {
            out.write(content.length);
        } else {
            out.write(0x81);
            out.write(content.length);
        }
        out.writeBytes(content);
        return out.toByteArray();
    }

    private static byte[] berInt(int value) {
        if (value <= 127) {
            return berTlv(0x02, new byte[]{(byte) value});
        }
        return berTlv(0x02, new byte[]{(byte) ((value >> 8) & 0xFF), (byte) (value & 0xFF)});
    }

    private static byte[] berTimeTicks(int value) {
        return berTlv(0x43, new byte[]{(byte) ((value >> 8) & 0xFF), (byte) (value & 0xFF)});
    }

    private static byte[] berConcat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }

    private static byte[] buildV2cLinkDownTrapPacket(String community) {
        byte[] sysUpTimeOid = berTlv(0x06, new byte[]{0x2B, 0x06, 0x01, 0x02, 0x01, 0x01, 0x03, 0x00});
        byte[] snmpTrapOid = berTlv(0x06, new byte[]{0x2B, 0x06, 0x01, 0x06, 0x03, 0x01, 0x01, 0x04, 0x01, 0x00});
        byte[] linkDownOid = berTlv(0x06, new byte[]{0x2B, 0x06, 0x01, 0x06, 0x03, 0x01, 0x01, 0x05, 0x03});
        byte[] ifOperStatusOid = berTlv(0x06, new byte[]{0x2B, 0x06, 0x01, 0x02, 0x01, 0x02, 0x02, 0x01, 0x08, 0x01});

        byte[] vb1 = berTlv(0x30, berConcat(sysUpTimeOid, berTimeTicks(1234)));
        byte[] vb2 = berTlv(0x30, berConcat(snmpTrapOid, linkDownOid));
        byte[] vb3 = berTlv(0x30, berConcat(ifOperStatusOid, berInt(2))); // down(2)

        byte[] varbinds = berTlv(0x30, berConcat(vb1, vb2, vb3));
        byte[] pdu = berTlv(0xA7, berConcat(berInt(42), berInt(0), berInt(0), varbinds));
        return berTlv(0x30, berConcat(
            berInt(1), // SNMPv2c
            berTlv(0x04, community.getBytes(StandardCharsets.UTF_8)),
            pdu
        ));
    }

    @Test
    @DisplayName("P5 Test: End-to-end Trap Ingestion, Profile Matching, /ws/traps, Webhook & Syslog Forwarding")
    void testEndToEndTrapIngestionMatchingWebSocketAndForwarding(Vertx vertx, VertxTestContext testContext) throws Exception {
        int httpPort = findFreeTcpPort();
        int trapPort = findFreeUdpPort();
        int webhookPort = findFreeTcpPort();

        Promise<JsonObject> webhookReceived = Promise.promise();
        AtomicReference<String> webhookAuthHeader = new AtomicReference<>();
        Promise<String> syslogReceived = Promise.promise();
        Promise<JsonObject> wsTrapReceived = Promise.promise();

        // Start lightweight mock Webhook receiver
        HttpServer webhookServer = vertx.createHttpServer().requestHandler(req -> {
            webhookAuthHeader.set(req.getHeader("Authorization"));
            req.bodyHandler(body -> {
                req.response().setStatusCode(200).end("ok");
                webhookReceived.tryComplete(new JsonObject(body.toString()));
            });
        });

        // Start lightweight mock Syslog UDP receiver
        DatagramSocket syslogServer = vertx.createDatagramSocket();
        syslogServer.handler(pkt -> syslogReceived.tryComplete(pkt.data().toString(StandardCharsets.UTF_8)));

        JsonObject config = new JsonObject()
            .put("http.port", httpPort)
            .put("engine.binary.path", binaryPath)
            .put("trap", new JsonObject()
                .put("enabled", true)
                .put("host", "127.0.0.1")
                .put("port", trapPort)
                .put("allowOnlyRegisteredDevices", false));

        DeploymentOptions opts = new DeploymentOptions().setConfig(config);
        MockDeviceProfileRepository deviceRepo = new MockDeviceProfileRepository();
        MockTrapRepository trapRepo = new MockTrapRepository();
        HttpClient client = vertx.createHttpClient();

        Future.all(
            webhookServer.listen(webhookPort, "127.0.0.1"),
            syslogServer.listen(0, "127.0.0.1")
        ).compose(v -> vertx.deployVerticle(new ConfigVerticle(deviceRepo), opts))
         .compose(id -> vertx.deployVerticle(new TrapEngineVerticle(trapRepo), opts))
         .compose(id -> vertx.deployVerticle(new HttpServerVerticle(), opts))
         .compose(id -> waitForListenerRunning(vertx, client, httpPort, 30))
         .compose(v -> {
             // 1. Register device at 127.0.0.1
             JsonObject dev = new JsonObject()
                 .put("name", "Core-Switch-01")
                 .put("host", "127.0.0.1")
                 .put("port", 161)
                 .put("version", "v2c")
                 .put("community", "public");
             return requestJson(client, HttpMethod.POST, httpPort, "/api/v1/connections", dev);
         })
         .compose(devRes -> {
             assertEquals(201, devRes.getInteger("_httpStatus"));
             // 2. Create WEBHOOK forward target with secret auth header
             JsonObject wh = new JsonObject()
                 .put("name", "Ops Webhook")
                 .put("type", "WEBHOOK")
                 .put("endpoint", "http://127.0.0.1:" + webhookPort + "/hooks/snmp")
                 .put("headers", new JsonObject().put("Authorization", "Bearer super-secret-token"));
             return requestJson(client, HttpMethod.POST, httpPort, "/api/v1/trap-forward-targets", wh);
         })
         .compose(whRes -> {
             assertEquals(201, whRes.getInteger("_httpStatus"));
             JsonObject whBody = whRes.getJsonObject("_body");
             // Secret header MUST be masked in API response
             assertEquals("********", whBody.getJsonObject("headers").getString("Authorization"));
             Long whId = whBody.getLong("id");
             assertNotNull(whId);
             assertTrue(whId > 0);

             // 3. Create SYSLOG forward target
             int syslogPort = syslogServer.localAddress().port();
             JsonObject sl = new JsonObject()
                 .put("name", "Central Syslog")
                 .put("type", "SYSLOG")
                 .put("endpoint", "127.0.0.1:" + syslogPort);
             return requestJson(client, HttpMethod.POST, httpPort, "/api/v1/trap-forward-targets", sl)
                 .map(slRes -> new JsonArray().add(whId).add(slRes.getJsonObject("_body").getLong("id")));
         })
         .compose(targetIds -> {
             // 4. Create wildcard Trap Profile matching linkDown/linkUp (1.3.6.1.6.3.1.1.5.*)
             JsonObject profile = new JsonObject()
                 .put("name", "Link State Alerts")
                 .put("trapOid", "1.3.6.1.6.3.1.1.5.*")
                 .put("severity", "CRITICAL")
                 .put("description", "Alerts when an interface transitions up or down")
                 .put("forwardTargetIds", targetIds);
             return requestJson(client, HttpMethod.POST, httpPort, "/api/v1/trap-profiles", profile);
         })
         .compose(profileRes -> {
             assertEquals(201, profileRes.getInteger("_httpStatus"));
             // 5. Connect /ws/traps?severity=CRITICAL
             return client.webSocket(httpPort, "localhost", "/ws/traps?severity=CRITICAL");
         })
         .compose(ws -> {
             Promise<WebSocket> ready = Promise.promise();
             ws.textMessageHandler(text -> {
                 JsonObject frame = new JsonObject(text);
                 if ("CONNECTED".equals(frame.getString("type"))) {
                     ready.tryComplete(ws);
                 } else if ("TRAP".equals(frame.getString("streamType"))) {
                     wsTrapReceived.tryComplete(frame);
                 }
             });
             return ready.future();
         })
         .compose(ws -> {
             // 6. Send real SNMPv2c linkDown UDP trap
             try {
                 sendV2cLinkDownTrap(trapPort);
             } catch (Exception e) {
                 return Future.failedFuture(e);
             }
             return Future.all(
                 wsTrapReceived.future(),
                 webhookReceived.future(),
                 syslogReceived.future()
             ).map(res -> ws);
         })
         .compose(ws -> {
             // Closing WS must NOT stop the always-on daemon!
             ws.close();
             return vertx.timer(200)
                 .compose(v -> requestJson(client, HttpMethod.GET, httpPort, "/api/v1/traps/listener/status", null));
         })
         .compose(statusRes -> {
             testContext.verify(() -> {
                 assertTrue(statusRes.getJsonObject("_body").getBoolean("running"),
                     "Closing WebSocket must never stop the Go LISTEN_TRAPS daemon");
             });
             return requestJson(client, HttpMethod.GET, httpPort, "/api/v1/traps?severity=CRITICAL", null);
         })
         .compose(listRes -> {
             testContext.verify(() -> {
                 JsonObject wsTrap = wsTrapReceived.future().result();
                 assertEquals("127.0.0.1", wsTrap.getString("sourceIp"));
                 assertEquals("Core-Switch-01", wsTrap.getString("deviceName"));
                 assertEquals("1.3.6.1.6.3.1.1.5.3", wsTrap.getString("trapOid"));
                 assertEquals("linkDown", wsTrap.getString("trapName"));
                 assertEquals("CRITICAL", wsTrap.getString("severity"));
                 assertEquals("Link State Alerts", wsTrap.getString("matchedProfileName"));
                 assertFalse(wsTrap.getBoolean("isInform", true));

                 JsonObject whTrap = webhookReceived.future().result();
                 assertEquals("1.3.6.1.6.3.1.1.5.3", whTrap.getString("trapOid"));
                 assertEquals("Bearer super-secret-token", webhookAuthHeader.get());

                 String slMsg = syslogReceived.future().result();
                 assertTrue(slMsg.contains("snmp-mib-browser: [CRITICAL] trap=linkDown"), "Unexpected syslog: " + slMsg);
                 assertTrue(slMsg.contains("device=Core-Switch-01(127.0.0.1)"), "Unexpected syslog: " + slMsg);

                 JsonArray traps = listRes.getJsonObject("_body").getJsonArray("traps");
                 assertEquals(1, traps.size());
                 assertEquals(2, traps.getJsonObject(0).getInteger("forwardedCount"));
             });
             // 7. Stop listener explicitly via API and verify
             return requestJson(client, HttpMethod.POST, httpPort, "/api/v1/traps/listener/stop", null);
         })
         .onComplete(testContext.succeeding(stopRes -> {
             testContext.verify(() -> {
                 assertFalse(stopRes.getJsonObject("_body").getBoolean("running"));
             });
             webhookServer.close();
             syslogServer.close();
             testContext.completeNow();
         }));
    }

    @Test
    @DisplayName("P5 Test: allowOnlyRegisteredDevices Drops Unregistered Traps and Tracks Counter")
    void testAllowOnlyRegisteredDevicesDropsUnregisteredTrap(Vertx vertx, VertxTestContext testContext) throws Exception {
        int httpPort = findFreeTcpPort();
        int trapPort = findFreeUdpPort();

        JsonObject config = new JsonObject()
            .put("http.port", httpPort)
            .put("engine.binary.path", binaryPath)
            .put("trap", new JsonObject()
                .put("enabled", true)
                .put("host", "127.0.0.1")
                .put("port", trapPort)
                .put("allowOnlyRegisteredDevices", true));

        DeploymentOptions opts = new DeploymentOptions().setConfig(config);
        MockDeviceProfileRepository deviceRepo = new MockDeviceProfileRepository();
        MockTrapRepository trapRepo = new MockTrapRepository();
        HttpClient client = vertx.createHttpClient();

        vertx.deployVerticle(new ConfigVerticle(deviceRepo), opts)
            .compose(id -> vertx.deployVerticle(new TrapEngineVerticle(trapRepo), opts))
            .compose(id -> vertx.deployVerticle(new HttpServerVerticle(), opts))
            .compose(id -> waitForListenerRunning(vertx, client, httpPort, 30))
            .compose(v -> {
                try {
                    sendV2cLinkDownTrap(trapPort);
                } catch (Exception e) {
                    return Future.failedFuture(e);
                }
                return vertx.timer(400);
            })
            .compose(v -> requestJson(client, HttpMethod.GET, httpPort, "/api/v1/traps/listener/status", null))
            .compose(statusRes -> {
                testContext.verify(() -> {
                    JsonObject body = statusRes.getJsonObject("_body");
                    assertTrue(body.getBoolean("allowOnlyRegisteredDevices"));
                    assertEquals(1, body.getLong("droppedUnregisteredCount"));
                    assertEquals(0, body.getLong("receivedCount"));
                });
                // Toggle off live via PUT /api/v1/traps/listener/config and re-send
                return requestJson(client, HttpMethod.PUT, httpPort, "/api/v1/traps/listener/config",
                    new JsonObject().put("allowOnlyRegisteredDevices", false));
            })
            .compose(cfgRes -> {
                testContext.verify(() -> assertFalse(cfgRes.getJsonObject("_body").getBoolean("allowOnlyRegisteredDevices")));
                try {
                    sendV2cLinkDownTrap(trapPort);
                } catch (Exception e) {
                    return Future.failedFuture(e);
                }
                return vertx.timer(400);
            })
            .compose(v -> requestJson(client, HttpMethod.GET, httpPort, "/api/v1/traps", null))
            .compose(listRes -> {
                testContext.verify(() -> {
                    assertEquals(1, listRes.getJsonObject("_body").getInteger("count"));
                });
                return requestJson(client, HttpMethod.POST, httpPort, "/api/v1/traps/listener/stop", null);
            })
            .onComplete(testContext.succeeding(res -> testContext.completeNow()));
    }
}
