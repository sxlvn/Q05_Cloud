import assert from "node:assert/strict";
import { connect, origin, sample } from "./local-client.mjs";

const { request, password, admin, device } = await connect();
const post = (path, headers, body) => request(path, { method: "POST", headers, body });
const cookie = response => response.headers.get("set-cookie").split(";")[0];

for (const path of ["/demo", "/install", "/sw.js", "/manifest.webmanifest", "/demo-manifest.webmanifest",
  "/app-icon-192.png", "/fonts/roboto-cyrillic.woff2", "/login", "/logo-titanium.png"]) {
  assert.equal((await request(path)).status, 200, path);
}
assert.equal((await request("/")).status, 303);
assert.equal((await request("/api/state")).status, 401);
assert.equal((await post("/api/status", {}, "{}")).status, 401);
assert.equal((await post("/api/status", admin, "{}")).status, 403);
assert.equal((await post("/api/status", device, "not json")).status, 400);
assert.equal((await post("/api/command", {}, JSON.stringify({ cmd: "status" }))).status, 401);
assert.equal((await post("/api/pair/issue", {})).status, 401);

const report = { ...sample, appBuild: 438, appVersion: "5.67.37-release-lab",
  outside: -4.5, locked: true, climate: true, gps: { lat: 0, lng: 0 } };
// Очередь могла остаться от прошлого прогона: дренируем её до пустого ответа.
for (let attempt = 0; attempt < 50; attempt++) {
  if ((await request("/api/poll", { headers: device })).status === 204) break;
}
assert.equal((await post("/api/status", device, JSON.stringify(report))).status, 200);
assert.equal((await request("/api/poll", { headers: device })).status, 204);

const version = await request("/api/version", { headers: admin });
assert.equal(version.status, 200);
assert.equal((await version.json()).pageBuild, 314);

const login = await post("/login", { Origin: origin, "Content-Type": "application/x-www-form-urlencoded" },
  new URLSearchParams({ password }));
assert.equal(login.status, 303);
assert.match(login.headers.get("set-cookie"), /Secure; HttpOnly; SameSite=Lax/);
const page = await request("/", { headers: { Cookie: cookie(login) } });
assert.equal(page.status, 200);
assert.match(await page.text(), /PAGE_BUILD = 314/);

const queued = await post("/api/command", { ...admin, "Content-Type": "application/json" },
  JSON.stringify({ cmd: "status" }));
assert.equal(queued.status, 200);
const item = (await queued.json()).queued;
const polled = await request("/api/poll", { headers: device });
assert.equal(polled.status, 200);
assert.equal((await polled.json()).id, item.id);
assert.equal((await request("/api/poll", { headers: device })).status, 204);

const denied = await post("/api/command", { Cookie: cookie(login), Origin: origin, "Content-Type": "application/json" },
  JSON.stringify({ cmd: "shell rm -rf /" }));
assert.equal(denied.status, 403);
assert.equal((await post("/api/command", { Cookie: cookie(login), Origin: origin, "Content-Type": "application/json" },
  JSON.stringify({ cmd: "climate on 22" }))).status, 200);
const climate = await request("/api/poll", { headers: device });
assert.equal(climate.status, 200);
assert.equal((await climate.json()).cmd, "climate on 22");

const timers = [{ on: true, time: "07:30", days: "12345", dur: 30, temp: 22 }];
assert.equal((await post("/api/schedule", { ...admin, "Content-Type": "application/json" },
  JSON.stringify({ timers }))).status, 200);
assert.deepEqual((await (await request("/api/schedule", { headers: admin })).json()).timers, timers);

const snapshot = { at: Math.floor(Date.now() / 1000), soh: 98.4, odometerKm: 12847 };
assert.equal((await post("/api/health/history/save", { ...admin, "Content-Type": "application/json" },
  JSON.stringify({ snapshot }))).status, 200);
const history = await request("/api/health/history", { headers: admin });
assert.equal(history.status, 200);
assert.equal((await history.json()).records.length, 1);

const issue = await post("/api/pair/issue", admin);
assert.equal(issue.status, 200);
const { url, expiresIn } = await issue.json();
assert.equal(expiresIn, 600);
assert.equal(new URL(url).origin, origin);
const pair = { "X-Q05-Pair-Code": new URL(url).hash.slice(1) };
assert.equal((await post("/pair", { ...pair, Origin: "https://example.test" })).status, 403);
const redeemed = await Promise.all([post("/pair", { ...pair, Origin: origin }), post("/pair", { ...pair, Origin: origin })]);
assert.deepEqual(redeemed.map(response => response.status).sort(), [204, 401]);
const paired = { Cookie: cookie(redeemed.find(response => response.status === 204)) };
const state = await request("/api/state", { headers: paired });
assert.equal(state.status, 200);
assert.equal(state.headers.get("cache-control"), "no-store");
const actual = (await state.json()).state;
for (const field of Object.keys(sample)) assert.equal(actual[field], sample[field], field);
assert.equal(actual.appBuild, 438);

assert.equal((await post("/api/pair/revoke", admin)).status, 204);
assert.equal((await request("/api/state", { headers: paired })).status, 401);
assert.equal((await request("/api/state", { headers: { Cookie: cookie(login) } })).status, 200);
console.log("Локальный прогон полного профиля: интерфейс, отчёт, команды, расписание, история, привязка и отзыв прошли.");
