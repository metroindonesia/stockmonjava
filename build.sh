#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

if ! command -v java >/dev/null 2>&1; then
    echo "[ERROR] Java belum terpasang. Install OpenJDK 21+ terlebih dahulu:"
    echo "  Ubuntu/Debian : sudo apt update && sudo apt install -y openjdk-21-jdk"
    echo "  RHEL/Rocky    : sudo dnf install -y java-21-openjdk-devel"
    exit 1
fi

chmod +x ./gradlew 2>/dev/null || true

echo "Building StockMonJava..."
./gradlew clean build

echo ""
echo "[OK] Build selesai: build/libs/StockMonJava-1.0.0.jar"
