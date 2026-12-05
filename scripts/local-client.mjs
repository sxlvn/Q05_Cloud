import { parseEnv } from "node:util";
import { readFile } from "node:fs/promises";

const port = process.env.Q05_LOCAL_PORT ?? "8787";
if (!/^[0-9]{1,5}$/.test(port) || Number(port) < 1024 || Number(port) > 65535) {
  throw new Error("Порт должен быть числом от 1024 до 65535");
}
export const origin = "http://localhost:" + Number(port);
export const sample = { soc: 64, range: 264, cabin: 21.5 };

export async function connect() {
  const values = parseEnv(await readFile(new URL("../server/.dev.vars", import.meta.url), "utf8"));
  for (const name of ["Q05_ADMIN_KEY", "Q05_DEVICE_TOKEN", "Q05_WEB_PASSWORD"]) {
    if (!/^[a-f0-9]{64}$/.test(values[name] ?? "")) {
      throw new Error("Сначала создайте локальную конфигурацию через setup-local.mjs");
    }
  }
  return {
    password: values.Q05_WEB_PASSWORD,
    admin: { Authorization: "Bearer " + values.Q05_ADMIN_KEY },
    device: { "X-Token": values.Q05_DEVICE_TOKEN, "Content-Type": "application/json" },
    request(path, init) {
      if (!path.startsWith("/") || path.startsWith("//")) throw new Error("Ожидался локальный путь");
      return fetch(origin + path, { redirect: "manual", ...init });
    },
  };
}
