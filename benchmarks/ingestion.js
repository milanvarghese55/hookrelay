import http from "k6/http";
import { check } from "k6";
import { Counter } from "k6/metrics";

const BASE = __ENV.BASE_URL || "http://127.0.0.1:8080";
const ingested = new Counter("events_ingested");

export const options = {
  summaryTrendStats: ["avg", "min", "med", "max", "p(90)", "p(95)", "p(99)"],
  scenarios: {
    ingest: {
      executor: "constant-vus",
      vus: 20,
      duration: "20s"
    }
  },
  thresholds: {
    http_req_failed: ["rate<0.05"]
  }
};

export function setup() {
  const payload = JSON.stringify({
    name: "k6-ingest",
    targetUrl: `${BASE}/demo/receiver`,
    eventTypes: ["bench.ingest"],
    maxAttempts: 3,
    timeoutMs: 2000
  });
  const res = http.post(`${BASE}/api/v1/endpoints`, payload, {
    headers: { "Content-Type": "application/json" }
  });
  check(res, { "endpoint created": (r) => r.status === 201 });
  http.put(`${BASE}/demo/receiver/mode`, JSON.stringify({ mode: "SUCCESS" }), {
    headers: { "Content-Type": "application/json" }
  });
}

export default function () {
  const body = JSON.stringify({
    eventType: "bench.ingest",
    payload: { vu: __VU, iter: __ITER, ts: Date.now() }
  });
  const res = http.post(`${BASE}/api/v1/events`, body, {
    headers: {
      "Content-Type": "application/json",
      "Idempotency-Key": `k6-${__VU}-${__ITER}-${Date.now()}`
    }
  });
  const ok = check(res, { "ingested": (r) => r.status === 201 });
  if (ok) ingested.add(1);
}
