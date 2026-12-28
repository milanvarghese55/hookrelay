const $ = (id) => document.getElementById(id);

async function api(path, options) {
  const res = await fetch(path, options);
  if (!res.ok) {
    const text = await res.text();
    throw new Error(text || res.statusText);
  }
  if (res.status === 204) return null;
  return res.json();
}

function flash(message) {
  const el = $("flash");
  el.hidden = false;
  el.textContent = message;
  setTimeout(() => { el.hidden = true; }, 8000);
}

async function refresh() {
  const [metrics, endpoints, deliveries, receiver] = await Promise.all([
    api("/api/v1/ops/metrics"),
    api("/api/v1/endpoints"),
    api("/api/v1/deliveries"),
    api("/demo/receiver")
  ]);
  $("m-pending").textContent = metrics.pending;
  $("m-inflight").textContent = metrics.inFlight;
  $("m-succeeded").textContent = metrics.succeeded;
  $("m-dlq").textContent = metrics.deadLetter;
  $("receiver-mode").textContent = receiver.mode;
  document.querySelectorAll("[data-mode]").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.mode === receiver.mode);
  });
  renderSignature(receiver.received && receiver.received[0]);
  renderEndpoints(endpoints);
  renderDeliveries(deliveries);
}

function renderSignature(last) {
  if (!last || !last.signature) {
    $("sig-status").textContent = "waiting";
    $("sig-header").textContent = "No deliveries yet.";
    return;
  }
  $("sig-status").textContent = `HTTP ${last.status}`;
  $("sig-header").textContent = last.signature;
}

function renderEndpoints(endpoints) {
  if (!endpoints.length) {
    $("endpoints").innerHTML = "<p class='muted'>No endpoints yet. Send a test event to create the demo receiver.</p>";
    return;
  }
  const rows = endpoints.map((e) => `
    <tr>
      <td>${escapeHtml(e.name)}<div class="muted">${escapeHtml(e.targetUrl)}</div></td>
      <td>${e.status}</td>
      <td class="circuit-${e.circuitState}">${e.circuitState}</td>
      <td>${e.consecutiveFailures}</td>
      <td>${e.status === "DEAD" ? "" : `<button data-replay-endpoint="${e.id}">Replay DLQ</button>`}</td>
    </tr>`).join("");
  $("endpoints").innerHTML = `<table><thead><tr><th>Endpoint</th><th>State</th><th>Circuit</th><th>Failures</th><th></th></tr></thead><tbody>${rows}</tbody></table>`;
}

function renderDeliveries(deliveries) {
  if (!deliveries.length) {
    $("deliveries").innerHTML = "<p class='muted'>No deliveries yet.</p>";
    return;
  }
  const rows = deliveries.map((d) => `
    <tr>
      <td><button data-job="${d.id}">${d.id.slice(0, 8)}</button></td>
      <td class="status-${d.status}">${d.status}</td>
      <td>${d.attemptCount}/${d.maxAttempts}</td>
      <td>${d.lastHttpStatus ?? "–"}</td>
      <td>${escapeHtml(d.lastError || "")}</td>
      <td>${d.status === "DEAD_LETTER" ? `<button data-replay-job="${d.id}">Replay</button>` : ""}</td>
    </tr>`).join("");
  $("deliveries").innerHTML = `<table><thead><tr><th>Job</th><th>Status</th><th>Attempts</th><th>HTTP</th><th>Last error</th><th></th></tr></thead><tbody>${rows}</tbody></table>`;
}

async function showTimeline(jobId) {
  const attempts = await api(`/api/v1/deliveries/${jobId}/attempts`);
  $("timeline-panel").hidden = false;
  $("timeline").innerHTML = attempts.map((a) => `
    <li>
      <strong>Attempt ${a.attemptNumber}</strong>
      · HTTP ${a.httpStatus ?? "n/a"}
      · ${a.latencyMs} ms
      · ${new Date(a.attemptedAt).toLocaleTimeString()}
      <div>${escapeHtml(a.errorExcerpt || a.responseExcerpt || "")}</div>
    </li>`).join("") || "<li>No attempts recorded yet.</li>";
}

function escapeHtml(value) {
  return String(value ?? "").replace(/[&<>"']/g, (ch) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;"
  }[ch]));
}

document.querySelectorAll("[data-mode]").forEach((btn) => {
  btn.addEventListener("click", async () => {
    await api("/demo/receiver/mode", {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ mode: btn.dataset.mode, slowMs: 2500 })
    });
    await refresh();
  });
});

$("send-test").addEventListener("click", async () => {
  const event = await api("/api/v1/ops/test-event", { method: "POST" });
  flash(`Queued event ${event.id.slice(0, 8)} with ${event.deliveryJobIds.length} delivery job(s).`);
  await refresh();
});

$("close-timeline").addEventListener("click", () => { $("timeline-panel").hidden = true; });

document.body.addEventListener("click", async (ev) => {
  const replayJob = ev.target.closest("[data-replay-job]");
  if (replayJob) {
    await api(`/api/v1/deliveries/${replayJob.dataset.replayJob}/replay`, { method: "POST" });
    flash("Dead-letter job replayed.");
    await refresh();
    return;
  }
  const replayEndpoint = ev.target.closest("[data-replay-endpoint]");
  if (replayEndpoint) {
    const replayed = await api(`/api/v1/endpoints/${replayEndpoint.dataset.replayEndpoint}/dlq/replay`, { method: "POST" });
    flash(`Replayed ${replayed.length} dead-letter job(s).`);
    await refresh();
    return;
  }
  const jobBtn = ev.target.closest("[data-job]");
  if (jobBtn) {
    await showTimeline(jobBtn.dataset.job);
  }
});

refresh().catch((err) => flash(err.message));
setInterval(() => refresh().catch(() => {}), 1000);
