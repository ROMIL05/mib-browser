package com.snmp.browser.bus;

/**
 * Central registry of Vert.x Distributed Event Bus addresses.
 * All domain verticles communicate strictly via these decoupled topics.
 */
public final class EventBusAddresses {

    private EventBusAddresses() {
        // Prevent instantiation
    }

    // Go Engine Process Execution (Worker Verticle)
    public static final String PROCESS_EXECUTE = "snmp.engine.process.execute";
    public static final String PROCESS_STREAM_START = "snmp.engine.process.stream.start";
    public static final String PROCESS_STREAM_STOP = "snmp.engine.process.stream.stop";

    // Polling & Live Graphing
    public static final String POLLING_SUBSCRIBE = "snmp.polling.subscribe";
    public static final String POLLING_UNSUBSCRIBE = "snmp.polling.unsubscribe";

    // Device Configurations & Profiles
    public static final String CONFIG_TARGET_SAVE = "snmp.config.target.save";
    public static final String CONFIG_TARGET_GET = "snmp.config.target.get";
    public static final String CONFIG_TARGET_LIST = "snmp.config.target.list";
    public static final String CONFIG_TARGET_DELETE = "snmp.config.target.delete";
    public static final String CONFIG_TARGET_TEST = "snmp.config.target.test";

    // MIB Operations & Resolution
    public static final String MIB_SEARCH = "snmp.mib.search";
    public static final String MIB_RESOLVE_OID = "snmp.mib.resolve.oid";
    public static final String MIB_RESOLVE_NAME = "snmp.mib.resolve.name";
    public static final String MIB_UPLOAD = "snmp.mib.upload";
    public static final String MIB_LIST = "snmp.mib.list";
    public static final String MIB_DELETE = "snmp.mib.delete";
    public static final String MIB_TREE = "snmp.mib.tree";

    // Core SNMP Operations
    public static final String SNMP_TABLE = "snmp.operation.table";

    // Subnet Discovery Scanner
    public static final String SCANNER_START = "snmp.scanner.start";
    public static final String SCANNER_STATUS = "snmp.scanner.status";
    public static final String SCANNER_CREDENTIALS = "snmp.scanner.credentials";
    public static final String SCANNER_JOBS_LIST = "snmp.scanner.jobs.list";

    // SNMP Traps & Informs
    public static final String TRAP_INCOMING_STREAM = "snmp.trap.incoming.stream";
    public static final String TRAP_FORWARD = "snmp.trap.forward";
}
