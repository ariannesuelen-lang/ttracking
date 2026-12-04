#!/usr/bin/env bash
# Simula o firmware ESP12E publicando no MQTT (para testar sem o hardware).
# Uso: ./scripts/simulador.sh [site] [temperatura] [umidade]
set -e
cd "$(dirname "$0")/.."
exec python3 scripts/simular_esp12e.py "$@"
