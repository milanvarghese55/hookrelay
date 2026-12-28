#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BASE_URL="${BASE_URL:-http://127.0.0.1:8080}"
OUT="${ROOT}/benchmarks/results"
mkdir -p "$OUT"

echo "Waiting for ${BASE_URL}/actuator/health"
for i in $(seq 1 60); do
  if curl -fsS "${BASE_URL}/actuator/health" >/dev/null; then
    break
  fi
  sleep 1
done

echo "=== ingestion ==="
k6 run --summary-export "${OUT}/ingestion-summary.json" "${ROOT}/benchmarks/ingestion.js" | tee "${OUT}/ingestion.txt"

echo "=== delivery ==="
k6 run --summary-export "${OUT}/delivery-summary.json" "${ROOT}/benchmarks/delivery.js" | tee "${OUT}/delivery.txt"

echo "Wrote summaries to ${OUT}"
