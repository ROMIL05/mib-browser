package com.snmp.browser.util;

import io.vertx.core.json.JsonObject;

import java.lang.management.ManagementFactory;

/**
 * Computes dynamic, system-resource-aware Go worker concurrency and timeout budgets
 * for network discovery operations inside Vert.x so frontend clients never manage low-level tuning.
 */
public final class AdaptiveScanPlanner {

    private static final int MIN_CONCURRENCY = 16;
    private static final int MAX_PING_CONCURRENCY = 512;
    private static final int MAX_SCAN_CONCURRENCY = 256;
    private static final int DEFAULT_PING_TIMEOUT_MS = 500;
    private static final int DEFAULT_SCAN_TIMEOUT_MS = 800;

    private AdaptiveScanPlanner() {}

    /**
     * Enterprise JavaBean representing a calculated scan execution resource plan.
     */
    public static class ScanPlan {
        private int concurrency;
        private int timeoutMs;
        private int cpuCores;
        private int activeScans;
        private int heapUsagePercent;
        private double loadAverage;

        public ScanPlan() {}

        public int getConcurrency() { return concurrency; }
        public void setConcurrency(int concurrency) { this.concurrency = concurrency; }

        public int getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }

        public int getCpuCores() { return cpuCores; }
        public void setCpuCores(int cpuCores) { this.cpuCores = cpuCores; }

        public int getActiveScans() { return activeScans; }
        public void setActiveScans(int activeScans) { this.activeScans = activeScans; }

        public int getHeapUsagePercent() { return heapUsagePercent; }
        public void setHeapUsagePercent(int heapUsagePercent) { this.heapUsagePercent = heapUsagePercent; }

        public double getLoadAverage() { return loadAverage; }
        public void setLoadAverage(double loadAverage) { this.loadAverage = loadAverage; }

        public JsonObject toJson() {
            return new JsonObject()
                .put("concurrency", concurrency)
                .put("timeoutMs", timeoutMs)
                .put("cpuCores", cpuCores)
                .put("activeScans", activeScans)
                .put("heapUsagePercent", heapUsagePercent)
                .put("loadAverage", loadAverage);
        }
    }

    public static ScanPlan computePlan(
        JsonObject scannerConfig,
        boolean lightweightSweep,
        int activeConcurrentScans,
        Integer requestedTimeoutMs
    ) {
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        double loadAvg = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();

        Runtime rt = Runtime.getRuntime();
        long maxMem = rt.maxMemory() > 0 && rt.maxMemory() < Long.MAX_VALUE ? rt.maxMemory() : rt.totalMemory();
        long usedMem = rt.totalMemory() - rt.freeMemory();
        double heapRatio = maxMem > 0 ? Math.min(1.0, Math.max(0.0, (double) usedMem / maxMem)) : 0.0;

        int configuredGlobalBudget = scannerConfig != null
            ? scannerConfig.getInteger("maxGlobalSockets", Math.min(512, Math.max(256, cores * 48)))
            : Math.min(512, Math.max(256, cores * 48));

        double loadFactor = computeLoadFactor(loadAvg, cores);
        double memFactor = computeMemoryFactor(heapRatio);
        double modeWeight = lightweightSweep ? 1.0 : 0.75;

        int concurrentCount = Math.max(1, activeConcurrentScans + 1);
        double scaledBudget = configuredGlobalBudget * loadFactor * memFactor * modeWeight;
        int perScanConcurrency = (int) Math.round(scaledBudget / concurrentCount);

        int maxCap = lightweightSweep ? MAX_PING_CONCURRENCY : MAX_SCAN_CONCURRENCY;
        int finalConcurrency = Math.max(MIN_CONCURRENCY, Math.min(maxCap, perScanConcurrency));

        int baseTimeout = resolveBaseTimeout(scannerConfig, lightweightSweep);
        int finalTimeout = computeTimeout(baseTimeout, requestedTimeoutMs, loadAvg, cores);

        ScanPlan plan = new ScanPlan();
        plan.setConcurrency(finalConcurrency);
        plan.setTimeoutMs(finalTimeout);
        plan.setCpuCores(cores);
        plan.setActiveScans(activeConcurrentScans);
        plan.setHeapUsagePercent((int) Math.round(heapRatio * 100.0));
        plan.setLoadAverage(loadAvg >= 0 ? Math.round(loadAvg * 100.0) / 100.0 : -1.0);
        return plan;
    }

    private static double computeLoadFactor(double loadAvg, int cores) {
        if (loadAvg < 0) {
            return 1.0;
        }
        double ratio = loadAvg / cores;
        if (ratio > 1.5) {
            return 0.40;
        }
        if (ratio > 0.9) {
            return 0.70;
        }
        return 1.0;
    }

    private static double computeMemoryFactor(double heapRatio) {
        if (heapRatio > 0.85) {
            return 0.50;
        }
        if (heapRatio > 0.70) {
            return 0.75;
        }
        return 1.0;
    }

    private static int resolveBaseTimeout(JsonObject cfg, boolean lightweightSweep) {
        if (cfg != null) {
            String key = lightweightSweep ? "pingTimeoutMs" : "scanTimeoutMs";
            Integer val = cfg.getInteger(key);
            if (val != null && val > 0) {
                return val;
            }
        }
        return lightweightSweep ? DEFAULT_PING_TIMEOUT_MS : DEFAULT_SCAN_TIMEOUT_MS;
    }

    private static int computeTimeout(int baseTimeout, Integer requestedTimeoutMs, double loadAvg, int cores) {
        if (requestedTimeoutMs != null && requestedTimeoutMs > 0) {
            return Math.max(200, Math.min(10_000, requestedTimeoutMs));
        }
        // Slightly widen timeout under high CPU saturation to prevent scheduler jitter false-timeouts
        if (loadAvg > cores * 1.2) {
            return Math.min(2000, (int) Math.round(baseTimeout * 1.3));
        }
        return baseTimeout;
    }
}
