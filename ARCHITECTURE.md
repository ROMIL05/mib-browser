# Enterprise SNMP MIB Browser: Architecture & Implementation Specification

> **Document Version:** 1.0.0  
> **Status:** APPROVED & LOCKED  
> **System Class:** Enterprise-grade Network Management System (NMS) Module  
> **Primary Maintainers:** Principal Systems Architect & Engineering Team

---

## 1. Executive Summary & System Overview

The **SNMP MIB Browser** is an enterprise-grade network management module engineered for real-time device querying, continuous performance metric streaming, bulk subnet discovery, and 24/7 asynchronous trap monitoring.

### 1.1 Core Problems Solved
1. **Low-Latency SNMP Querying:** Instant execution of SMIv1/SMIv2 operations (`GET`, `GETNEXT`, `GETBULK`, `WALK`, `SET`) without runtime MIB disk parsing overhead.
2. **Resource-Efficient Graphing:** Eliminating fork thrashing when multiple operators poll the same metric simultaneously via backend **Request Grouping**.
3. **Safe High-Concurrency Discovery:** Scanning subnets across thousands of IPs without exhausting operating system file descriptors (`Too many open files`) using **Bounded Worker Pools**.
4. **Reliable Trap Processing:** Non-blocking 24/7 capture of SNMPv1/v2c/v3 Traps and Informs with dynamic rule matching and forwarding.

---

## 2. Core Technology Stack

| Layer | Technology | Version / Libraries | Key Architectural Role |
| :--- | :--- | :--- | :--- |
| **Frontend** | Vue.js 3 | Pinia, Vue Router, ECharts / Chart.js | Single-Page Application (SPA) consuming REST APIs for administrative CRUD and WebSockets for real-time metric/trap streams. |
| **Backend Server** | Java Vert.x | Vert.x 4.x (Reactive / Event Loop) | Reactive event-driven server. Manages connection profiles, MIB indexing/uploading, schedules polling, groups inbound requests, and oversees the Go process lifecycle via non-blocking Worker Verticles. |
| **SNMP Engine** | Golang | Go 1.21+, `gosnmp/gosnmp`, `golangsnmp/gomib` | Native execution engine compiled to a single static binary. Executes SNMP operations, embeds compiled MIB dictionaries, and runs persistent trap listeners. |
| **IPC Protocol** | JSON via OS Pipes | `stdin` (Request) / `stdout` (Response / Stream) | Secure, zero-network-overhead inter-process communication between Vert.x and Go. |

---

## 3. Hybrid Execution Model

To balance low memory footprint, process safety, and long-running streaming needs, the system utilizes a **Two-Pipeline Hybrid Execution Architecture**:

```
+----------------------------------------------------------------------------------------+
|                                    JAVA VERT.X LAYER                                   |
|                                                                                        |
|   +--------------------------+                         +---------------------------+   |
|   | GoProcessExecutorVerticle|                         |    TrapEngineVerticle     |   |
|   |    (Worker Verticle)     |                         |     (Event Loop Verticle) |   |
|   +------------+-------------+                         +-------------+-------------+   |
+----------------|-----------------------------------------------------|-----------------+
                 |                                                     |                  
        ProcessBuilder (On-Demand)                            Long-Running Daemon         
                 |                                                     |                  
+----------------v-----------------------------------------------------v-----------------+
|                                    GOLANG ENGINE                                       |
|                                                                                        |
|  [PIPELINE 1: Short-Lived CLI]                              [PIPELINE 2: Trap Daemon]  |
|  - Spawns per query / scan                                  - Runs 24/7 on boot        |
|  - Reads payload via STDIN                                  - Listens on UDP :162      |
|  - Writes JSON to STDOUT                                    - Emits JSON lines         |
|  - os.Exit(0) immediately                                   - Never exits              |
|                                                                                        |
|  *STREAM_POLL Exception:                                                               |
|   Single process with time.Ticker emitting newline-delimited JSON                      |
|   until Vert.x calls process.destroy()                                                 |
+----------------------------------------------------------------------------------------+
```

### 3.1 Pipeline 1: On-Demand Short-Lived CLI Model
* **Scope:** 12 of the 13 core features (GET, GETNEXT, GETBULK, WALK, SET, Table Viewer, MIB Scanner, Credentials Checker, Ping, MIB Explorer lookups).
* **Execution Flow:**
  1. Vert.x `GoProcessExecutorVerticle` invokes Go via `ProcessBuilder` with `--action=EXECUTE`.
  2. Request parameters (credentials, target IP, port, version, OIDs) are written to the child process's **`stdin`**.
  3. Go unmarshals the JSON request, executes the targeted SNMP operation via `gosnmp`, queries embedded in-memory MIB definitions, writes a single JSON envelope to **`stdout`**, and immediately terminates via `os.Exit(0)`.
  4. Memory, file descriptors, and OS PIDs are instantly reclaimed by the kernel.
* **Streaming Polling Exception (`STREAM_POLL`):**
  * When a user opens a live metric graph, spawning Go every 1–5 seconds causes high CPU overhead.
  * Vert.x spawns a single Go process with `--action=STREAM_POLL`.
  * Go initiates a high-precision `time.Ticker` loop and streams newline-delimited (`\n`) JSON metric objects down `stdout`.
  * The stream continues until Vert.x terminates the session via `process.destroy()`.

### 3.2 Pipeline 2: Persistent Background Daemon
* **Scope:** SNMP Trap Listener & Informs Engine (Feature 12).
* **Execution Flow:**
  1. At application startup, Vert.x boots Go once with `--action=LISTEN_TRAPS --port=162`.
  2. Go binds to UDP port 162 via `gosnmp.NewTrapListener()` and runs continuously.
  3. Every inbound trap or inform packet is parsed, translated through the embedded MIB dictionary (resolving OID to name and enum values), and written as a continuous JSON stream to `stdout`.
  4. Vert.x `TrapEngineVerticle` asynchronously consumes the stream line-by-line, matches against user-defined **Trap Profiles**, persists alerts, and broadcasts to the Vue frontend via WebSockets.

### 3.3 Zero Disk I/O MIB Optimization
* **Problem:** Traditional SNMP browsers parse raw text MIB files from disk upon each execution. In a high-frequency CLI model, parsing thousands of RFC text files triggers catastrophic disk I/O latency.
* **Architectural Solution:**
  * All standard SMIv1/SMIv2 MIBs (RFC1213-MIB, IF-MIB, IP-MIB, TCP-MIB, UDP-MIB, HOST-RESOURCES-MIB, etc.) are pre-compiled into Go binary structures.
  * Baked directly into the binary using Go's `//go:embed` directive.
  * Loaded at runtime using `github.com/golangsnmp/gomib` in `ResolverPermissive` mode.
  * Indexed primarily by **Numeric OID** as an in-memory hash map for $O(1)$ lookup complexity with zero disk reads.

---

## 4. Vert.x Internal Architecture

Vert.x operates on an asynchronous, non-blocking event-loop architecture. Heavy OS process operations are strictly isolated from the event loops.

```
                              +--------------------------+
                              |      Vue.js Client       |
                              +------------+-------------+
                                           |
                              HTTP / REST  |  WebSockets
                                           |
+------------------------------------------v---------------------------------------------+
|                               VERT.X DISTRIBUTED EVENT BUS                             |
|                                                                                        |
|  +-----------------------+   +-----------------------+   +--------------------------+  |
|  |   HttpServerVerticle  |   |   WebSocketVerticle   |   |      ConfigVerticle      |  |
|  |  (REST Endpoint Mgmt) |   |  (Live Stream Broker) |   | (Profile & DB Persistence|  |
|  +-----------+-----------+   +-----------+-----------+   +------------+-------------+  |
|              |                           |                            |                |
|              +--------------------+------+----------------------------+                |
|                                   |                                                    |
|  +--------------------------------v-------------------------------------------------+  |
|  |                                  MibVerticle                                     |  |
|  |       (MIB File Uploads, OID-to-Name Indexing, Search & Hierarchy Resolution)    |  |
|  +--------------------------------+-------------------------------------------------+  |
|                                   |                                                    |
|  +--------------------------------v-------------------------------------------------+  |
|  |                           PollingSchedulerVerticle                               |  |
|  |     [Request Grouping Engine]: ConcurrentHashMap<"DeviceIP#OID", SharedStream>   |  |
|  +--------------------------------+-------------------------------------------------+  |
|                                   |                                                    |
|  +--------------------------------v-------------------------------------------------+  |
|  |                       GoProcessExecutorVerticle (Worker)                         |  |
|  |   - Multi-instance worker pool executing vertx.executeBlocking()                 |  |
|  |   - ProcessBuilder watchdog (Timeout -> process.destroyForcibly())               |  |
|  |   - pipe drain via BufferedReader.readLine() to avoid deadlocks                  |  |
|  +--------------------------------+-------------------------------------------------+  |
|                                   |                                                    |
|  +--------------------------------v-------------------------------------------------+  |
|  |                              TrapEngineVerticle                                  |  |
|  |   - Supervises persistent Trap Daemon stdout                                     |  |
|  |   - Evaluates incoming traps against Trap Profiles & forwards alerts             |  |
|  +----------------------------------------------------------------------------------+  |
+----------------------------------------------------------------------------------------+
```

### 4.1 Verticle Responsibilities

1. **`HttpServerVerticle`:**
   * Exposes RESTful endpoints for connection profiles, single SNMP operations, table requests, discovery triggers, and MIB browsing.
   * Dispatches requests across the Event Bus to backend verticles.

2. **`WebSocketVerticle`:**
   * Manages persistent client WebSocket connections.
   * Handles channel subscriptions (e.g., `sub:metric:192.168.1.1:1.3.6.1.2.1.2.2.1.10.1`, `sub:traps`).
   * Broadcasts live polling updates and incoming trap alerts.

3. **`ConfigVerticle`:**
   * Manages storage for Device Connection Profiles (IP, Port, SNMP version, Credentials/Community, timeouts).
   * Stores user-defined Trap Profiles and Forwarding Destinations.

4. **`MibVerticle`:**
   * Manages MIB file uploads, custom enterprise MIB repository storage, and metadata indexing.
   * Provides high-performance OID-to-Name, Name-to-OID, enum value translation, and MIB tree hierarchy search operations over the Event Bus.
   * Delegates custom MIB compilation and syntax validation tasks to `GoProcessExecutorVerticle`.

5. **`PollingSchedulerVerticle` (Request Grouping Engine):**
   * Acts as the timekeeper for polling graphs.
   * **Request Grouping Mechanism:** Maintains a `ConcurrentHashMap<String, PollingContext>` keyed by `"{deviceIP}#{numericOID}"`.
   * When Operator A and Operator B both open the chart for CPU utilization on router `10.0.0.1`, the scheduler detects the active key and attaches Operator B to the existing stream. Only **one** Go process is executed for both clients.

6. **`ScannerVerticle`:**
   * Coordinates network-wide scans (CIDR blocks / IP ranges).
   * Breaks discovery tasks into target batches, delegating to `GoProcessExecutorVerticle`.

7. **`GoProcessExecutorVerticle` (Worker Verticle):**
   * Configured as a **Worker Verticle** with dedicated thread pools.
   * Wraps `ProcessBuilder` executions inside `vertx.executeBlocking()`.
   * Configures `redirectErrorStream(true)` to merge `stderr` into `stdout`, preventing pipe buffer deadlocks.
   * Implements strict **Watchdog Timers**: If a process exceeds its `timeoutMs`, it is forcibly terminated (`process.destroyForcibly()`) to avoid zombie processes.

8. **`TrapEngineVerticle`:**
   * Supervises the 24/7 background Go Trap Daemon.
   * Parses trap lines into domain events, evaluates rules against configured Trap Profiles, and triggers forwarders (Syslog, Webhook, Email, or SNMP Inform relay).

---

## 5. Golang Engine Internal Architecture

The Go engine source is structured cleanly using Clean Architecture / Domain-Driven Design principles:

```
cmd/
  engine/
    main.go                   # CLI entrypoint; routes --action flags
internal/
  transport/
    cli/
      handler.go              # Parses stdin JSON; routes to services; writes stdout JSON
      stream.go               # Continuous time.Ticker stream writer for STREAM_POLL
      trap_stream.go          # Trap stdout streaming handler
  controller/
    snmp_controller.go        # Coordinates SNMP operation lifecycle
    discovery_controller.go   # Coordinates IP range scan worker pools
  domain/
    model/
      envelope.go             # Request / Response JSON envelope definitions
      snmp_target.go          # Target device configurations (v1/v2c/v3 auth)
      snmp_metric.go          # OID-value pairs and typed data representations
      trap_event.go           # Parsed SNMP Trap representation
  service/
    snmp/
      client.go               # Core gosnmp wrapper (GET, WALK, SET, BULK)
      table_service.go        # Tabular OID walker and row-assembler
      ping_service.go         # Ultra-fast SNMP Ping (sysUpTime probe)
    discovery/
      scanner.go              # Bounded worker pool for subnet discovery
      cred_checker.go         # Fast community/credential credential brute-checker
    mib/
      embed_resolver.go       # In-memory OID-to-Name and enum translation using gomib
    trap/
      listener.go             # UDP 162 listener using gosnmp.TrapListener
data/
  mibs/                       # Pre-compiled structural MIB files (embedded via go:embed)
```

### 5.1 Concurrency Models in Go

* **Core Query Domain (Ad-hoc Queries):**
  * Uses dynamic, lightweight goroutines for fast single SNMP queries.
  * Queries resolve within 20–50ms.
* **Bulk Discovery Domain (Network Scans & Credential Checking):**
  * **Bounded Worker Pool:** Prevents OS socket and file-descriptor exhaustion (`EMFILE: Too many open files`).
  * Incoming IP targets are pushed to a buffered Go channel (`chan string`).
  * A fixed worker pool of $N$ goroutines (configurable, default: 25–50 workers) processes the channel.
  * Sockets are strictly closed immediately after query completion.

---

## 6. IPC Protocol & Data Contract

To eliminate credential leaks via OS command-line inspectors (`ps aux`), all sensitive parameters pass through `stdin`.

### 6.1 Standard Request Envelope (`stdin`)
```json
{
  "requestId": "req-8f4b62d8-23c1-482a-9cb2-ff9314c483f1",
  "action": "SNMP_GET",
  "timeoutMs": 3000,
  "retries": 1,
  "target": {
    "host": "192.168.1.1",
    "port": 161,
    "version": "v2c",
    "community": "public",
    "v3": {
      "securityLevel": "AuthPriv",
      "username": "snmpAdmin",
      "authProtocol": "SHA256",
      "authPassword": "AuthPassword123",
      "privProtocol": "AES128",
      "privPassword": "PrivPassword123"
    }
  },
  "params": {
    "oids": ["1.3.6.1.2.1.1.1.0", "1.3.6.1.2.1.1.3.0"]
  }
}
```

### 6.2 Standard Response Envelope (`stdout`)
```json
{
  "requestId": "req-8f4b62d8-23c1-482a-9cb2-ff9314c483f1",
  "status": "SUCCESS",
  "executionTimeMs": 34,
  "data": {
    "results": [
      {
        "oid": "1.3.6.1.2.1.1.1.0",
        "name": "sysDescr.0",
        "type": "OctetString",
        "value": "Linux Edge-Router-01 5.15.0-generic x86_64"
      },
      {
        "oid": "1.3.6.1.2.1.1.3.0",
        "name": "sysUpTimeInstance",
        "type": "TimeTicks",
        "value": 12849302,
        "formattedValue": "1 day, 11:41:33.02"
      }
    ]
  },
  "error": null
}
```

### 6.3 Standard Error Envelope (`stdout`)
```json
{
  "requestId": "req-8f4b62d8-23c1-482a-9cb2-ff9314c483f1",
  "status": "ERROR",
  "executionTimeMs": 3004,
  "data": null,
  "error": {
    "code": "SNMP_TIMEOUT",
    "message": "Request timed out after 3000ms with 1 retry to 192.168.1.1:161",
    "details": "i/o timeout"
  }
}
```

### 6.4 Streaming Protocol (`STREAM_POLL` & `LISTEN_TRAPS`)
Lines are flushed to `stdout` separated by `\n`.
```json
{"streamType":"METRIC","timestamp":1700000001000,"oid":"1.3.6.1.2.1.2.2.1.10.1","name":"ifInOctets.1","type":"Counter32","value":4194304}
{"streamType":"METRIC","timestamp":1700000002000,"oid":"1.3.6.1.2.1.2.2.1.10.1","name":"ifInOctets.1","type":"Counter32","value":4259840}
```

---

## 7. Production Hardening & Systems Engineering Rules

1. **Watchdog Timers:**
   Every process executed by Vert.x must have an attached watchdog timeout:
   ```java
   boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
   if (!finished) {
       process.destroyForcibly();
       throw new TimeoutException("Go process timed out after " + timeoutMs + "ms");
   }
   ```
2. **Buffer Deadlock Avoidance:**
   * Always set `builder.redirectErrorStream(true)`.
   * Read `stdout` concurrently or stream line-by-line using `BufferedReader.readLine()`. Never call `process.waitFor()` before completely consuming the output stream.
3. **Privileged Ports on Linux (Port 162):**
   * Linux restricts ports $< 1024$ to root.
   * Grant Go non-root network binding capabilities:
     ```bash
     sudo setcap 'cap_net_bind_service=+ep' /opt/snmp-engine/bin/snmp-engine
     ```
   * Alternatively, configure Go to bind to port `10162` and redirect traffic via `iptables`:
     ```bash
     iptables -t nat -A PREROUTING -p udp --dport 162 -j REDIRECT --to-ports 10162
     ```
4. **Clean Exit Codes:**
   * CLI executions must terminate with code `0` on completed operations (even if the SNMP device returned a network timeout error; error details are encapsulated within the JSON envelope). Non-zero exit codes are reserved for unhandled fatal process panics.

---

## 8. Complete 13-Feature Matrix

| ID | Feature Name | Mode | Execution Pattern | Description |
| :--- | :--- | :--- | :--- | :--- |
| **01** | **Connection Manager** | Vert.x / DB | Vert.x Internal | Secure persistence of device profiles, SNMP versions (v1, v2c, v3), USM users, and port configs. |
| **02** | **MIB File Manager** | Vert.x + Go | On-Demand CLI | Upload, parse, compile, and validate external custom enterprise MIB files. |
| **03** | **MIB Explorer / OID Browser** | Go Engine | In-Memory Embed | Interactive OID hierarchy tree browser with search, description, syntax, and enum resolutions. |
| **04** | **SNMP Operations** | Go Engine | On-Demand CLI | Native execution of `GET`, `GETNEXT`, `GETBULK`, `WALK`, and `SET` operations. |
| **05** | **SNMP Table Viewer** | Go Engine | On-Demand CLI | Fetches 2D tabular SNMP data (e.g., `ifTable`, `ipAddrTable`), reconstructing rows, columns, and indices. |
| **06** | **SNMP Graphing (Live)** | Go Engine | `STREAM_POLL` | Continuous time-series metric streaming with Vert.x request grouping and WebSocket fan-out. |
| **07** | **SNMP Trap Viewer** | Vert.x + Vue | WebSocket Stream | Real-time UI console showing inbound traps with OID-to-name symbol resolution. |
| **08** | **MIB Scanner** | Go Engine | Bounded Pool | Subnet/CIDR range scanner to discover active SNMP agents and fingerprint device types. |
| **09** | **SNMP Ping** | Go Engine | On-Demand CLI | Ultra-lightweight reachability probe targeting `sysUpTimeInstance` (`1.3.6.1.2.1.1.3.0`). |
| **10** | **Credentials Checker** | Go Engine | Bounded Pool | Brute-force validation of community strings and v3 credentials against target devices. |
| **11** | **Trap Profiles** | Vert.x Internal | Event Engine | Configurable trigger rules (severity, OID matching, value thresholds) for automated alerting. |
| **12** | **Trap Listener** | Go Daemon | Persistent (UDP 162) | 24/7 background listener capturing and unmarshaling raw SNMP Traps & Informs. |
| **13** | **Trap Forwarder** | Vert.x Internal | Event Engine | Relays verified trap alerts to Syslog servers, Webhook endpoints, Email, or upstream NMS. |

---

## 9. Phased Implementation Roadmap

```
+---------------------------------------------------------------------------------------+
| PHASE P0: Core Scaffolding & Process Bridge Integration Harness                       |
| - Directory scaffolding (Vert.x Java project & Go CLI engine)                         |
| - JSON stdin/stdout contract specification & Go payload handlers                      |
| - GoProcessExecutorVerticle implementation with watchdog and process controls         |
| - End-to-end integration test validating Vert.x <-> Go OS process communication       |
+---------------------------------------------------------------------------------------+
                                           |
+------------------------------------------v--------------------------------------------+
| PHASE P1: Authentication, Connection Manager & Core SNMP Operations                   |
| - Connection Manager for v1/v2c/v3 profiles with encrypted credential storage         |
| - Go core SNMP query service (GET, GETNEXT, GETBULK, WALK, SET) via gosnmp           |
| - Vert.x REST API endpoints for ad-hoc queries                                        |
+---------------------------------------------------------------------------------------+
                                           |
+------------------------------------------v--------------------------------------------+
| PHASE P2: Pre-compiled MIB Engine, Explorer & File Manager                           |
| - Compile standard RFC MIBs into embedded Go binary structures via gomib              |
| - High-performance OID-to-Name and Name-to-OID in-memory resolution                   |
| - MIB Explorer tree navigation APIs and custom MIB file upload/compiler               |
+---------------------------------------------------------------------------------------+
                                           |
+------------------------------------------v--------------------------------------------+
| PHASE P3: Live Graphing Pipeline (Request Grouping & STREAM_POLL)                     |
| - Go STREAM_POLL ticker loop flushing metrics to stdout                               |
| - Vert.x PollingSchedulerVerticle with ConcurrentHashMap request grouping             |
| - WebSocket stream dispatch to Vue.js charts                                          |
+---------------------------------------------------------------------------------------+
                                           |
+------------------------------------------v--------------------------------------------+
| PHASE P4: Bounded Discovery Engine & Credential Checker                               |
| - Go bounded worker pool channel architecture for CIDR subnet discovery               |
| - Fast credential validation service                                                  |
| - Bulk scan progress reporting over Event Bus & WebSockets                            |
+---------------------------------------------------------------------------------------+
                                           |
+------------------------------------------v--------------------------------------------+
| PHASE P5: 2D SNMP Table Viewer                                                        |
| - Matrix table walker and column/row assembler in Go                                  |
| - Table metadata resolution via embedded MIB definitions                              |
| - Paginated REST API for large table visualization                                    |
+---------------------------------------------------------------------------------------+
                                           |
+------------------------------------------v--------------------------------------------+
| PHASE P6: Persistent Trap Pipeline (Listener, Viewer, Profiles, Forwarder)            |
| - 24/7 Go Trap listener daemon on UDP 162 with OS privilege controls                  |
| - Vert.x TrapEngineVerticle stream consumer                                           |
| - Trap Profile rule matching engine, Alert forwarders (Webhooks, Syslog), and UI feed |
+---------------------------------------------------------------------------------------+
```

---

## 10. Verification & Quality Gates

Each phase must pass the following criteria before moving forward:
1. **Unit Testing:** $>85\%$ test coverage on both Java Vert.x handlers and Go domain services.
2. **Process Integrity:** Zero file descriptor leaks, zero zombie processes (`SIGCHLD` handled properly by OS), and graceful recovery from process aborts.
3. **Envelope Strictness:** $100\%$ compliance with the standardized JSON stdin/stdout contract.
4. **Performance Benchmark:** Single-query roundtrip via Vert.x $\to$ Go $\to$ Agent $\to$ Vert.x under $50\text{ms}$ on a local loopback agent.
