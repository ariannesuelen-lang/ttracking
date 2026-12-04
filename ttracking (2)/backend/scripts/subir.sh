#!/usr/bin/env bash
# Sobe o TTracking completo: backend + app/site em http://localhost:8080
set -e
cd "$(dirname "$0")"

echo "==> Compilando o backend..."
./mvnw -q -B -DskipTests package

echo "==> Subindo em http://localhost:8080"
exec java -jar target/ttracking-1.0.0.jar
