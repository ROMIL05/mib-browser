package com.snmp.browser.service.impl;

import com.snmp.browser.model.ReceivedTrap;
import com.snmp.browser.model.TrapForwardTarget;
import io.vertx.core.CompositeFuture;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.datagram.DatagramSocket;
import io.vertx.core.http.HttpClient;
import io.vertx.core.http.HttpClientOptions;
import io.vertx.core.http.HttpMethod;
import io.vertx.core.http.RequestOptions;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class TrapForwarderService {

    private static final Logger log = LoggerFactory.getLogger(TrapForwarderService.class);
    private static final DateTimeFormatter SYSLOG_TS =
        DateTimeFormatter.ofPattern("MMM dd HH:mm:ss", Locale.ENGLISH).withZone(ZoneId.systemDefault());

    private final Vertx vertx;
    private final HttpClient httpClient;
    private final DatagramSocket udpSocket;

    public TrapForwarderService(Vertx vertx) {
        this.vertx = vertx;
        this.httpClient = vertx.createHttpClient(new HttpClientOptions()
            .setConnectTimeout(3000)
            .setIdleTimeout(5));
        this.udpSocket = vertx.createDatagramSocket();
    }

    public Future<Integer> forward(ReceivedTrap trap, List<TrapForwardTarget> targets) {
        if (targets == null || targets.isEmpty()) {
            return Future.succeededFuture(0);
        }

        List<Future> attempts = new ArrayList<>(targets.size());
        for (TrapForwardTarget target : targets) {
            if (!target.isEnabled()) {
                continue;
            }
            String type = target.getType() != null ? target.getType().toUpperCase(Locale.ROOT) : "";
            Future<Boolean> f = switch (type) {
                case "WEBHOOK" -> sendWebhook(trap, target);
                case "SYSLOG" -> sendSyslog(trap, target);
                default -> {
                    log.warn("Unsupported trap forward target type '{}' for target [{}]", type, target.getName());
                    yield Future.succeededFuture(false);
                }
            };
            attempts.add(f);
        }

        if (attempts.isEmpty()) {
            return Future.succeededFuture(0);
        }

        return CompositeFuture.join(attempts).map(cf -> {
            int ok = 0;
            for (int i = 0; i < cf.size(); i++) {
                if (cf.succeeded(i) && Boolean.TRUE.equals(cf.resultAt(i))) {
                    ok++;
                }
            }
            return ok;
        });
    }

    private Future<Boolean> sendWebhook(ReceivedTrap trap, TrapForwardTarget target) {
        URI uri;
        try {
            uri = URI.create(target.getEndpoint().trim());
        } catch (Exception e) {
            log.warn("Invalid webhook URL '{}' on target [{}]", target.getEndpoint(), target.getName());
            return Future.succeededFuture(false);
        }

        boolean ssl = "https".equalsIgnoreCase(uri.getScheme());
        int port = uri.getPort() > 0 ? uri.getPort() : (ssl ? 443 : 80);
        String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty()) ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null && !uri.getRawQuery().isEmpty()) {
            path += "?" + uri.getRawQuery();
        }

        RequestOptions opts = new RequestOptions()
            .setHost(uri.getHost())
            .setPort(port)
            .setSsl(ssl)
            .setURI(path)
            .setMethod(HttpMethod.POST)
            .setTimeout(5000);

        Buffer payload = Buffer.buffer(JsonObject.mapFrom(trap).encode());
        return httpClient.request(opts)
            .compose(req -> {
                req.putHeader("Content-Type", "application/json");
                if (target.getHeaders() != null) {
                    for (Map.Entry<String, String> h : target.getHeaders().entrySet()) {
                        if (h.getKey() != null && h.getValue() != null) {
                            req.putHeader(h.getKey(), h.getValue());
                        }
                    }
                }
                return req.send(payload);
            })
            .map(resp -> {
                boolean ok = resp.statusCode() >= 200 && resp.statusCode() < 300;
                if (ok) {
                    log.info("Forwarded trap [{}] to WEBHOOK '{}' (HTTP {})", trap.getId(), target.getName(), resp.statusCode());
                } else {
                    log.warn("Webhook '{}' rejected trap [{}] with HTTP {}", target.getName(), trap.getId(), resp.statusCode());
                }
                return ok;
            })
            .recover(err -> {
                log.warn("Failed to forward trap [{}] to WEBHOOK '{}': {}", trap.getId(), target.getName(), err.getMessage());
                return Future.succeededFuture(false);
            });
    }

    private Future<Boolean> sendSyslog(ReceivedTrap trap, TrapForwardTarget target) {
        String endpoint = target.getEndpoint() != null ? target.getEndpoint().trim() : "";
        String[] parts = endpoint.split(":");
        String host = parts[0];
        int parsedPort = 514;
        if (parts.length == 2) {
            try {
                parsedPort = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) {}
        }
        final int targetPort = parsedPort;

        int pri = computeSyslogPriority(trap.getSeverity());
        String ts = SYSLOG_TS.format(trap.getReceivedAt());
        String label = trap.getDeviceName() != null && !trap.getDeviceName().isBlank()
            ? trap.getDeviceName() + "(" + trap.getSourceIp() + ")"
            : trap.getSourceIp();
        String msg = String.format("<%d>%s %s snmp-mib-browser: [%s] trap=%s oid=%s version=%s inform=%s",
            pri, ts, trap.getSourceIp(),
            trap.getSeverity(),
            trap.getTrapName() != null ? trap.getTrapName() : "unknown",
            trap.getTrapOid() != null ? trap.getTrapOid() : "",
            trap.getVersion(),
            trap.isInform()) + " device=" + label;

        Promise<Boolean> promise = Promise.promise();
        udpSocket.send(Buffer.buffer(msg), targetPort, host, ar -> {
            if (ar.succeeded()) {
                log.info("Forwarded trap [{}] to SYSLOG '{}' ({}:{})", trap.getId(), target.getName(), host, targetPort);
                promise.complete(true);
            } else {
                log.warn("Failed to forward trap [{}] to SYSLOG '{}': {}", trap.getId(), target.getName(), ar.cause().getMessage());
                promise.complete(false);
            }
        });
        return promise.future();
    }

    private int computeSyslogPriority(String severity) {
        // Facility 16 (local0 = 16 * 8 = 128) + severity level
        int sev = switch (severity != null ? severity.toUpperCase(Locale.ROOT) : "INFO") {
            case "CRITICAL" -> 2; // Critical
            case "WARNING" -> 4;  // Warning
            default -> 6;         // Informational
        };
        return 128 + sev;
    }

    public void close() {
        httpClient.close();
        udpSocket.close();
    }
}
