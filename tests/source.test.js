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

test("Worker отклоняет неразрешённое окружение и закрывает приватные маршруты", async () => {
  const remote = await worker.fetch(new Request("https://example.test/demo"), {});
  assert.equal(remote.status, 403);
  // Без сессии и ключей действующий профиль отвечает 401, а не 404: маршрут
  // существует, но требует роли. Так же ведёт себя опубликованный Q05 Cloud.
  for (const path of ["/api/command", "/api/poll", "/api/camera/access", "/api/push/subscribe",
    "/api/wake/ws", "/warmcfg.apk", "/status.html", "/api/health/history"]) {
    const response = await worker.fetch(new Request("http://localhost" + path), {});
    assert.equal(response.status, 401, path);
  }
  const adminEnv = { Q05_ADMIN_KEY: "a".repeat(64) };
  const admin = { Authorization: "Bearer " + "a".repeat(64) };
  // Служебные пути закрыты для любого внешнего запроса без сессии.
  for (const path of ["/internal/pair/session", "/cron"]) {
    const response = await worker.fetch(new Request("http://localhost" + path, { headers: admin }), adminEnv);
    assert.equal(response.status, 401, path);
  }
});
