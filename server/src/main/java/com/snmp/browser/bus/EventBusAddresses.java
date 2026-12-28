package com.snmp.browser.bus;

public final class EventBusAddresses {

    private EventBusAddresses() {
        // Prevent instantiation
    }

    // Go Engine Process Execution (Worker Verticle)
    public static final String PROCESS_EXECUTE = "snmp.engine.process.execute";

    // Polling & Live Graphing
    public static final String POLLING_SUBSCRIBE = "snmp.polling.subscribe";
    public static final String POLLING_UNSUBSCRIBE = "snmp.polling.unsubscribe";
    public static final String POLLING_LIST = "snmp.polling.list";
    public static final String POLLING_SAMPLES = "snmp.polling.samples";

    // Device Configurations & Profiles
    public static final String CONFIG_TARGET_SAVE = "snmp.config.target.save";
    public static final String CONFIG_TARGET_GET = "snmp.config.target.get";
    public static final String CONFIG_TARGET_LIST = "snmp.config.target.list";
    public static final String CONFIG_TARGET_DELETE = "snmp.config.target.delete";
    public static final String CONFIG_TARGET_TEST = "snmp.config.target.test";
    public static final String CONFIG_TARGET_CHANGED = "snmp.config.target.changed";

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
    public static final String TRAP_LIST = "snmp.trap.list";
    public static final String TRAP_GET = "snmp.trap.get";
    public static final String TRAP_CLEAR = "snmp.trap.clear";
    public static final String TRAP_LISTENER_STATUS = "snmp.trap.listener.status";
    public static final String TRAP_LISTENER_START = "snmp.trap.listener.start";
    public static final String TRAP_LISTENER_STOP = "snmp.trap.listener.stop";
    public static final String TRAP_LISTENER_CONFIG = "snmp.trap.listener.config";
    public static final String TRAP_PROFILE_SAVE = "snmp.trap.profile.save";
    public static final String TRAP_PROFILE_LIST = "snmp.trap.profile.list";
    public static final String TRAP_PROFILE_DELETE = "snmp.trap.profile.delete";
    public static final String TRAP_FORWARD_TARGET_SAVE = "snmp.trap.forward.target.save";
    public static final String TRAP_FORWARD_TARGET_LIST = "snmp.trap.forward.target.list";
    public static final String TRAP_FORWARD_TARGET_DELETE = "snmp.trap.forward.target.delete";
}
