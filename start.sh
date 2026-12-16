#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

if ! command -v java >/dev/null 2>&1; then
    echo "[ERROR] Java belum terpasang. Install OpenJDK 21+ terlebih dahulu:"
    echo "  Ubuntu/Debian : sudo apt update && sudo apt install -y openjdk-21-jre-headless"
    echo "  RHEL/Rocky    : sudo dnf install -y java-21-openjdk-headless"
    exit 1
fi

JAR_FILE="build/libs/StockMonJava-1.0.0.jar"
HOST="127.0.0.1"
PORT="5810"

if [ -f ".env" ]; then
    ENV_HOST=$(grep -E '^[[:space:]]*SERVER_ADDRESS=' .env | tail -n 1 | cut -d'=' -f2- | tr -d '\r"'\'' ' || true)
    ENV_PORT=$(grep -E '^[[:space:]]*SERVER_PORT=' .env | tail -n 1 | cut -d'=' -f2- | tr -d '\r"'\'' ' || true)
    [ -n "${ENV_HOST}" ] && HOST="${ENV_HOST}"
    [ -n "${ENV_PORT}" ] && PORT="${ENV_PORT}"
fi

JAVA_OPTS="${JAVA_OPTS:--Djava.awt.headless=true}"

if [ -f "${JAR_FILE}" ]; then
    echo "Menjalankan ${JAR_FILE} pada http://${HOST}:${PORT} ..."
    # shellcheck disable=SC2086
    exec java ${JAVA_OPTS} -jar "${JAR_FILE}"
else
    echo "JAR belum ditemukan, menjalankan via ./gradlew bootRun pada http://${HOST}:${PORT} ..."
    chmod +x ./gradlew 2>/dev/null || true
    exec ./gradlew bootRun
fi
