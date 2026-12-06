import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { randomBytes } from "node:crypto";
import test from "node:test";
import worker, { Q05, Q05Cert } from "../server/worker.js";

const indexHtml = await readFile(new URL("../server/web/index.html", import.meta.url), "utf8");
const statusHtml = await readFile(new URL("../server/web/status.html", import.meta.url), "utf8");
const otaManifest = await readFile(new URL("../server/web/ota/manifest.txt", import.meta.url), "utf8");

function storageFor(map) {
  const api = {
    async get(key) { return structuredClone(map.get(key)); },
    async put(key, value) { map.set(key, structuredClone(value)); },
    async delete(key) { map.delete(key); },
    async list({ prefix = "" } = {}) {
      return new Map([...map].filter(([key]) => key.startsWith(prefix)));
    },
    async transaction(run) { return run(api); },
  };
  return api;
}

function installation(origin, overrides = {}) {
  const env = {
    Q05_PROFILE: "selfhosted",
    Q05_PUBLIC_ORIGIN: origin,
    Q05_PAIRING_ENABLED: "1",
    Q05_ADMIN_KEY: randomBytes(32).toString("hex"),
    Q05_DEVICE_TOKEN: randomBytes(32).toString("hex"),
    Q05_WEB_PASSWORD: randomBytes(32).toString("hex"),
    CAMERA_DEVICE_KEY: randomBytes(32).toString("hex"),
    CAMERA_VIEWER_KEY: randomBytes(32).toString("hex"),
    Q05_OTA_VERSION_CODE: "438",
    Q05_OTA_VERSION_NAME: "5.67.37-release-lab",
    ASSETS: {
      async fetch(request) {
        const path = new URL(request.url).pathname;
        if (path === "/index.html") return new Response(indexHtml, { headers: { "content-type": "text/html" } });
        if (path === "/status.html") return new Response(statusHtml, { headers: { "content-type": "text/html" } });
        return new Response("not found", { status: 404 });
      },
    },
    ...overrides,
  };
  const q05 = new Q05({ storage: storageFor(new Map()) }, env);
  const cert = new Q05Cert({ storage: storageFor(new Map()) }, env);
  const stub = body => ({
    idFromName: name => name,
    get: () => ({ fetch: async () => Response.json(body) }),
  });
  env.Q05 = { idFromName: () => "q05", get: () => ({ fetch: (input, init) => q05.fetch(new Request(input, init)) }) };
  env.Q05CERT = { idFromName: () => "certs", get: () => ({ fetch: (input, init) => cert.fetch(new Request(input, init)) }) };
  env.Q05CAM = stub({ ready: true, camera: "stub" });
  env.Q05PUSH = stub({ count: 0, push: "stub" });
  env.Q05NIGHT = stub({ points: [{ t: 1, soc: 50 }] });
  const send = (path, init) => worker.fetch(new Request(origin + path, init), env);
  return { origin, env, send };
}

function cookies(response) {
  return { Cookie: response.headers.get("set-cookie").split(";")[0] };
}

test("самостоятельный профиль отказывает без раздельных ключей и пароля", async () => {
  const origin = "https://q05-secrets.example.test";
  const missing = await worker.fetch(new Request(origin + "/api/state"),
    { Q05_PROFILE: "selfhosted", Q05_PUBLIC_ORIGIN: origin });
  assert.equal(missing.status, 503);
  const shared = randomBytes(32).toString("hex");
  const same = await worker.fetch(new Request(origin + "/api/state"), {
    Q05_PROFILE: "selfhosted", Q05_PUBLIC_ORIGIN: origin,
    Q05_ADMIN_KEY: shared, Q05_DEVICE_TOKEN: shared, Q05_WEB_PASSWORD: randomBytes(32).toString("hex"),
  });
  assert.equal(same.status, 503);
  const shortPassword = await worker.fetch(new Request(origin + "/api/state"), {
    Q05_PROFILE: "selfhosted", Q05_PUBLIC_ORIGIN: origin,
    Q05_ADMIN_KEY: randomBytes(32).toString("hex"), Q05_DEVICE_TOKEN: randomBytes(32).toString("hex"),
    Q05_WEB_PASSWORD: "short",
  });
  assert.equal(shortPassword.status, 503);
});

test("опубликованный интерфейс отдаётся после входа, демо остаётся публичным", async () => {
  const { origin, send, env } = installation("https://q05-ui.example.test");
  const root = await send("/");
  assert.equal(root.status, 303);
  assert.equal(root.headers.get("location"), "/login");
  const demo = await send("/demo");
  assert.equal(demo.status, 200);
  assert.match(demo.headers.get("content-security-policy"), /connect-src 'none'/);
  const login = await send("/login", {
    method: "POST", headers: { Origin: origin, "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ password: env.Q05_WEB_PASSWORD }),
  });
  assert.equal(login.status, 303);
  const page = await send("/", { headers: cookies(login) });
  assert.equal(page.status, 200);
  assert.equal(page.headers.get("cache-control"), "no-store, no-cache, must-revalidate, max-age=0");
  const html = await page.text();
  assert.match(html, /PAGE_BUILD = 314/);
  assert.doesNotMatch(html, /data-profile="vehicle"/);
  assert.doesNotMatch(html, /Телеметрия Q05 Cloud/);
});

test("полный отчёт ГУ, очередь команд и ограничения команд", async () => {
  const { origin, send, env } = installation("https://q05-commands.example.test");
  const admin = { Authorization: "Bearer " + env.Q05_ADMIN_KEY };
  const device = { "X-Token": env.Q05_DEVICE_TOKEN, "Content-Type": "application/json" };
  const login = await send("/login", {
    method: "POST", headers: { Origin: origin, "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ password: env.Q05_WEB_PASSWORD }),
  });
  const browser = cookies(login);
  const report = {
    appBuild: 438, appVersion: "5.67.37-release-lab", soc: 61, range: 232, cabin: 21,
    outside: -5, chargeLimit: 80, plugged: true, charging: false, climate: true,
    locked: true, gps: { lat: 52.28, lng: 104.28, acc: 8 }, odometerKm: 12847,
    tpms: [2.4, 2.4, 2.5, 2.5], chargeMetrics: { kw: 11, volts: 372, amps: 30 },
  };
  assert.equal((await send("/api/status", { method: "POST", headers: admin, body: JSON.stringify(report) })).status, 403);
  assert.equal((await send("/api/status", { method: "POST", headers: device, body: JSON.stringify(report) })).status, 200);
  const state = await send("/api/state", { headers: admin });
  assert.equal(state.status, 200);
  const body = await state.json();
  assert.equal(body.state.appBuild, 438);
  assert.deepEqual(body.state.gps, report.gps);
  assert.equal(body.carId, "q05");
  assert.equal(body.queue.length, 0);

  const queued = await send("/api/command", {
    method: "POST", headers: { ...admin, "Content-Type": "application/json" },
    body: JSON.stringify({ cmd: "status" }),
  });
  assert.equal(queued.status, 200);
  const item = (await queued.json()).queued;
  assert.equal(item.cmd, "status");
  const polled = await send("/api/poll", { headers: device });
  assert.equal(polled.status, 200);
  assert.equal((await polled.json()).id, item.id);
  assert.equal((await send("/api/poll", { headers: device })).status, 204);
  assert.equal((await send("/api/poll", { headers: admin })).status, 403);
  assert.equal((await send("/api/poll", { headers: browser })).status, 403);

  const denied = await send("/api/command", {
    method: "POST", headers: { ...browser, Origin: origin, "Content-Type": "application/json" },
    body: JSON.stringify({ cmd: "shell rm -rf /" }),
  });
  assert.equal(denied.status, 403);
  const allowed = await send("/api/command", {
    method: "POST", headers: { ...browser, Origin: origin, "Content-Type": "application/json" },
    body: JSON.stringify({ cmd: "climate on 22" }),
  });
  assert.equal(allowed.status, 200);
  const crossOrigin = await send("/api/command", {
    method: "POST", headers: { ...browser, Origin: "https://evil.example", "Content-Type": "application/json" },
    body: JSON.stringify({ cmd: "status" }),
  });
  assert.equal(crossOrigin.status, 403);
  // Отчёт устройства принимает только ключ устройства, а не пароль браузера.
  assert.equal((await send("/api/status", { method: "POST", headers: browser, body: JSON.stringify(report) })).status, 403);
});

test("расписание, история батареи, ночной журнал и версия OTA", async () => {
  const { send, env } = installation("https://q05-routines.example.test");
  const admin = { Authorization: "Bearer " + env.Q05_ADMIN_KEY };
  const device = { "X-Token": env.Q05_DEVICE_TOKEN, "Content-Type": "application/json" };
  const timer = { on: true, time: "07:30", days: "12345", dur: 30, temp: 22 };
  const saved = await send("/api/schedule", {
    method: "POST", headers: { ...admin, "Content-Type": "application/json" },
    body: JSON.stringify({ timers: [timer] }),
  });
  assert.equal(saved.status, 200);
  const schedule = await send("/api/schedule", { headers: admin });
  assert.deepEqual((await schedule.json()).timers, [timer]);

  const now = Math.floor(Date.now() / 1000);
  const snapshot = { at: now, soh: 98.4, odometerKm: 13010, cellMinMv: 3600, tempAvg: 21.5 };
  const stored = await send("/api/health/history/save", {
    method: "POST", headers: { ...admin, "Content-Type": "application/json" },
    body: JSON.stringify({ snapshot }),
  });
  assert.equal(stored.status, 200);
  assert.equal((await stored.json()).created, true);
  const history = await send("/api/health/history", { headers: admin });
  assert.equal(history.status, 200);
  assert.equal((await history.json()).records.length, 1);
  const settings = await send("/api/health/history/settings", {
    method: "POST", headers: { ...admin, "Content-Type": "application/json" },
    body: JSON.stringify({ auto: true, intervalDays: 14 }),
  });
  assert.equal(settings.status, 200);
  assert.equal((await settings.json()).settings.intervalDays, 14);

  const night = await send("/api/night", { headers: admin });
  assert.deepEqual(await night.json(), { points: [{ t: 1, soc: 50 }] });

  const version = await send("/api/version", { headers: admin });
  assert.deepEqual(await version.json(), {
    versionCode: 438, versionName: "5.67.37-release-lab", pageBuild: 314,
    timezone: "Asia/Irkutsk", apkSha256: null,
  });

  const fallback = installation("https://q05-version.example.test", {
    Q05_OTA_VERSION_CODE: "not-a-number", Q05_OTA_VERSION_NAME: "bad name",
  });
  const plain = await fallback.send("/api/version", { headers: { Authorization: "Bearer " + fallback.env.Q05_ADMIN_KEY } });
  assert.deepEqual(await plain.json(), {
    versionCode: 314, versionName: "5.66", pageBuild: 314, timezone: "Asia/Irkutsk", apkSha256: null,
  });
  // Отчёт устройства по-прежнему не может выдать команду.
  assert.equal((await send("/api/status", { method: "POST", headers: device, body: "{}" })).status, 200);
});

test("расписание срабатывает по времени Иркутска и ставит климат в очередь", async () => {
  const { send, env } = installation("https://q05-cron.example.test");
  const admin = { Authorization: "Bearer " + env.Q05_ADMIN_KEY };
  const device = { "X-Token": env.Q05_DEVICE_TOKEN };
  const zone = "Asia/Irkutsk";
  const parts = {};
  for (const part of new Intl.DateTimeFormat("en-CA", {
    timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit",
    hour: "2-digit", minute: "2-digit", weekday: "short", hour12: false,
  }).formatToParts(new Date())) parts[part.type] = part.value;
  const hh = parts.hour === "24" ? "00" : parts.hour;
  const mm = parts.minute;
  const iso = ({ Sun: 7, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6 })[parts.weekday];
  await send("/api/schedule", {
    method: "POST", headers: { ...admin, "Content-Type": "application/json" },
    body: JSON.stringify({ timers: [{ on: true, time: hh + ":" + mm, days: String(iso), dur: 25, temp: 21.5 }] }),
  });
  const cron = await send("/api/schedule", { headers: admin });
  assert.equal(cron.status, 200);
  // Служебный cron вызывает Durable Object напрямую, как это делает scheduled().
  const tick = await env.Q05.get().fetch("https://do.internal/cron");
  assert.equal((await tick.json()).fired, hh + ":" + mm);
  const command = await send("/api/poll", { headers: device });
  assert.equal(command.status, 200);
  const item = await command.json();
  assert.equal(item.cmd, "climate on 21.5");
  assert.equal(item.climateMinutes, 25);
});

test("пределы очереди, расписания и размера тела", async () => {
  const instance = installation("https://q05-limits.example.test");
  const admin = { Authorization: "Bearer " + instance.env.Q05_ADMIN_KEY, "Content-Type": "application/json" };

  const oversized = await instance.send("/api/schedule", {
    method: "POST", headers: admin, body: JSON.stringify({ timers: [], padding: "x".repeat(20000) }),
  });
  assert.equal(oversized.status, 413);

  const timer = { on: true, time: "7:05", days: "12345", dur: 30, temp: 22.3 };
  const saved = await instance.send("/api/schedule", {
    method: "POST", headers: admin, body: JSON.stringify({ timers: [timer] }),
  });
  assert.equal(saved.status, 200);
  assert.deepEqual((await saved.json()).timers, [{ on: true, time: "07:05", days: "12345", dur: 30, temp: 22.5 }]);

  const tooMany = Array.from({ length: 33 }, () => timer);
  assert.equal((await instance.send("/api/schedule", {
    method: "POST", headers: admin, body: JSON.stringify({ timers: tooMany }),
  })).status, 400);
  for (const bad of [{ ...timer, time: "24:00" }, { ...timer, days: "9" }, { ...timer, dur: 1 },
    { ...timer, temp: 40 }, { ...timer, on: "yes" }, null]) {
    assert.equal((await instance.send("/api/schedule", {
      method: "POST", headers: admin, body: JSON.stringify({ timers: [bad] }),
    })).status, 400, JSON.stringify(bad));
  }

  const sentry = await instance.send("/api/sentry", {
    method: "POST", headers: admin, body: JSON.stringify({ hours: 2, padding: "x".repeat(2000) }),
  });
  assert.equal(sentry.status, 413);

  for (let index = 0; index < 200; index++) {
    const queued = await instance.send("/api/command", {
      method: "POST", headers: admin, body: JSON.stringify({ cmd: "status" }),
    });
    assert.equal(queued.status, 200, "command " + index);
  }
  const overflow = await instance.send("/api/command", {
    method: "POST", headers: admin, body: JSON.stringify({ cmd: "status" }),
  });
  assert.equal(overflow.status, 429);
  assert.deepEqual(await overflow.json(), { error: "queue_full" });
});

test("приглашение, отзыв и изоляция двух установок", async () => {
  const a = installation("https://q05-pair-a.example.test");
  const b = installation("https://q05-pair-b.example.test");
  const admin = { Authorization: "Bearer " + a.env.Q05_ADMIN_KEY };
  const grant = await a.send("/api/pair/issue", { method: "POST", headers: admin });
  assert.equal(grant.status, 200);
  const url = (await grant.json()).url;
  const redeem = await a.send("/pair", {
    method: "POST", headers: { Origin: a.origin, "X-Q05-Pair-Code": new URL(url).hash.slice(1) },
  });
  assert.equal(redeem.status, 204);
  const session = cookies(redeem);
  assert.equal((await a.send("/api/state", { headers: session })).status, 200);
  assert.equal((await b.send("/api/state", { headers: session })).status, 401);
  assert.equal((await a.send("/api/pair/revoke", { method: "POST", headers: admin })).status, 204);
  assert.equal((await a.send("/api/state", { headers: session })).status, 401);
});

test("ключ камеры выдаётся только устройству, камеры и push доступны по ролям", async () => {
  const { send, env } = installation("https://q05-camera.example.test");
  const admin = { Authorization: "Bearer " + env.Q05_ADMIN_KEY };
  const device = { "X-Token": env.Q05_DEVICE_TOKEN };
  const key = await send("/api/camera/device/key", { headers: device });
  assert.equal(key.status, 200);
  assert.equal((await key.json()).key, env.CAMERA_DEVICE_KEY);
  assert.equal((await send("/api/camera/device/key", { headers: admin })).status, 401);
  assert.equal((await send("/api/camera/access", { headers: admin })).status, 200);
  assert.equal((await send("/api/camera/access")).status, 401);
  assert.equal((await send("/api/push/count", { headers: admin })).status, 200);
  assert.equal((await send("/api/push/count")).status, 401);

  const disabled = installation("https://q05-camera-off.example.test", { CAMERA_DEVICE_KEY: undefined });
  const off = await disabled.send("/api/camera/device/key", { headers: { "X-Token": disabled.env.Q05_DEVICE_TOKEN } });
  assert.equal(off.status, 404);
});

test("часовой пояс владельца используется расписанием", async () => {
  const zone = "Europe/Berlin";
  const instance = installation("https://q05-zone.example.test", { Q05_TIMEZONE: zone });
  const admin = { Authorization: "Bearer " + instance.env.Q05_ADMIN_KEY };
  const device = { "X-Token": instance.env.Q05_DEVICE_TOKEN };
  const version = await instance.send("/api/version", { headers: admin });
  assert.equal((await version.json()).timezone, zone);

  const parts = {};
  for (const part of new Intl.DateTimeFormat("en-CA", {
    timeZone: zone, year: "numeric", month: "2-digit", day: "2-digit",
    hour: "2-digit", minute: "2-digit", weekday: "short", hour12: false,
  }).formatToParts(new Date())) parts[part.type] = part.value;
  const hh = parts.hour === "24" ? "00" : parts.hour;
  const mm = parts.minute;
  const iso = ({ Sun: 7, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6 })[parts.weekday];
  await instance.send("/api/schedule", {
    method: "POST", headers: { ...admin, "Content-Type": "application/json" },
    body: JSON.stringify({ timers: [{ on: true, time: hh + ":" + mm, days: String(iso), dur: 20, temp: 22 }] }),
  });
  const tick = await instance.env.Q05.get().fetch("https://do.internal/cron");
  assert.equal((await tick.json()).fired, hh + ":" + mm);
  const command = await instance.send("/api/poll", { headers: device });
  assert.equal(command.status, 200);
  assert.equal((await command.json()).cmd, "climate on 22");
});

test("неверный часовой пояс откатывается к UTC", async () => {
  const instance = installation("https://q05-zone-bad.example.test", { Q05_TIMEZONE: "Invalid/Zone" });
  const admin = { Authorization: "Bearer " + instance.env.Q05_ADMIN_KEY };
  const version = await instance.send("/api/version", { headers: admin });
  assert.equal((await version.json()).timezone, "UTC");
});

test("ограничение попыток входа", async () => {
  const instance = installation("https://q05-login-limit.example.test");
  const attempt = password => instance.send("/login", {
    method: "POST", headers: { Origin: instance.origin, "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ password }),
  });
  for (let index = 0; index < 10; index++) {
    assert.equal((await attempt("wrong-password")).status, 401);
  }
  const blocked = await attempt(instance.env.Q05_WEB_PASSWORD);
  assert.equal(blocked.status, 429);
  assert.equal(blocked.headers.get("retry-after"), "300");
});

test("Idempotency-Key не создаёт повторную команду", async () => {
  const instance = installation("https://q05-idempotency.example.test");
  const admin = { Authorization: "Bearer " + instance.env.Q05_ADMIN_KEY, "Content-Type": "application/json" };
  const send = () => instance.send("/api/command", {
    method: "POST", headers: { ...admin, "Idempotency-Key": "idem-command-0001" },
    body: JSON.stringify({ cmd: "status" }),
  });
  const first = await send();
  assert.equal(first.status, 200);
  const firstItem = (await first.json()).queued;
  const second = await send();
  assert.equal(second.status, 200);
  const secondBody = await second.json();
  assert.equal(secondBody.duplicate, true);
  assert.equal(secondBody.queued.id, firstItem.id);
  const state = await instance.send("/api/state", { headers: admin });
  assert.equal((await state.json()).queue.length, 1);
});

test("OTA: манифест отдаётся только устройству", async () => {
  const origin = "https://q05-ota-manifest.example.test";
  const assets = {
    async fetch(request) {
      const path = new URL(request.url).pathname;
      if (path === "/ota/manifest.txt") {
        return new Response(otaManifest, { headers: { "content-type": "text/plain; charset=utf-8" } });
      }
      return new Response("not found", { status: 404 });
    },
  };
  const instance = installation(origin, { ASSETS: assets });
  const denied = await instance.send("/api/ota/manifest");
  assert.equal(denied.status, 401);

  const device = { "X-Token": instance.env.Q05_DEVICE_TOKEN };
  const manifest = await instance.send("/api/ota/manifest", { headers: device });
  assert.equal(manifest.status, 200);
  assert.equal(await manifest.text(), otaManifest);

  const noAssets = installation(origin, { ASSETS: undefined });
  const missing = await noAssets.send("/api/ota/manifest", {
    headers: { "X-Token": noAssets.env.Q05_DEVICE_TOKEN },
  });
  assert.equal(missing.status, 404);
});

test("OTA: версия отдаёт подтверждённый SHA-256 только при корректном значении", async () => {
  const hash = "7a03d9240d00e82e5d4a11c12beb4a8fbf1b531c583d611e9e6b688df6b1fbb9";
  const instance = installation("https://q05-ota-hash.example.test", { Q05_OTA_SHA256: hash });
  const admin = { Authorization: "Bearer " + instance.env.Q05_ADMIN_KEY };
  const version = await instance.send("/api/version", { headers: admin });
  assert.equal((await version.json()).apkSha256, hash);
  const invalid = installation("https://q05-ota-bad.example.test", { Q05_OTA_SHA256: "not-a-hash" });
  const plain = await invalid.send("/api/version", { headers: { Authorization: "Bearer " + invalid.env.Q05_ADMIN_KEY } });
  assert.equal((await plain.json()).apkSha256, null);
});

