#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"

echo "=========================================================="
echo " Building & Testing SNMP Engine (Golang)"
echo "=========================================================="
cd "${ROOT_DIR}/engine"
mkdir -p bin
if [ ! -s data/mibs/compiled_mibs.gob ]; then
    go run cmd/mibgen/main.go -out data/mibs/compiled_mibs.gob
fi
go test ./...
go build -ldflags="-s -w" -o bin/snmp-engine cmd/engine/main.go
echo "✓ Go engine tests passed & binary compiled: engine/bin/snmp-engine"

echo ""
echo "=========================================================="
echo " Building SNMP Reactive Server (Java Vert.x)"
echo "=========================================================="
cd "${ROOT_DIR}/server"
mvn clean package -DskipTests=false
echo "✓ Reactive server fat-jar built successfully"
echo "=========================================================="
echo " Full system build & integration tests PASSED!"
echo "=========================================================="
