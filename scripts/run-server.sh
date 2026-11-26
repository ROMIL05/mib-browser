#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

# Ensure Go engine binary exists
if [ ! -f "${ROOT_DIR}/engine/bin/snmp-engine" ]; then
    echo "Go engine binary not found. Compiling engine/bin/snmp-engine..."
    cd "${ROOT_DIR}/engine"
    mkdir -p bin
    go build -ldflags="-s -w" -o bin/snmp-engine cmd/engine/main.go
fi

# Ensure fat-jar exists
if [ ! -f "${ROOT_DIR}/server/target/snmp-server-1.0.0-SNAPSHOT-fat.jar" ]; then
    echo "Server jar not found. Packaging server..."
    cd "${ROOT_DIR}/server"
    mvn clean package -DskipTests=true -q
fi

echo "Launching SNMP MIB Browser Server via ServerApplication..."
exec java -jar "${ROOT_DIR}/server/target/snmp-server-1.0.0-SNAPSHOT-fat.jar" "$@"
