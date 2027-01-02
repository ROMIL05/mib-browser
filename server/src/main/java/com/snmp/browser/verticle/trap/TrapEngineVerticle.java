package com.snmp.browser.verticle.trap;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.config.DatabaseConfig;
import com.snmp.browser.model.ReceivedTrap;
import com.snmp.browser.model.TrapForwardTarget;
import com.snmp.browser.model.TrapProfile;
import com.snmp.browser.repository.TrapRepository;
import com.snmp.browser.repository.impl.PostgresTrapRepository;
import com.snmp.browser.service.impl.TrapForwarderService;
import com.snmp.browser.service.impl.TrapServiceImpl;
import com.snmp.browser.util.IdParser;
import io.vertx.core.AbstractVerticle;
import io.vertx.core.Promise;
import io.vertx.core.eventbus.Message;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.sqlclient.Pool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Supervises the always-on Go LISTEN_TRAPS daemon (Pipeline 2),
 * wires Event Bus handlers for Trap Viewer, Trap Profiles, and Trap Forwarder,
 * and applies allowOnlyRegisteredDevices filtering with auto-restart watchdog.
 */
public class TrapEngineVerticle extends AbstractVerticle {

    private static final Logger log = LoggerFactory.getLogger(TrapEngineVerticle.class);
    private static final long RESTART_BACKOFF_MS = 3000L;

    private TrapRepository repository;
    private TrapForwarderService forwarder;
    private TrapServiceImpl trapService;

    private String binaryPath;
    private String bindHost = "0.0.0.0";
    private int bindPort = 10162;

    private final AtomicBoolean desiredRunning = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger restartCount = new AtomicInteger(0);
    private volatile Process daemonProcess;
    private volatile long restartTimerId = -1L;
    private volatile String startedAt;

    public TrapEngineVerticle() {}

    public TrapEngineVerticle(TrapRepository repository) {
        this.repository = repository;
    }

    @Override
    public void start(Promise<Void> startPromise) {
        JsonObject trapCfg = config().getJsonObject("trap", new JsonObject());
        boolean enabled = trapCfg.getBoolean("enabled", true);
        this.bindHost = trapCfg.getString("host", "0.0.0.0");
        this.bindPort = trapCfg.getInteger("port", 10162);
        boolean allowOnlyRegistered = trapCfg.getBoolean("allowOnlyRegisteredDevices", false);
        this.binaryPath = resolveBinaryPath();

        if (this.repository == null) {
            JsonObject pgConfig = config().getJsonObject("postgres");
            if (pgConfig == null) {
                startPromise.fail("FATAL: Missing mandatory 'postgres' configuration block for TrapEngineVerticle");
                return;
            }
            Pool pool = DatabaseConfig.createPgPool(vertx, pgConfig);
            this.repository = new PostgresTrapRepository(pool);
        }

        this.forwarder = new TrapForwarderService(vertx);
        this.trapService = new TrapServiceImpl(vertx, this.repository, this.forwarder, allowOnlyRegistered);

        this.repository.init()
            .compose(v -> this.trapService.warmCaches())
            .onSuccess(v -> {
                registerlocalConsumers();
                if (enabled) {
                    startDaemon();
                } else {
                    log.info("TrapEngineVerticle started with listener disabled (trap.enabled=false)");
                }
                log.info("✓ TrapEngineVerticle successfully started (port={}, allowOnlyRegisteredDevices={})",
                    bindPort, allowOnlyRegistered);
                startPromise.complete();
            })
            .onFailure(err -> {
                log.error("FATAL: TrapEngineVerticle failed to initialize: {}", err.getMessage());
                startPromise.fail(err);
            });
    }

    @Override
    public void stop(Promise<Void> stopPromise) {
        stopDaemon();
        if (forwarder != null) {
            forwarder.close();
        }
        if (repository != null) {
            repository.close().onComplete(ar -> stopPromise.complete());
        } else {
            stopPromise.complete();
        }
    }

    private void registerlocalConsumers() {
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_LIST, this::handleListTraps);
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_GET, this::handleGetTrap);
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_CLEAR, this::handleClearTraps);

        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_LISTENER_STATUS, this::handleListenerStatus);
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_LISTENER_START, msg -> {
            startDaemon();
            msg.reply(buildStatusJson());
        });
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_LISTENER_STOP, msg -> {
            stopDaemon();
            msg.reply(buildStatusJson());
        });
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_LISTENER_CONFIG, this::handleListenerConfig);

        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_PROFILE_SAVE, this::handleSaveProfile);
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_PROFILE_LIST, this::handleListProfiles);
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_PROFILE_DELETE, this::handleDeleteProfile);

        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_FORWARD_TARGET_SAVE, this::handleSaveTarget);
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_FORWARD_TARGET_LIST, this::handleListTargets);
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.TRAP_FORWARD_TARGET_DELETE, this::handleDeleteTarget);

        // Immediately invalidate device cache when Connection Manager adds/updates/deletes a device
        vertx.eventBus().<JsonObject>localConsumer(EventBusAddresses.CONFIG_TARGET_CHANGED, msg -> {
            trapService.refreshDeviceCache();
        });
    }

    private synchronized void startDaemon() {
        desiredRunning.set(true);
        if (daemonProcess != null && daemonProcess.isAlive()) {
            return;
        }
        cancelRestartTimer();

        File bin = new File(binaryPath);
        if (!bin.exists() || !bin.canExecute()) {
            log.error("Cannot start Trap Listener daemon: binary not found or not executable at {}", binaryPath);
            return;
        }

        try {
            ProcessBuilder pb = new ProcessBuilder(
                binaryPath,
                "--action=LISTEN_TRAPS",
                "--host=" + bindHost,
                "--port=" + bindPort
            );
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            this.daemonProcess = proc;
            this.startedAt = Instant.now().toString();

            Thread reader = new Thread(() -> consumeDaemonOutput(proc), "go-trap-daemon-" + bindPort);
            reader.setDaemon(true);
            reader.start();
            log.info("Spawned Go LISTEN_TRAPS daemon (pid={}, addr={}:{})", proc.pid(), bindHost, bindPort);
        } catch (Exception e) {
            log.error("Failed to spawn Go LISTEN_TRAPS daemon: {}", e.getMessage(), e);
            scheduleRestartIfNeeded();
        }
    }

    private void consumeDaemonOutput(Process proc) {
        int exitCode = -1;
        try (BufferedReader br = new BufferedReader(
            new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                if (trimmed.startsWith("{")) {
                    try {
                        JsonObject frame = new JsonObject(trimmed);
                        String streamType = frame.getString("streamType");
                        if ("LISTENER_READY".equals(streamType)) {
                            running.set(true);
                            log.info("SNMP Trap Listener READY on {}", frame.getString("address"));
                        } else if ("TRAP".equals(streamType)) {
                            vertx.runOnContext(v -> trapService.processIncomingTrap(frame));
                        }
                    } catch (Exception parseEx) {
                        log.warn("Ignoring malformed trap daemon line: {}", trimmed);
                    }
                } else {
                    log.warn("Go trap daemon stderr/info: {}", trimmed);
                }
            }
            exitCode = proc.waitFor();
        } catch (Exception e) {
            if (desiredRunning.get()) {
                log.warn("Trap daemon reader exited: {}", e.getMessage());
            }
        } finally {
            running.set(false);
            if (this.daemonProcess == proc) {
                this.daemonProcess = null;
            }
            log.info("Go LISTEN_TRAPS daemon exited (exitCode={}, desiredRunning={})", exitCode, desiredRunning.get());
            scheduleRestartIfNeeded();
        }
    }

    private synchronized void stopDaemon() {
        desiredRunning.set(false);
        cancelRestartTimer();
        Process proc = this.daemonProcess;
        this.daemonProcess = null;
        if (proc != null) {
            proc.destroy();
            if (proc.isAlive()) {
                proc.destroyForcibly();
            }
            log.info("Stopped Go LISTEN_TRAPS daemon");
        }
        running.set(false);
    }

    private void scheduleRestartIfNeeded() {
        if (!desiredRunning.get()) {
            return;
        }
        int attempt = restartCount.incrementAndGet();
        log.warn("Scheduling Go LISTEN_TRAPS auto-restart #{} in {}ms", attempt, RESTART_BACKOFF_MS);
        restartTimerId = vertx.setTimer(RESTART_BACKOFF_MS, id -> {
            if (desiredRunning.get()) {
                startDaemon();
            }
        });
    }

    private void cancelRestartTimer() {
        if (restartTimerId >= 0) {
            vertx.cancelTimer(restartTimerId);
            restartTimerId = -1L;
        }
    }

    private JsonObject buildStatusJson() {
        Process proc = this.daemonProcess;
        return new JsonObject()
            .put("running", running.get())
            .put("desiredRunning", desiredRunning.get())
            .put("host", bindHost)
            .put("port", bindPort)
            .put("pid", proc != null && proc.isAlive() ? proc.pid() : null)
            .put("allowOnlyRegisteredDevices", trapService.isAllowOnlyRegisteredDevices())
            .put("receivedCount", trapService.getReceivedCount())
            .put("droppedUnregisteredCount", trapService.getDroppedUnregisteredCount())
            .put("forwardedCount", trapService.getForwardedCount())
            .put("restartCount", restartCount.get())
            .put("startedAt", startedAt)
            .put("lastTrapAt", trapService.getLastTrapAt());
    }

    // --- Event Bus Handlers ---

    private void handleListenerStatus(Message<JsonObject> msg) {
        msg.reply(buildStatusJson());
    }

    private void handleListenerConfig(Message<JsonObject> msg) {
        JsonObject body = msg.body();
        if (body == null || !body.containsKey("allowOnlyRegisteredDevices")) {
            msg.fail(400, "Field 'allowOnlyRegisteredDevices' (boolean) is required");
            return;
        }
        trapService.setAllowOnlyRegisteredDevices(Boolean.TRUE.equals(body.getBoolean("allowOnlyRegisteredDevices")));
        msg.reply(buildStatusJson());
    }

    private void handleListTraps(Message<JsonObject> msg) {
        JsonObject q = msg.body() != null ? msg.body() : new JsonObject();
        trapService.queryTraps(
            q.getString("sourceIp"),
            q.getString("trapOid"),
            q.getString("severity"),
            q.getString("q"),
            q.getInteger("limit", 50),
            q.getInteger("offset", 0)
        ).onSuccess(list -> {
            JsonArray arr = new JsonArray();
            for (ReceivedTrap t : list) {
                arr.add(JsonObject.mapFrom(t));
            }
            msg.reply(new JsonObject().put("traps", arr).put("count", arr.size()));
        }).onFailure(err -> failWithCode(msg, err));
    }

    private void handleGetTrap(Message<JsonObject> msg) {
        Long id;
        try {
            id = IdParser.parseRequired(msg.body() != null ? msg.body().getValue("id") : null, "id");
        } catch (IllegalArgumentException e) {
            msg.fail(400, e.getMessage());
            return;
        }
        trapService.findTrapById(id).onSuccess(trap -> {
            if (trap == null) {
                msg.fail(404, "Trap not found with id: " + id);
            } else {
                msg.reply(JsonObject.mapFrom(trap));
            }
        }).onFailure(err -> failWithCode(msg, err));
    }

    private void handleClearTraps(Message<JsonObject> msg) {
        trapService.clearTraps()
            .onSuccess(count -> msg.reply(new JsonObject().put("deletedCount", count)))
            .onFailure(err -> failWithCode(msg, err));
    }

    private void handleSaveProfile(Message<JsonObject> msg) {
        try {
            TrapProfile p = msg.body().mapTo(TrapProfile.class);
            trapService.saveProfile(p)
                .onSuccess(saved -> msg.reply(JsonObject.mapFrom(saved)))
                .onFailure(err -> failWithCode(msg, err));
        } catch (Exception e) {
            msg.fail(400, "Malformed trap profile payload: " + e.getMessage());
        }
    }

    private void handleListProfiles(Message<JsonObject> msg) {
        trapService.listProfiles().onSuccess(list -> {
            JsonArray arr = new JsonArray();
            for (TrapProfile p : list) {
                arr.add(JsonObject.mapFrom(p));
            }
            msg.reply(new JsonObject().put("profiles", arr).put("count", arr.size()));
        }).onFailure(err -> failWithCode(msg, err));
    }

    private void handleDeleteProfile(Message<JsonObject> msg) {
        Long id;
        try {
            id = IdParser.parseRequired(msg.body() != null ? msg.body().getValue("id") : null, "id");
        } catch (IllegalArgumentException e) {
            msg.fail(400, e.getMessage());
            return;
        }
        trapService.deleteProfile(id).onSuccess(deleted -> {
            if (Boolean.TRUE.equals(deleted)) {
                msg.reply(new JsonObject().put("success", true).put("deletedId", id));
            } else {
                msg.fail(404, "Trap profile not found with id: " + id);
            }
        }).onFailure(err -> failWithCode(msg, err));
    }

    private void handleSaveTarget(Message<JsonObject> msg) {
        try {
            TrapForwardTarget t = msg.body().mapTo(TrapForwardTarget.class);
            trapService.saveForwardTarget(t)
                .onSuccess(saved -> msg.reply(JsonObject.mapFrom(saved)))
                .onFailure(err -> failWithCode(msg, err));
        } catch (Exception e) {
            msg.fail(400, "Malformed trap forward target payload: " + e.getMessage());
        }
    }

    private void handleListTargets(Message<JsonObject> msg) {
        trapService.listForwardTargets().onSuccess(list -> {
            JsonArray arr = new JsonArray();
            for (TrapForwardTarget t : list) {
                arr.add(JsonObject.mapFrom(t));
            }
            msg.reply(new JsonObject().put("targets", arr).put("count", arr.size()));
        }).onFailure(err -> failWithCode(msg, err));
    }

    private void handleDeleteTarget(Message<JsonObject> msg) {
        Long id;
        try {
            id = IdParser.parseRequired(msg.body() != null ? msg.body().getValue("id") : null, "id");
        } catch (IllegalArgumentException e) {
            msg.fail(400, e.getMessage());
            return;
        }
        trapService.deleteForwardTarget(id).onSuccess(deleted -> {
            if (Boolean.TRUE.equals(deleted)) {
                msg.reply(new JsonObject().put("success", true).put("deletedId", id));
            } else {
                msg.fail(404, "Trap forward target not found with id: " + id);
            }
        }).onFailure(err -> failWithCode(msg, err));
    }

    private String resolveBinaryPath() {
        String configured = config().getString("engine.binary.path");
        if (configured != null && !configured.isBlank() && new File(configured).exists()) {
            return new File(configured).getAbsolutePath();
        }
        File parentBin = new File("../engine/bin/snmp-engine");
        if (parentBin.exists()) return parentBin.getAbsolutePath();
        File directBin = new File("engine/bin/snmp-engine");
        if (directBin.exists()) return directBin.getAbsolutePath();
        return new File(System.getProperty("user.dir"), "engine/bin/snmp-engine").getAbsolutePath();
    }

    private void failWithCode(Message<JsonObject> msg, Throwable err) {
        if (err instanceof IllegalArgumentException) {
            msg.fail(400, err.getMessage());
        } else if (err instanceof NoSuchElementException) {
            msg.fail(404, err.getMessage());
        } else {
            msg.fail(500, err.getMessage());
        }
    }
}
