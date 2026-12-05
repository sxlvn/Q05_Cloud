import assert from "node:assert/strict";
import test from "node:test";
import worker from "../server/worker.js";

test("HTTPS-стенд разрешает один origin и оставляет доступ через приглашение", async () => {
  const origin = "https://sandbox.example.test";
  const env = {
    Q05_PROFILE: "https-sandbox",
    Q05_PUBLIC_ORIGIN: origin,
    Q05_PAIRING_ENABLED: "1",
  };
  const get = (url, init) => worker.fetch(new Request(url, init), env);
  assert.equal((await get("http://sandbox.example.test/login")).status, 403);
  assert.equal((await get("https://other.example.test/login")).status, 403);
  assert.equal((await get(origin + "/login")).status, 200);
  assert.equal((await get(origin + "/login", { method: "POST" })).status, 405);
  assert.equal((await get(origin + "/api/state")).status, 401);
  assert.equal((await get(origin + "/api/pair/issue", { method: "POST" })).status, 401);
  assert.equal((await get(origin + "/api/command", { method: "POST" })).status, 404);
});
