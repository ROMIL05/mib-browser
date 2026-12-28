# SNMP MIB Browser

**SNMP MIB Browser** module built for network engineers and NOC teams to configure SNMP device profiles, browse MIB trees, execute SNMPv1/v2c/v3 operations, inspect structured tables, monitor live telemetry graphs, scan authorized IP ranges, and process asynchronous SNMP Traps and Informs.

---

## Architecture & Flow

```
Client → Vue.js → Vert.x Backend → Go SNMP Engine → Network Devices
```

* **Vert.x Backend (`server/`):** Handles REST/WebSocket API requests (`/ws/polling`, `/ws/traps`), connection configuration management (with `CONFIG_TARGET_CHANGED` cache sync), AES-GCM credential protection, PostgreSQL persistence, periodic graphing orchestration (`vertx.setPeriodic` with a minimum interval guardrail, default `10s`, min `5s`, and counter delta/rate calculation), Trap Profile matching, `allowOnlyRegisteredDevices` filtering, async Webhook/Syslog trap forwarding, and Go engine process supervision.
* **Go SNMP Engine (`engine/`):** Executes stateless, short-lived native SNMP operations (`gosnmp`) and MIB processing (`gomib`) on demand—including each periodic graphing `SNMP_GET` tick and bulk range scanning—plus an always-on `LISTEN_TRAPS` UDP daemon (default non-root port `10162`) for SNMPv1/v2c Traps and Informs.

### Default Ports & Configuration (`conf/application.json`)

* **HTTP & WebSocket Gateway:** `8085` (`/api/v1/*`, `/ws/polling`, `/ws/traps`)
* **SNMP Trap Listener (UDP):** `0.0.0.0:10162` (`trap.enabled`, `trap.host`, `trap.port`, `trap.allowOnlyRegisteredDevices`)
* **PostgreSQL:** `localhost:5432/mibrowser`

> **Note:** Upstream `gosnmp`'s `TrapListener` has known reliability caveats for SNMPv3 traps; SNMPv1 Traps, SNMPv2c Traps, and SNMPv2c Informs (with automatic ACK) are verified end-to-end.

### Technology Stack

* **Frontend:** Vue.js
* **Backend:** Java (Eclipse Vert.x, PostgreSQL)
* **SNMP Engine & MIB Processing:** Go (`github.com/gosnmp/gosnmp`, `github.com/golangsnmp/gomib`)
* **Communication:** HTTP/REST for request-response operations and WebSockets for live updates *(ZeroMQ evaluated for asynchronous messaging where required)*

---

## Features (13 Backend Modules Implemented)

> Backend (`server/` + `engine/`) implements all 13 modules with automated Go and Java integration tests. Vue.js frontend is next.

1. **Connection Manager:** Device connection configuration and credential profiles (SNMPv1, v2c, v3)
2. **MIB File Manager:** Upload, validate, organize, and manage MIB files
3. **MIB Explorer / OID Browser:** Explore OID tree, search symbols, and inspect definitions
4. **SNMP Operations:** Execute `GET`, `GETNEXT`, `GETBULK`, `WALK`, and `SET`
5. **SNMP Table Viewer:** Display SNMP tables in structured form with filtering, sorting, and search
6. **SNMP Graphing:** Visualize numeric OID values over time
7. **SNMP Trap Viewer:** View, filter, and inspect received traps
8. **MIB Scanner:** Scan authorized IP ranges and check selected OIDs / OID groups
9. **SNMP Ping:** Test SNMP reachability and credentials for a device or IP range
10. **SNMP Community/Credentials Checker:** Validate credentials against an IP or IP range
11. **SNMP Trap Profiles:** Configure trap OIDs, descriptions, and matching rules
12. **SNMP Trap Listener:** Receive incoming SNMP Traps and Informs
13. **SNMP Trap Forwarder:** Forward matching traps to configured destinations