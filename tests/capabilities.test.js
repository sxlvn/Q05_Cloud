import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { generateKeyPairSync, randomBytes } from "node:crypto";
import { createServer } from "node:http";
import test from "node:test";
import worker, { Q05, Q05Cert, Q05Cam6 } from "../server/worker.js";
import { Q05Push } from "../server/push.js";

const indexHtml = await readFile(new URL("../server/web/index.html", import.meta.url), "utf8");
const statusHtml = await readFile(new URL("../server/web/status.html", import.meta.url), "utf8");
const apkBytes = new Uint8Array([0x50, 0x4b, 0x03, 0x04, 0x14, 0x00, 0x08, 0x08, 0x51, 0x05]);
const jpeg = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0xff, 0xd9]);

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

function vapidKeys() {
  const pair = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const jwk = pair.privateKey.export({ format: "jwk" });
  const publicKey = Buffer.concat([
    Buffer.from([4]), Buffer.from(jwk.x, "base64url"), Buffer.from(jwk.y, "base64url"),
  ]).toString("base64url");
  return { Q05_PUBLIC: publicKey, Q05_PRIVATE: JSON.stringify(jwk) };
}

function subscriber() {
  const pair = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  const jwk = pair.privateKey.export({ format: "jwk" });
  return {
    p256dh: Buffer.concat([Buffer.from([4]), Buffer.from(jwk.x, "base64url"), Buffer.from(jwk.y, "base64url")])
      .toString("base64url"),
    auth: randomBytes(16).toString("base64url"),
  };
}

function installation(origin, overrides = {}) {
  const vapid = vapidKeys();
  const env = {
    Q05_PROFILE: "selfhosted",
    Q05_PUBLIC_ORIGIN: origin,
    Q05_PAIRING_ENABLED: "1",
    Q05_ADMIN_KEY: randomBytes(32).toString("hex"),
    Q05_DEVICE_TOKEN: randomBytes(32).toString("hex"),
    Q05_WEB_PASSWORD: randomBytes(32).toString("hex"),
    CAMERA_DEVICE_KEY: randomBytes(32).toString("hex"),
    CAMERA_VIEWER_KEY: randomBytes(32).toString("hex"),
    VAPID_PUBLIC_KEY: vapid.Q05_PUBLIC,
    VAPID_PRIVATE_JWK: vapid.Q05_PRIVATE,
    VAPID_SUBJECT: "mailto:test@example.invalid",
    Q05_OTA_VERSION_CODE: "438",
    Q05_OTA_VERSION_NAME: "5.67.37-release-lab",
    ASSETS: {
      async fetch(request) {
        const path = new URL(request.url).pathname;
        if (path === "/index.html") return new Response(indexHtml, { headers: { "content-type": "text/html" } });
        if (path === "/status.html") return new Response(statusHtml, { headers: { "content-type": "text/html" } });
        if (path === "/warmcfg.apk") return new Response(apkBytes, { headers: { "content-type": "application/vnd.android.package-archive" } });
        return new Response("not found", { status: 404 });
      },
    },
    ...overrides,
  };
  const q05 = new Q05({ storage: storageFor(new Map()) }, env);
  const cert = new Q05Cert({ storage: storageFor(new Map()) }, env);
  const cam = new Q05Cam6({ storage: storageFor(new Map()), getWebSockets: () => [] }, env);
  const push = new Q05Push({ storage: storageFor(new Map()) }, env);
  const binding = instance => ({
    idFromName: name => name,
    get: () => ({ fetch: (input, init) => instance.fetch(new Request(input, init)) }),
  });
  env.Q05 = binding(q05);
  env.Q05CERT = binding(cert);
  env.Q05CAM = binding(cam);
  env.Q05PUSH = binding(push);
  env.Q05NIGHT = binding({ fetch: async () => Response.json({ points: [] }) });
  const send = (path, init) => worker.fetch(new Request(origin + path, init), env);
  return { origin, env, send };
}

function login(instance) {
  return instance.send("/login", {
    method: "POST",
    headers: { Origin: instance.origin, "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ password: instance.env.Q05_WEB_PASSWORD }),
  }).then(response => ({ Cookie: response.headers.get("set-cookie").split(";")[0] }));
}

test("снимок камеры: заявка, захват устройством и выдача зрителю", async () => {
  const instance = installation("https://q05-camera-flow.example.test");
  const browser = await login(instance);
  const device = { Authorization: "Bearer " + instance.env.CAMERA_DEVICE_KEY };

  assert.equal((await instance.send("/api/camera/access")).status, 401);
  const access = await instance.send("/api/camera/access", { headers: browser });
  assert.equal(access.status, 200);
  assert.deepEqual(await access.json(), { ready: true });

  const request = await instance.send("/api/camera/request?view=front", { method: "POST", headers: browser });
  assert.equal(request.status, 202);
  const ticket = await request.json();
  assert.match(ticket.id, /^[0-9a-f-]{36}$/);

  // Вторая заявка на тот же вид переиспользует открытый тикет.
  const same = await instance.send("/api/camera/request?view=front", { method: "POST", headers: browser });
  assert.equal((await same.json()).id, ticket.id);
  assert.equal((await instance.send("/api/camera/request?view=roof", { method: "POST", headers: browser })).status, 400);

  assert.equal((await instance.send("/api/camera/device/poll", { method: "POST" })).status, 401);
  const poll = await instance.send("/api/camera/device/poll", { method: "POST", headers: device });
  assert.equal(poll.status, 200);
  const claim = await poll.json();
  assert.equal(claim.id, ticket.id);
  assert.equal(claim.view, "front");
  assert.equal((await instance.send("/api/camera/device/poll", { method: "POST", headers: device })).status, 204);

  const pending = await instance.send("/api/camera/frame?id=" + ticket.id, { headers: browser });
  assert.equal(pending.status, 202);

  const wrongAttempt = await instance.send(
    "/api/camera/device/frame?id=" + ticket.id + "&attempt=9",
    { method: "PUT", headers: { ...device, "Content-Type": "image/jpeg" }, body: jpeg });
  assert.equal(wrongAttempt.status, 409);
  assert.equal((await instance.send(
    "/api/camera/device/frame?id=" + ticket.id + "&attempt=1",
    { method: "PUT", headers: { ...device, "Content-Type": "text/plain" }, body: jpeg })).status, 415);
  const upload = await instance.send(
    "/api/camera/device/frame?id=" + ticket.id + "&attempt=1",
    { method: "PUT", headers: { ...device, "Content-Type": "image/jpeg" }, body: jpeg });
  assert.equal(upload.status, 204);

  const frame = await instance.send("/api/camera/frame?id=" + ticket.id, { headers: browser });
  assert.equal(frame.status, 200);
  assert.equal(frame.headers.get("content-type"), "image/jpeg");
  assert.deepEqual(new Uint8Array(await frame.arrayBuffer()), jpeg);
  assert.equal((await instance.send("/api/camera/frame?id=" + ticket.id, { headers: browser })).status, 404);
});

test("push: подписка, предпочтения, подсчёт и отправка с VAPID на локальный endpoint", async () => {
  const received = [];
  const server = createServer((request, response) => {
    let size = 0;
    request.on("data", chunk => { size += chunk.length; });
    request.on("end", () => {
      received.push({
        auth: request.headers.authorization,
        encoding: request.headers["content-encoding"],
        contentType: request.headers["content-type"],
        size,
      });
      response.writeHead(201);
      response.end();
    });
  });
  await new Promise(resolve => server.listen(0, "127.0.0.1", resolve));
  const endpoint = "http://127.0.0.1:" + server.address().port + "/subscription/abc";

  try {
    const instance = installation("https://q05-push.example.test");
    const browser = await login(instance);
    const admin = { Authorization: "Bearer " + instance.env.Q05_ADMIN_KEY };
    const keys = subscriber();
    const subscription = { endpoint, keys };

    assert.equal((await instance.send("/api/push/count")).status, 401);
    assert.equal((await instance.send("/api/push/subscribe", { method: "POST" })).status, 401);
    const bad = await instance.send("/api/push/subscribe", {
      method: "POST", headers: browser,
      body: JSON.stringify({ subscription: { endpoint } }),
    });
    assert.equal(bad.status, 400);

    const subscribed = await instance.send("/api/push/subscribe", {
      method: "POST", headers: browser, body: JSON.stringify({ subscription, topics: ["climate", "charge"] }),
    });
    assert.equal(subscribed.status, 200);
    assert.deepEqual(await subscribed.json(), { ok: true, total: 1 });

    const count = await instance.send("/api/push/count", { headers: admin });
    assert.deepEqual(await count.json(), { total: 1 });
    const preferences = await instance.send("/api/push/preferences", {
      method: "POST", headers: browser, body: JSON.stringify({ subscription }),
    });
    assert.deepEqual(await preferences.json(), { topics: ["climate", "charge"], subscribed: true });

    // Отправка шифрует полезную нагрузку и подписывает VAPID; локальный
    // endpoint подтверждает, что запрос действительно доставлен.
    const sent = await instance.send("/api/push/test", {
      method: "POST", headers: { ...admin, "Content-Type": "application/json" }, body: JSON.stringify({ text: "test" }),
    });
    assert.equal(sent.status, 200);
    const result = await sent.json();
    assert.equal(result.sent, 1);
    assert.equal(result.results[0].status, 201);
    assert.equal(received.length, 1);
    assert.match(received[0].auth, /^vapid t=/);
    assert.equal(received[0].encoding, "aes128gcm");
    assert.ok(received[0].size > 0);

    const unsubscribe = await instance.send("/api/push/unsubscribe", {
      method: "POST", headers: browser, body: JSON.stringify({ endpoint }),
    });
    assert.deepEqual(await unsubscribe.json(), { ok: true, total: 0 });
  } finally {
    await new Promise(resolve => server.close(resolve));
  }
});

test("OTA: файл APK доступен только устройству, версия настраивается", async () => {
  const sha = "a".repeat(64);
  const instance = installation("https://q05-ota.example.test", { Q05_OTA_SHA256: sha });
  const device = { "X-Token": instance.env.Q05_DEVICE_TOKEN };
  assert.equal((await instance.send("/warmcfg.apk")).status, 401);
  const apk = await instance.send("/warmcfg.apk", { headers: device });
  assert.equal(apk.status, 200);
  assert.deepEqual(new Uint8Array(await apk.arrayBuffer()), apkBytes);
  const version = await instance.send("/api/version", { headers: device });
  assert.deepEqual(await version.json(), {
    versionCode: 438, versionName: "5.67.37-release-lab", pageBuild: 314,
    timezone: "Asia/Irkutsk", apkSha256: sha,
  });
  const off = installation("https://q05-ota-off.example.test");
  assert.equal((await off.send("/warmcfg.apk", { headers: { "X-Token": off.env.Q05_DEVICE_TOKEN } })).status, 404);
});
