# SNMP MIB Browser

**SNMP MIB Browser** module built for network engineers and NOC teams to configure SNMP device profiles, browse MIB trees, execute SNMPv1/v2c/v3 operations, inspect structured tables, monitor live telemetry graphs, scan authorized IP ranges, and process asynchronous SNMP Traps and Informs.

---

## Architecture & Flow

```
Client → Vue.js → Vert.x Backend → Go SNMP Engine → Network Devices
```

* **Vert.x Backend (`server/`):** Handles REST/WebSocket API requests, connection configuration management, AES-GCM credential protection, PostgreSQL persistence, periodic graphing orchestration (`vertx.setPeriodic` with a minimum interval guardrail, default `10s`, min `5s`, and counter delta/rate calculation), and Go engine process supervision.
* **Go SNMP Engine (`engine/`):** Executes stateless, short-lived native SNMP operations (`gosnmp`) and MIB processing (`gomib`) on demand—including each periodic graphing `SNMP_GET` tick and bulk range scanning—plus a persistent daemon workflow reserved for SNMP Trap listening.

### Technology Stack

* **Frontend:** Vue.js
* **Backend:** Java (Eclipse Vert.x, PostgreSQL)
* **SNMP Engine & MIB Processing:** Go (`github.com/gosnmp/gosnmp`, `github.com/golangsnmp/gomib`)
* **Communication:** HTTP/REST for request-response operations and WebSockets for live updates *(ZeroMQ evaluated for asynchronous messaging where required)*

---

## Planned Features (13 Modules)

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