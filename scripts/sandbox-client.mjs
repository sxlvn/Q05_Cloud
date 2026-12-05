import { readFile, writeFile } from "node:fs/promises";
import { sample } from "./local-client.mjs";

const action = process.argv[2];
if (!["check", "report", "invite", "revoke"].includes(action)) {
  throw new Error("Укажите check, report, invite или revoke");
}
const config = await readFile(new URL("../server/wrangler.sandbox.toml", import.meta.url), "utf8");
const hostname = /^Q05_PUBLIC_ORIGIN = "(https:\/\/q05-sandbox-[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev)"$/m.exec(config);
if (!hostname) throw new Error("Конфигурация отдельного HTTPS-стенда не найдена");
const origin = hostname[1];
const profile = /^Q05_PROFILE = "(https-sandbox|https-vehicle)"$/m.exec(config)?.[1];
if (!profile) throw new Error("Неизвестный профиль стенда");
const request = (path, init) => fetch(origin + path, { redirect: "error", signal: AbortSignal.timeout(15000), ...init });

if (action === "check") {
  const [demo, privateState] = await Promise.all([request("/demo"), request("/api/state")]);
  if (demo.status !== 200 || privateState.status !== 401) throw new Error("Проверка изоляции не прошла");
  console.log("Демо доступно, приватное состояние требует авторизации.");
} else {
  const keys = JSON.parse(await readFile(new URL("../server/.env.sandbox-secrets.json", import.meta.url), "utf8"));
  if (![keys.Q05_ADMIN_KEY, keys.Q05_DEVICE_TOKEN].every(key => /^[a-f0-9]{64}$/.test(key ?? ""))) {
    throw new Error("Локальные ключи стенда отсутствуют или имеют неверный формат");
  }
  const route = action === "report" ? "/api/status" : "/api/pair/" + (action === "invite" ? "issue" : "revoke");
  const headers = action === "report"
    ? { "X-Token": keys.Q05_DEVICE_TOKEN, "Content-Type": "application/json" }
    : { Authorization: "Bearer " + keys.Q05_ADMIN_KEY };
  const response = await request(route, {
    method: "POST", headers, body: action === "report" ? JSON.stringify(profile === "https-vehicle" ? { ...sample, appBuild: 438 } : sample) : undefined,
  });
  if (!response.ok) throw new Error("Worker отклонил запрос (" + response.status + ")");
  if (action === "invite") {
    const { url } = await response.json();
    if (new URL(url).origin !== origin) throw new Error("Адрес приглашения не совпадает с адресом Worker");
    await writeFile(new URL("../.local-invite.txt", import.meta.url), url, { mode: 0o600 });
    console.log("Одноразовое приглашение сохранено в .local-invite.txt.");
  } else {
    console.log(action === "report" ? "Worker получил синтетический отчёт." : "Сессии по приглашениям отозваны.");
  }
}
