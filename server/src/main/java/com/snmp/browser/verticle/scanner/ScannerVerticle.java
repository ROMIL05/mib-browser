package com.snmp.browser.verticle.scanner;

import com.snmp.browser.bus.EventBusAddresses;
import com.snmp.browser.model.ScannerRequest;
import com.snmp.browser.service.ScannerService;
import com.snmp.browser.service.impl.ScannerServiceImpl;
import io.vertx.core.AbstractVerticle;
import io.vertx.core.Promise;
import io.vertx.core.eventbus.Message;
import io.vertx.core.json.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.NoSuchElementException;

/**
 * Vert.x Event Bus Adapter Verticle for MIB Scanner, SNMP Range Ping,
 * and Community/Credential Checker.
 */
public class ScannerVerticle extends AbstractVerticle {

    private static final Logger log = LoggerFactory.getLogger(ScannerVerticle.class);

    private ScannerService scannerService;

    @Override
    public void start(Promise<Void> startPromise) {
        JsonObject scannerConfig = config().getJsonObject("scanner", new JsonObject());
        this.scannerService = new ScannerServiceImpl(vertx, scannerConfig);

        vertx.eventBus().<JsonObject>consumer(EventBusAddresses.SCANNER_START, this::handleScan);
        vertx.eventBus().<JsonObject>consumer(EventBusAddresses.SCANNER_CREDENTIALS, this::handleCheckCredentials);
        vertx.eventBus().<JsonObject>consumer(EventBusAddresses.SCANNER_STATUS, this::handleJobStatus);
        vertx.eventBus().<JsonObject>consumer(EventBusAddresses.SCANNER_JOBS_LIST, this::handleListJobs);

        log.info("✓ ScannerVerticle successfully started");
        startPromise.complete();
    }

    private void handleScan(Message<JsonObject> message) {
        JsonObject body = message.body();
        if (body == null) {
            message.fail(400, "Scanner payload cannot be null");
            return;
        }
        boolean pingMode = body.getBoolean("pingMode", false);
        ScannerRequest request;
        try {
            JsonObject clean = body.copy();
            clean.remove("pingMode");
            request = clean.mapTo(ScannerRequest.class);
        } catch (Exception e) {
            message.fail(400, "Malformed scanner payload: " + e.getMessage());
            return;
        }

        scannerService.scanRange(request, pingMode)
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleCheckCredentials(Message<JsonObject> message) {
        JsonObject body = message.body();
        if (body == null) {
            message.fail(400, "Credential check payload cannot be null");
            return;
        }
        ScannerRequest request;
        try {
            request = body.mapTo(ScannerRequest.class);
        } catch (Exception e) {
            message.fail(400, "Malformed credential check payload: " + e.getMessage());
            return;
        }

        scannerService.checkCredentials(request)
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleJobStatus(Message<JsonObject> message) {
        String jobId = message.body() != null ? message.body().getString("jobId") : null;
        scannerService.getJobStatus(jobId)
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void handleListJobs(Message<JsonObject> message) {
        scannerService.listJobs()
            .onSuccess(message::reply)
            .onFailure(err -> failWithCode(message, err));
    }

    private void failWithCode(Message<JsonObject> message, Throwable err) {
        if (err instanceof IllegalArgumentException) {
            message.fail(400, err.getMessage());
        } else if (err instanceof NoSuchElementException) {
            message.fail(404, err.getMessage());
        } else {
            message.fail(500, err.getMessage());
        }
    }
}
