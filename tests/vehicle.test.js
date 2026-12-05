import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import test from "node:test";
import worker, { Q05 } from "../server/worker.js";

function installation(origin) {
  const values = new Map();
  const storage = {
    async get(key) { return structuredClone(values.get(key)); },
    async put(key, value) { values.set(key, structuredClone(value)); },
    async delete(key) { values.delete(key); },
    async list({ prefix = "" } = {}) {
      return new Map([...values].filter(([key]) => key.startsWith(prefix)));
    },
    async transaction(run) { return run(storage); },
  };
  const secret = () => randomBytes(32).toString("hex");
  const env = {
    Q05_PROFILE: "https-vehicle", Q05_PUBLIC_ORIGIN: origin, Q05_PAIRING_ENABLED: "1",
    Q05_ADMIN_KEY: secret(), Q05_DEVICE_TOKEN: secret(),
    ASSETS: { fetch: async () => new Response('<html lang="ru"><body>Telemetry</body></html>') },
  };
  const instance = new Q05({ storage }, env);
  env.Q05 = { idFromName: name => name, get: () => ({ fetch: (input, init) => instance.fetch(new Request(input, init)) }) };
  const send = (path, init) => worker.fetch(new Request(origin + path, init), env);
  return { origin, env, send, storage };
}

test("штатный отчёт Android, разделение ролей, изоляция и отзыв", async () => {
  const a = installation("https://q05-a.example.test");
  const b = installation("https://q05-b.example.test");
  const admin = { Authorization: "Bearer " + a.env.Q05_ADMIN_KEY };
  const device = { "X-Token": a.env.Q05_DEVICE_TOKEN, "Content-Type": "application/json" };
  const report = {
    appBuild: 438, appVersion: "5.67.37-release-lab", soc: 61, range: 232,
    cabin: 21, outside: -5, chargeLimit: 80, plugged: true, charging: false,
    tpms: [2.4, 2.4, 2.5, 2.5], chargeMetrics: { kw: 0, volts: 372, amps: 0 },
    src: "car", logTail: "synthetic-only", gps: { lat: 0, lng: 0 },
    healthInfo: "unused synthetic payload", lastReply: "unused",
  };

  const postReport = (instance, headers, body) => instance.send("/api/status", {
    method: "POST", headers, body: JSON.stringify(body),
  });
  assert.equal((await postReport(a, admin, report)).status, 403);
  assert.equal((await postReport(b, device, report)).status, 401);
  assert.equal((await postReport(a, device, { soc: 61, range: 232, cabin: 21 })).status, 400);
  assert.equal((await postReport(a, device, { ...report, logTail: "x".repeat(66000) })).status, 413);
  assert.equal((await postReport(a, device, report)).status, 200);
  assert.equal((await a.send("/api/poll?wait=25", { headers: device })).status, 204);
  assert.equal((await a.send("/api/poll", { headers: admin })).status, 403);
  assert.equal((await a.send("/api/state", { headers: device })).status, 401);
  assert.equal((await a.send("/api/camera/device/key", { headers: device })).status, 404);
  assert.equal((await a.send("/api/command", { method: "POST", headers: admin })).status, 404);
  assert.equal((await a.send("/api/state")).status, 401);
  const grant = await a.send("/api/pair/issue", { method: "POST", headers: admin });
  assert.equal(grant.status, 200);
  const code = new URL((await grant.json()).url).hash.slice(1);
  const redeem = await a.send("/pair", {
    method: "POST", headers: { Origin: a.origin, "X-Q05-Pair-Code": code },
  });
  assert.equal(redeem.status, 204);
  const session = { Cookie: redeem.headers.get("set-cookie").split(";")[0] };
  const stateResponse = await a.send("/api/state", { headers: session });
  assert.equal(stateResponse.headers.get("cache-control"), "no-store");
  const { state } = await stateResponse.json();
  assert.equal(state.appBuild, 438);
  assert.equal(state.soc, 61);
  assert.deepEqual(state.tpms, report.tpms);
  for (const key of ["gps", "logTail", "healthInfo", "lastReply"]) assert.equal(state[key], undefined);
  const saved = await a.storage.get("data");
  assert.doesNotMatch(JSON.stringify(saved), /synthetic-only/);
  assert.equal((await b.send("/api/state", { headers: session })).status, 401);
  const page = await a.send("/", { headers: session });
  assert.match(await page.text(), /data-profile="vehicle"/);
  assert.equal((await a.send("/api/pair/revoke", { method: "POST", headers: admin })).status, 204);
  assert.equal((await a.send("/api/state", { headers: session })).status, 401);
});

test("профиль ГУ закрывается при неразделённых ключах", async () => {
  const instance = installation("https://q05-secrets.example.test");
  instance.env.Q05_DEVICE_TOKEN = instance.env.Q05_ADMIN_KEY;
  const response = await instance.send("/api/status", { method: "POST" });
  assert.equal(response.status, 503);
  assert.equal(await instance.storage.get("data"), undefined);
});
