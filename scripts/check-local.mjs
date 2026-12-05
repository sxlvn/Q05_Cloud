import assert from "node:assert/strict";
import { once } from "node:events";
import { spawn, spawnSync } from "node:child_process";
import { setTimeout as delay } from "node:timers/promises";
import { fileURLToPath } from "node:url";
import { connect, origin, sample } from "./local-client.mjs";

const port = new URL(origin).port;
const client = await connect();
const wrangler = fileURLToPath(new URL("../node_modules/wrangler/bin/wrangler.js", import.meta.url));
const toolkit = { ...process.env, WRANGLER_SEND_METRICS: "false" };

async function withWorker(run) {
  const child = spawn(process.execPath, [
    wrangler, "dev", "--config", "server/wrangler.toml", "--local", "--ip", "127.0.0.1", "--port", port,
  ], { env: toolkit, stdio: "ignore" });
  try {
    for (let attempt = 0; attempt < 120; attempt++) {
      if (child.exitCode !== null) throw new Error("Wrangler завершился до запуска");
      const ready = await client.request("/login", { signal: AbortSignal.timeout(1000) }).catch(() => null);
      if (ready?.status === 200) return await run();
      await delay(250);
    }
    throw new Error("Wrangler не запустился");
  } finally {
    if (child.exitCode === null && child.pid) {
      const stopped = once(child, "exit");
      if (process.platform === "win32") {
        spawnSync("taskkill.exe", ["/PID", String(child.pid), "/T", "/F"], { stdio: "ignore" });
      } else {
        child.kill();
      }
      await Promise.race([stopped, delay(5000, undefined, { ref: false })]);
    }
  }
}

const busy = await client.request("/login", { signal: AbortSignal.timeout(1000) }).catch(() => null);
if (busy) throw new Error("Порт стенда уже занят. Выберите другой Q05_LOCAL_PORT.");

await withWorker(async () => {
  const smoke = spawn(process.execPath, ["scripts/smoke.mjs"], { env: toolkit, stdio: "inherit" });
  const [code] = await once(smoke, "exit");
  assert.equal(code, 0);
});

await withWorker(async () => {
  const response = await client.request("/api/state", { headers: client.admin });
  assert.equal(response.status, 200);
  const actual = (await response.json()).state;
  for (const field of Object.keys(sample)) assert.equal(actual[field], sample[field], field);
});
console.log("Состояние имитатора сохранилось после перезапуска Worker.");
