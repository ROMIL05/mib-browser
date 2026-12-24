package com.snmp.browser.verticle.executor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.RequestEnvelope;
import com.snmp.browser.model.ResponseEnvelope;
import com.snmp.browser.model.SnmpError;
import io.vertx.core.AbstractVerticle;
import io.vertx.core.Promise;
import io.vertx.core.eventbus.Message;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

public class GoProcessExecutorVerticle extends AbstractVerticle {

    private static final Logger log = LoggerFactory.getLogger(GoProcessExecutorVerticle.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    private String binaryPath;

    @Override
    public void start(Promise<Void> startPromise) {
        // Resolve Go binary path from configuration or fallback to standard location
        this.binaryPath = config().getString("engine.binary.path");
        if (this.binaryPath == null || this.binaryPath.isBlank()) {
            File localBin = new File("../engine/bin/snmp-engine");
            if (localBin.exists()) {
                this.binaryPath = localBin.getAbsolutePath();
            } else {
                File directBin = new File("engine/bin/snmp-engine");
                if (directBin.exists()) {
                    this.binaryPath = directBin.getAbsolutePath();
                } else {
                    // Try current working directory resolution
                    this.binaryPath = new File(System.getProperty("user.dir"), "engine/bin/snmp-engine").getAbsolutePath();
                }
            }
        }

        log.info("GoProcessExecutorVerticle initialized with binary path: {}", this.binaryPath);

        // Register Event Bus consumer for on-demand short-lived execution (including periodic graphing ticks)
        vertx.eventBus().<JsonObject>consumer(EventBusAddresses.PROCESS_EXECUTE, this::handleExecute);

        startPromise.complete();
    }

    private void handleExecute(Message<JsonObject> message) {
        JsonObject body = message.body();
        if (body == null) {
            message.fail(400, "Request body cannot be null");
            return;
        }

        vertx.<ResponseEnvelope>executeBlocking(promise -> {
            try {
                RequestEnvelope request = mapper.readValue(body.encode(), RequestEnvelope.class);
                log.debug("Dispatching Go engine action={} requestId={} timeoutMs={}",
                    request.getAction(), request.getRequestId(), request.getTimeoutMs());
                ResponseEnvelope response = executeGoProcess(request);
                if ("SUCCESS".equalsIgnoreCase(response.getStatus())) {
                    log.info("Go engine completed action={} requestId={} status={} executionTimeMs={}",
                        request.getAction(), response.getRequestId(), response.getStatus(), response.getExecutionTimeMs());
                } else {
                    SnmpError err = response.getError();
                    log.warn("Go engine returned error action={} requestId={} code={} message={}",
                        request.getAction(), response.getRequestId(),
                        err != null ? err.getCode() : "UNKNOWN",
                        err != null ? err.getMessage() : "Unknown error");
                }
                promise.complete(response);
            } catch (Exception e) {
                log.error("Failed to execute Go process: {}", e.getMessage(), e);
                promise.fail(e);
            }
        }, false, asyncResult -> {
            if (asyncResult.succeeded()) {
                ResponseEnvelope response = asyncResult.result();
                message.reply(JsonObject.mapFrom(response));
            } else {
                ResponseEnvelope errorResp = new ResponseEnvelope(
                    body.getString("requestId", "unknown"),
                    "ERROR",
                    0,
                    null,
                    new SnmpError("EXECUTION_FAILED", asyncResult.cause().getMessage(), null)
                );
                message.reply(JsonObject.mapFrom(errorResp));
            }
        });
    }

    public ResponseEnvelope executeGoProcess(RequestEnvelope request) throws Exception {
        long startTime = System.currentTimeMillis();
        String jsonPayload = mapper.writeValueAsString(request);

        File binFile = new File(this.binaryPath);
        if (!binFile.exists() || !binFile.canExecute()) {
            return new ResponseEnvelope(
                request.getRequestId(),
                "ERROR",
                0,
                null,
                new SnmpError("BINARY_NOT_FOUND", "Go engine binary not found or not executable at: " + this.binaryPath, null)
            );
        }

        ProcessBuilder pb = new ProcessBuilder(this.binaryPath, "--action=EXECUTE");
        pb.redirectErrorStream(true);

        Process process = pb.start();

        // 1. Write request JSON to Go's stdin, then flush & close immediately to send EOF
        try (Writer writer = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8)) {
            writer.write(jsonPayload);
            writer.flush();
        }

        // 2. Drain merged stdout asynchronously so process.waitFor enforces real watchdog deadline
        StringBuilder stdoutOutput = new StringBuilder();
        Thread stdoutReader = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    stdoutOutput.append(line).append("\n");
                }
            } catch (Exception ignored) {
                // Stream closes naturally when process exits or is forcibly destroyed
            }
        }, "go-stdout-drain");
        stdoutReader.setDaemon(true);
        stdoutReader.start();

        // 3. Action-aware watchdog enforcement
        long watchdogMs = computeWatchdogMs(request);
        boolean finished = process.waitFor(watchdogMs, TimeUnit.MILLISECONDS);

        if (!finished) {
            log.warn("Go process exceeded watchdog ({}ms) for action={}. Forcibly killing PID...",
                watchdogMs, request.getAction());
            process.destroyForcibly();
            stdoutReader.join(1000);
            long duration = System.currentTimeMillis() - startTime;
            return new ResponseEnvelope(
                request.getRequestId(),
                "ERROR",
                duration,
                null,
                new SnmpError("SNMP_TIMEOUT", "Operation timed out after " + watchdogMs + "ms in executor watchdog", null)
            );
        }
        stdoutReader.join(2000);

        int exitCode = process.exitValue();
        long executionDuration = System.currentTimeMillis() - startTime;
        String rawOutput = stdoutOutput.toString().trim();

        if (rawOutput.isEmpty()) {
            return new ResponseEnvelope(
                request.getRequestId(),
                "ERROR",
                executionDuration,
                null,
                new SnmpError("EMPTY_OUTPUT", "Go engine exited with code " + exitCode + " but produced no output", null)
            );
        }

        // 4. Deserialize ResponseEnvelope from stdout
        try {
            return mapper.readValue(rawOutput, ResponseEnvelope.class);
        } catch (Exception parseEx) {
            log.error("Failed to parse JSON response from Go engine: {}", rawOutput, parseEx);
            return new ResponseEnvelope(
                request.getRequestId(),
                "ERROR",
                executionDuration,
                null,
                new SnmpError("OUTPUT_PARSE_ERROR", "Failed to parse Go output: " + parseEx.getMessage(), rawOutput)
            );
        }
    }

    private long computeWatchdogMs(RequestEnvelope request) {
        String action = request.getAction();
        if ("SCAN_SUBNET".equals(action) || "PING_RANGE".equals(action)
            || "CHECK_CREDENTIALS".equals(action) || "SNMP_TABLE".equals(action)
            || "SNMP_WALK".equals(action) || "PARSE_MIB".equals(action)) {
            return 120_000L;
        }
        int baseTimeout = request.getTimeoutMs() > 0 ? request.getTimeoutMs() : 3000;
        int retries = Math.max(request.getRetries(), 0);
        return ((long) baseTimeout * (retries + 1)) + 2000L;
    }
}
