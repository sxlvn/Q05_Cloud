import { readFile, writeFile } from "node:fs/promises";

const action = process.argv[2];
if (!["check", "report", "command", "status", "invite", "revoke"].includes(action)) {
  throw new Error("Укажите check, report, command, status, invite или revoke");
}
const config = await readFile(new URL("../server/wrangler.selfhosted.toml", import.meta.url), "utf8");
const hostname = /^Q05_PUBLIC_ORIGIN = "(https:\/\/q05-[a-z0-9-]+\.[a-z0-9-]+\.workers\.dev)"$/m.exec(config);
if (!hostname) throw new Error("Конфигурация самостоятельного Worker не найдена");
const origin = hostname[1];
const profile = /^Q05_PROFILE = "(selfhosted)"$/m.exec(config)?.[1];
if (!profile) throw new Error("Конфигурация не является самостоятельным профилем");

const request = (path, init) => fetch(origin + path, {
  redirect: "manual", signal: AbortSignal.timeout(15000), ...init,
});
const expect = (label, response, status) => {
  if (response.status !== status) {
    throw new Error(label + ": ожидался " + status + ", получен " + response.status);
  }
  return response;
};

const keys = JSON.parse(await readFile(new URL("../server/.env.selfhosted-secrets.json", import.meta.url), "utf8"));
const admin = { Authorization: "Bearer " + keys.Q05_ADMIN_KEY };
const device = { "X-Token": keys.Q05_DEVICE_TOKEN, "Content-Type": "application/json" };

if (action === "check") {
  const demo = expect("/demo", await request("/demo"), 200);
  const demoText = await demo.text();
  if (!/Q05 Cloud/.test(demoText)) throw new Error("Демо вернуло не страницу Q05 Cloud");
  expect("/", await request("/"), 303);
  expect("/login", await request("/login"), 200);
  expect("/api/state", await request("/api/state"), 401);
  expect("/api/command", await request("/api/command", { method: "POST" }), 401);
  expect("/api/push/count", await request("/api/push/count"), 401);
  expect("/api/health/history", await request("/api/health/history"), 401);
  expect("/api/camera/access", await request("/api/camera/access"), 401);
  expect("/api/night", await request("/api/night"), 401);
  const version = expect("/api/version", await request("/api/version", { headers: admin }), 200);
  const info = await version.json();
  if (!Number.isInteger(info.pageBuild) || !Number.isInteger(info.versionCode)) {
    throw new Error("/api/version не содержит versionCode и pageBuild");
  }
  console.log("Публичное демо доступно, приватные маршруты требуют авторизации, версия " +
    info.versionName + " / " + info.versionCode + ", PWA " + info.pageBuild + ".");
  process.exit(0);
}


if (action === "status") {
  const response = expect("/api/state", await request("/api/state", { headers: admin }), 200);
  const data = await response.json();
  const at = Number(data?.state?.at);
  console.log("Состояние получено: заряд " + data?.state?.soc + "%, отчёт " +
    (Number.isFinite(at) ? new Date(at * 1000).toISOString() : "отсутствует") + ".");
} else if (action === "report") {
  const report = {
    appBuild: Number(keys.Q05_REPORT_APP_BUILD) || 1,
    appVersion: "selfhosted-check",
    soc: 64, range: 264, cabin: 21.5, outside: -4.5, odometerKm: 12847,
    climate: true, locked: true, plugged: false, charging: false,
    tpms: [2.4, 2.4, 2.5, 2.5], gps: { lat: 0, lng: 0, acc: 8 },
  };
  expect("/api/status", await request("/api/status", {
    method: "POST", headers: device, body: JSON.stringify(report),
  }), 200);
  console.log("Worker принял полный отчёт в форме приложения ГУ.");
} else if (action === "command") {
  const queued = expect("/api/command", await request("/api/command", {
    method: "POST", headers: { ...admin, "Content-Type": "application/json" }, body: JSON.stringify({ cmd: "status" }),
  }), 200);
  const item = (await queued.json()).queued;
  const polled = expect("/api/poll", await request("/api/poll", { headers: device }), 200);
  const command = await polled.json();
  if (command.id !== item.id || command.cmd !== "status") throw new Error("Очередь вернула другую команду");
  const denied = expect("/api/command", await request("/api/command", {
    method: "POST", headers: { ...admin, "Content-Type": "application/json" },
    body: JSON.stringify({ cmd: "shell echo test" }),
  }), 403);
  await denied.text();
  console.log("Команда поставлена в очередь и выдана устройству, неизвестная команда отклонена.");
} else {
  const route = "/api/pair/" + (action === "invite" ? "issue" : "revoke");
  const response = expect(route, await request(route, { method: "POST", headers: admin }), action === "invite" ? 200 : 204);
  if (action === "invite") {
    const { url } = await response.json();
    if (new URL(url).origin !== origin) throw new Error("Адрес приглашения не совпадает с адресом Worker");
    await writeFile(new URL("../.local-invite.txt", import.meta.url), url, { mode: 0o600 });
    console.log("Одноразовое приглашение сохранено в .local-invite.txt.");
  } else {
    console.log("Сессии по приглашениям отозваны.");
  }
}
