import assert from "node:assert/strict";
import { readFile, access } from "node:fs/promises";
import { Script } from "node:vm";
import test from "node:test";
import worker from "../server/worker.js";

test("манифесты и скрипты страниц", async () => {
  const web = new URL("../server/web/", import.meta.url);
  const manifest = JSON.parse(await readFile(new URL("manifest.webmanifest", web), "utf8"));
  for (const icon of manifest.icons) await access(new URL(icon.src.substring(1), web));
  for (const name of ["index.html", "status.html", "install.html"]) {
    const html = await readFile(new URL(name, web), "utf8");
    for (const [, js] of html.matchAll(/<script\b[^>]*>([\s\S]*?)<\/script>/gi)) new Script(js);
  }
  new Script(await readFile(new URL("sw.js", web), "utf8"));
});

test("Worker отклоняет нелокальный браузер и закрытые маршруты", async () => {
  const remote = await worker.fetch(new Request("https://example.test/demo"), {});
  assert.equal(remote.status, 403);
  for (const path of ["/api/command", "/api/poll", "/api/camera/access", "/api/push/subscribe",
    "/api/wake/ws", "/warmcfg.apk", "/internal/pair/session", "/status.html"]) {
    const response = await worker.fetch(new Request("http://localhost" + path), {});
    assert.equal(response.status, 404);
  }
  const command = await worker.fetch(new Request("http://localhost/api/command", {method:"POST"}), {});
  assert.equal(command.status, 404);
});
