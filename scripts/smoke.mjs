import assert from "node:assert/strict";
import { connect, origin, sample } from "./local-client.mjs";

const { request, password, admin, device } = await connect();
const post = (path, headers, body) => request(path, { method: "POST", headers, body });
const cookie = response => response.headers.get("set-cookie").split(";")[0];

for (const path of ["/demo", "/install", "/sw.js", "/manifest.webmanifest", "/demo-manifest.webmanifest",
  "/app-icon-192.png", "/fonts/roboto-cyrillic.woff2", "/login"]) {
  assert.equal((await request(path)).status, 200, path);
}
assert.equal((await request("/")).status, 303);
assert.equal((await request("/api/state")).status, 401);
assert.equal((await post("/api/status", {}, "{}")).status, 401);
assert.equal((await post("/api/status", admin, "{}")).status, 403);
assert.equal((await post("/api/status", device, "{}")).status, 400);
assert.equal((await post("/api/command", admin, "{}")).status, 404);
assert.equal((await post("/api/pair/issue", {})).status, 401);
assert.equal((await post("/api/status", device, JSON.stringify(sample))).status, 200);

const login = await post("/login", { Origin: origin, "Content-Type": "application/x-www-form-urlencoded" },
  new URLSearchParams({ password }));
assert.equal(login.status, 303);
assert.match(login.headers.get("set-cookie"), /Secure; HttpOnly; SameSite=Lax/);
assert.equal((await request("/", { headers: { Cookie: cookie(login) } })).status, 200);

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

assert.equal((await post("/api/pair/revoke", admin)).status, 204);
assert.equal((await request("/api/state", { headers: paired })).status, 401);
assert.equal((await request("/api/state", { headers: { Cookie: cookie(login) } })).status, 200);
console.log("Локальный прогон Worker, входа, имитатора, привязки и отзыва прошёл.");
