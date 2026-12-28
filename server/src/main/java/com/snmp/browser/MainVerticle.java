package com.snmp.browser;

import com.snmp.browser.verticle.config.ConfigVerticle;
import com.snmp.browser.verticle.executor.GoProcessExecutorVerticle;
import com.snmp.browser.verticle.http.HttpServerVerticle;
import com.snmp.browser.verticle.mib.MibVerticle;
import com.snmp.browser.verticle.polling.PollingVerticle;
import com.snmp.browser.verticle.scanner.ScannerVerticle;
import com.snmp.browser.verticle.trap.TrapEngineVerticle;
import io.vertx.core.AbstractVerticle;
import io.vertx.core.DeploymentOptions;
import io.vertx.core.Promise;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MainVerticle extends AbstractVerticle
{
    private static final Logger log = LoggerFactory.getLogger(MainVerticle.class);

    @Override
    public void start(Promise<Void> startPromise)
    {
        log.info("Starting SNMP MIB Browser Reactive Server...");

        DeploymentOptions executorOptions = new DeploymentOptions()
                .setWorker(true)
                .setWorkerPoolSize(10)
                .setWorkerPoolName("snmp-go-worker-pool")
                .setConfig(config());

        DeploymentOptions standardOptions = new DeploymentOptions()
                .setConfig(config());

        vertx.deployVerticle(GoProcessExecutorVerticle.class.getName(), executorOptions)
                .compose(id -> {
                    log.info("GoProcessExecutorVerticle deployed [{}]", id);
                    return vertx.deployVerticle(ConfigVerticle.class.getName(), standardOptions);
                })
                .compose(id -> {
                    log.info("ConfigVerticle deployed [{}]", id);
                    return vertx.deployVerticle(MibVerticle.class.getName(), standardOptions);
                })
                .compose(id -> {
                    log.info("MibVerticle deployed [{}]", id);
                    return vertx.deployVerticle(ScannerVerticle.class.getName(), standardOptions);
                })
                .compose(id -> {
                    log.info("ScannerVerticle deployed [{}]", id);
                    return vertx.deployVerticle(PollingVerticle.class.getName(), standardOptions);
                })
                .compose(id -> {
                    log.info("PollingVerticle deployed [{}]", id);
                    return vertx.deployVerticle(TrapEngineVerticle.class.getName(), standardOptions);
                })
                .compose(id -> {
                    log.info("TrapEngineVerticle deployed [{}]", id);
                    return vertx.deployVerticle(HttpServerVerticle.class.getName(), standardOptions);
                })
                .onSuccess(id -> {
                    log.info("HttpServerVerticle deployed [{}]", id);
                    log.info(" REST Gateway: http://localhost:{}", config().getInteger("http.port", 8080));
                    startPromise.complete();
                })
                .onFailure(err -> {
                    log.error("Fatal failure during verticle deployment sequence", err);
                    startPromise.fail(err);
                });
    }

}
