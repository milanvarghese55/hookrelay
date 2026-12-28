import http from "k6/http";
import { check, sleep } from "k6";
import { Counter, Trend } from "k6/metrics";

const BASE = __ENV.BASE_URL || "http://127.0.0.1:8080";
const delivered = new Counter("deliveries_succeeded");
const e2e = new Trend("e2e_delivery_ms");

export const options = {
  summaryTrendStats: ["avg", "min", "med", "max", "p(90)", "p(95)", "p(99)"],
  scenarios: {
    e2e: {
      executor: "constant-vus",
      vus: 8,
      duration: "20s"
    }
  }
};

export function setup() {
  http.put(`${BASE}/demo/receiver/mode`, JSON.stringify({ mode: "SUCCESS" }), {
    headers: { "Content-Type": "application/json" }
  });
  const payload = JSON.stringify({
    name: "k6-delivery",
    targetUrl: `${BASE}/demo/receiver`,
    eventTypes: ["bench.delivery"],
    maxAttempts: 3,
    timeoutMs: 2000
  });
  const res = http.post(`${BASE}/api/v1/endpoints`, payload, {
    headers: { "Content-Type": "application/json" }
  });
  check(res, { "endpoint created": (r) => r.status === 201 });
}

export default function () {
  const started = Date.now();
  const body = JSON.stringify({
    eventType: "bench.delivery",
    payload: { vu: __VU, iter: __ITER }
  });
  const res = http.post(`${BASE}/api/v1/events`, body, {
    headers: { "Content-Type": "application/json" }
  });
  const created = check(res, { "accepted": (r) => r.status === 201 });
  if (!created) {
    return;
  }
  const jobId = res.json("deliveryJobIds.0");
  let succeeded = false;
  for (let i = 0; i < 50; i++) {
    const job = http.get(`${BASE}/api/v1/deliveries/${jobId}`);
    if (job.status === 200 && job.json("status") === "SUCCEEDED") {
      succeeded = true;
      break;
    }
    sleep(0.05);
  }
  check(null, { delivered: () => succeeded });
  if (succeeded) {
    delivered.add(1);
    e2e.add(Date.now() - started);
  }
}
