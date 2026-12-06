import { invalidReport, projectVehicleReport, readBoundedJson, reportTooLarge } from "./vehicle-report.js";
import { CameraRelay } from "./camera.js";
import { Q05Push } from "./push.js";

// Для самопроверки шифрования Web Push: сюда кладём последнее тело.
let lastPushProbe = null;

/**
 * Q05 cloud на Cloudflare Workers.
 *
 * Заменяет server/cloud.py: очередь команд, состояние машины, история.
 * Одно состояние на всю систему — Durable Object "q05".
 *
 * API (как в питоновской версии):
 *   POST /api/command {"cmd":"status"}   — положить команду в очередь
 *   GET  /api/poll?wait=N                — забрать команду (агенту)
 *   POST /api/status  {...}              — прислать состояние (агент)
 *   GET  /api/state                      — состояние + очередь (телефон)
 *   GET  /                               — отладочная панель
 */

const TOKEN = "q05demo";
const VERSION_CODE = 314;
const MANUAL_COMMAND_TTL = 1800;
// Пределы защищают Durable Object от переполнения очередью и расписанием
// при ошибке клиента или украденной сессии. Значения выше любых штатных сценариев.
const MAX_QUEUE = 200;
const MAX_TIMERS = 32;
const BODY_LIMITS = new Map([
  ["/api/schedule", 16384],
  ["/api/sentry", 1024],
  ["/api/admin/cert", 1024],
  ["/api/push/subscribe", 8192],
  ["/api/push/preferences", 8192],
  ["/api/push/unsubscribe", 2048],
  ["/api/push/test", 4096],
]);
const VERSION_NAME = "5.66";
// Номер сборки PWA. Не связан с версией APK для OTA: страница сверяет его
// отдельно от versionCode, иначе обновление приложения вызывало бы лишнюю
// перезагрузку интерфейса.
const PAGE_BUILD = 314;

/** Часовой пояс владельца: IANA-идентификатор из Q05_TIMEZONE. */
const DEFAULT_TIMEZONE = "Asia/Irkutsk";

function timeZone(env) {
  const value = typeof env.Q05_TIMEZONE === "string" ? env.Q05_TIMEZONE.trim() : "";
  const candidate = value || DEFAULT_TIMEZONE;
  try {
    new Intl.DateTimeFormat("en-US", { timeZone: candidate }).format(new Date());
    return candidate;
  } catch {
    return "UTC";
  }
}

/** Местные дата, время и день недели для расписания. */
function localNow(env) {
  const formatter = new Intl.DateTimeFormat("en-CA", {
    timeZone: timeZone(env), year: "numeric", month: "2-digit", day: "2-digit",
    hour: "2-digit", minute: "2-digit", weekday: "short", hour12: false,
  });
  const parts = {};
  for (const part of formatter.formatToParts(new Date())) parts[part.type] = part.value;
  const days = { Sun: 7, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6 };
  return {
    hh: parts.hour === "24" ? "00" : parts.hour,
    mm: parts.minute,
    iso: days[parts.weekday] || 1,
    today: parts.year + "-" + parts.month + "-" + parts.day,
  };
}

/** Подтверждённый SHA-256 APK; пусто — OTA запрещена. */
function otaSha(env) {
  const value = typeof env.Q05_OTA_SHA256 === "string" ? env.Q05_OTA_SHA256.trim().toLowerCase() : "";
  return /^[a-f0-9]{64}$/.test(value) ? value : "";
}

function versionInfo(env) {
  const code = Number(env.Q05_OTA_VERSION_CODE);
  const name = env.Q05_OTA_VERSION_NAME;
  return {
    versionCode: Number.isInteger(code) && code > 0 && code <= 2147483647 ? code : VERSION_CODE,
    versionName: typeof name === "string" && /^[0-9][A-Za-z0-9._-]{0,47}$/.test(name) ? name : VERSION_NAME,
    pageBuild: PAGE_BUILD,
    timezone: timeZone(env),
    apkSha256: otaSha(env) || null,
  };
}
const INSTALL_ASSETS = new Set([
  "/install",
  "/install/",
  "/install.html",
  "/apple-touch-icon.png",
  "/app-icon-192.png",
  "/app-icon-512.png",
  "/manifest.webmanifest",
  // Необязательный голосовой пакет: файлы не входят в поставку, но маршрут
  // остаётся штатным, если владелец добавит их в server/web.
  "/tts-pack-v1.part1",
  "/tts-pack-v1.part2",
]);
const WEB_SESSION_AGE = 30 * 24 * 60 * 60;
const PAIR_CODE_AGE = 10 * 60;
const PAIR_TOKEN = /^[a-f0-9]{64}$/;
// Простое ограничение попыток входа в памяти изолята. Против распределённого
// перебора дополнительно включайте Cloudflare Rate Limiting на /login и /pair.
const LOGIN_LIMIT = 10;
const LOGIN_WINDOW_MS = 5 * 60 * 1000;
const loginAttempts = new Map();

function clientKey(request) {
  return request.headers.get("CF-Connecting-IP") || "local";
}

function loginBlocked(key) {
  const now = Date.now();
  const list = (loginAttempts.get(key) || []).filter(at => now - at < LOGIN_WINDOW_MS);
  loginAttempts.set(key, list);
  return list.length >= LOGIN_LIMIT;
}

function noteLoginFailure(key) {
  const now = Date.now();
  const list = (loginAttempts.get(key) || []).filter(at => now - at < LOGIN_WINDOW_MS);
  list.push(now);
  loginAttempts.set(key, list);
  if (loginAttempts.size > 1000) loginAttempts.clear();
}

function clearLoginFailures(key) {
  loginAttempts.delete(key);
}

function pairingToken() {
  return Array.from(crypto.getRandomValues(new Uint8Array(32)), byte => byte.toString(16).padStart(2, "0")).join("");
}

async function pairingDigest(token) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(token));
  return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, "0")).join("");
}

function pairingObject(env) {
  return env.Q05.get(env.Q05.idFromName("q05"));
}

async function pairingRequest(env, action, body) {
  return pairingObject(env).fetch("https://do.internal/internal/pair/" + action, {
    method: "POST",
    body: JSON.stringify(body),
  });
}

function pairingPage() {
  return new Response(`<!doctype html><html lang="ru"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer"><title>Привязка Q05 Cloud</title>
<h1>Привязка телефона к Q05</h1>
<form><button type="submit">Подключить этот телефон</button></form>
<p id="result" role="status"></p>
<script>
const code = location.hash.slice(1);
history.replaceState(null, "", "/pair");
const form = document.querySelector("form");
const result = document.getElementById("result");
if (!/^[a-f0-9]{64}$/.test(code)) {
  form.hidden = true;
  result.textContent = "Откройте свежую ссылку привязки от организатора.";
}
form.addEventListener("submit", async event => {
  event.preventDefault();
  form.querySelector("button").disabled = true;
  try {
    const response = await fetch("/pair", {method:"POST", headers:{"X-Q05-Pair-Code":code}});
    if (response.ok) return location.replace("/");
    result.textContent = "Ссылка истекла или уже использована. Запросите новую.";
  } catch {
    result.textContent = "Нет связи. Попробуйте ещё раз.";
    form.querySelector("button").disabled = false;
  }
});
</script></html>`, {headers: {"content-type": "text/html; charset=utf-8", "cache-control": "no-store"}});
}

async function webSessionSignature(password, expires) {
  const encoder = new TextEncoder();
  const key = await crypto.subtle.importKey("raw", encoder.encode(password),
    { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const signature = await crypto.subtle.sign("HMAC", key, encoder.encode("q05-session:" + expires));
  return Array.from(new Uint8Array(signature), byte => byte.toString(16).padStart(2, "0")).join("");
}

function loginPage(invalid = false, streamTest = false) {
  return new Response(`<!doctype html><html lang="ru"><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<link rel="apple-touch-icon" href="/apple-touch-icon.png?v=202">
<title>Вход · Q05 Cloud</title>
<style>
:root{color-scheme:dark}body{margin:0;background:#111418;color:#f1f3f5;font:16px system-ui;min-height:100dvh;display:grid;place-items:center}
main{width:min(20rem,calc(100% - 3rem));padding:1.25rem;box-sizing:border-box;background:#191e24;border:1px solid #323940;border-radius:1rem}
h1{font-size:1.25rem;margin:0 0 1.25rem}form{display:grid;gap:.7rem}input,button{box-sizing:border-box;width:100%;min-height:46px;background:#242b33;color:inherit;border:1px solid #49535f;border-radius:.55rem;padding:.55rem .75rem;font:inherit}
p{margin:0;color:#ffb4a9}
</style>
<main><h1>Q05 Cloud</h1><form action="/login${streamTest ? "?streamTest=1" : ""}" method="post">
<label for="password">Пароль</label>
<input id="password" name="password" type="password" autocomplete="current-password" required>
${invalid ? '<p role="alert">Неверный пароль.</p>' : ""}
<button type="submit">Войти</button></form></main></html>`, {
    status: invalid ? 401 : 200,
    headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store",
      "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'" },
  });
}

function normalizeCharging(state) {
  const {amps, kw} = state.chargeMetrics || {};
  if (state.plugged === false || (amps === 0 && !(Number.isFinite(kw) && kw > 0))) {
    state.charging = false;
  }
  return state;
}

/** Защита от огромных тел: по заголовку Content-Length до чтения тела. */
function tooLarge(request, limit) {
  const raw = request.headers.get("content-length");
  const len = Number(raw);
  return Number.isFinite(len) && len > limit;
}

function isUserCommand(cmd) {
  if (/^pulse_preheat (?:start|stop)$/.test(cmd)) return true;
  if (cmd === "status") return true;
  if (/^(?:lightmode (?:off|position|auto)|lightsalloff|lights_flash|lights_honk|hazard_flash|horn|horn_beep|find_flash_horn|health|battery_health|trips|trip_energy|gps|battery_preheat(?: (?:on|off) (?:[01]?[0-9]|2[0-3]):[0-5][0-9]|init|state)?|battery_preheat_schedule(?: (?:[01]?[0-9]|2[0-3]):[0-5][0-9])?|dome (?:on|off)|mirror (?:fold|unfold)|seatctl (?:driver|passenger) (?:heat|vent) [0-3]|support12v(?: on (?:[5-9]|[12][0-9]|30)| off| state)?)$/.test(cmd)) return true;
  if (cmd.startsWith("setting pref.")) {
    if (/^setting pref\.(?:(?:autobook|adb-auto|guard|avas-auto|voice-events|voice-charge-(?:plug|start|end|cut)) [01]|voice-out (?:cabin|outside)|voice-vol-(?:cabin|out) (?:[5-9]|[1-9][0-9]|100))$/.test(cmd)) return true;
    return /^setting pref\.(?:(?:climate-enabled|ac-allowed|drive-enabled|seat-enabled) [01]|climate-temp (?:17\.5|(?:1[89]|2[0-9]|3[0-2])\.0|32\.5)|drive-mode [12346]|seat-(?:driver|passenger)-(?:(?:heat|vent) [0-3]|min (?:[0-9]|[1-5][0-9]|60)))$/.test(cmd);
  }
  if (cmd.startsWith("setting ")) {
    return /^setting (?:(?:voice-doors|voice-trunk|voice-tires) [01]|book-time (?:[01][0-9]|2[0-3]):[0-5][0-9])$/.test(cmd);
  }
  return /^(?:lock|unlock|trunk(?: close)?|find|sentry(?: off)?|headlights (?:on|off)|windows (?:off|15|100)|window [0-3] (?:100|[0-9]{1,2})|chargelimit (?:[5-9][05]|100)|book (?:cancel|time (?:[01][0-9]|2[0-3]):[0-5][0-9])|timer [12] off|climate (?:off|(?:on|temp) (?:1[6-9]|2[0-9]|3[0-2])(?:\.[0-9])?|fan [1-8]|airflow [1-7]|(?:recirc|ac|auto|defrost|rearheat) (?:on|off))|settings)$/.test(cmd);
}

/**
 * Привязка сборки: список SHA-256 сертификатов подписи APK.
 * Хранится в отдельном Durable Object Q05Cert (новый класс => актуальный код
 * сразу, в отличие от давно живущего Q05). Пустой список = проверка выключена.
 */
let certCache = { at: 0, list: null };

async function allowedCerts(env) {
  if (certCache.list && Date.now() - certCache.at < 60000) return certCache.list;
  try {
    const res = await env.Q05CERT.get(env.Q05CERT.idFromName("certs"))
      .fetch("https://do.internal/list");
    const data = await res.json();
    certCache = { at: Date.now(), list: Array.isArray(data.certs) ? data.certs : [] };
  } catch (e) {
    certCache = { at: Date.now(), list: certCache.list || [] };
  }
  return certCache.list;
}

function certForbidden() {
  return new Response(JSON.stringify({ error: "cert_not_allowed" }), {
    status: 403, headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}

/** ---------- История здоровья батареи ---------- */
const BH_INTERVALS = new Set([7, 14, 30]);
const BH_STALE_SEC = 1800; // снимок должен быть получен от машины не раньше 30 минут назад

function bhNum(v) {
  if (typeof v === "number" && Number.isFinite(v)) return v;
  if (typeof v === "string" && v.trim() !== "" && Number.isFinite(Number(v))) return Number(v);
  return null;
}
function bhStr(v, max) {
  return typeof v === "string" && v ? v.slice(0, max || 120) : null;
}
function bhArr(v) {
  if (!Array.isArray(v)) return null;
  const out = v.slice(0, 64).map(bhNum).filter((x) => x != null);
  return out.length ? out : null;
}
function sanitizeHealthSnapshot(raw) {
  if (!raw || typeof raw !== "object") return null;
  const at = bhNum(raw.at != null ? raw.at : raw.ts);
  const soh = bhNum(raw.soh);
  if (at == null || soh == null) return null;
  return {
    at: Math.round(at),
    odometerKm: bhNum(raw.odometerKm),
    soh: soh,
    sohSource: bhStr(raw.sohSource),
    remainingKwh: bhNum(raw.remainingKwh),
    capacityKwh: bhNum(raw.capacityKwh),
    factoryKwh: bhNum(raw.factoryKwh),
    currentKwh: bhNum(raw.currentKwh),
    socPct: bhNum(raw.socPct),
    energyKwh: bhNum(raw.energyKwh != null ? raw.energyKwh : raw.remainingKwh),
    cellMinMv: bhNum(raw.cellMinMv),
    cellMaxMv: bhNum(raw.cellMaxMv),
    cellAvgMv: bhNum(raw.cellAvgMv),
    cellMinIdx: bhNum(raw.cellMinIdx),
    cellMaxIdx: bhNum(raw.cellMaxIdx),
    cellDeltaMv: bhNum(raw.cellDeltaMv),
    tempMin: bhNum(raw.tempMin),
    tempMax: bhNum(raw.tempMax),
    tempAvg: bhNum(raw.tempAvg),
    temps: bhArr(raw.temps),
    currentA: bhNum(raw.currentA != null ? raw.currentA : raw.packCurrent),
    insulationMOhm: bhNum(raw.insulationMOhm),
    charging: raw.charging === true ? true : raw.charging === false ? false : null,
    frameTime: bhStr(raw.frameTime, 60),
  };
}
function bhForward(env, request, doPath) {
  const u = new URL(request.url);
  u.pathname = doPath;
  const id = env.Q05.idFromName("q05");
  return env.Q05.get(id).fetch(new Request(u.toString(), request));
}

export default {
  async scheduled(event, env, ctx) {
    const id = env.Q05.idFromName("q05");
    ctx.waitUntil(env.Q05.get(id).fetch("https://do.internal/cron"));

    // Ночной журнал: раз в минуту снимаем срез состояния в отдельный объект.
    if (env.Q05NIGHT) {
      ctx.waitUntil((async () => {
        try {
          const qid = env.Q05.idFromName("q05");
          const res = await env.Q05.get(qid).fetch("https://do.internal/api/state",
            { headers: { "X-Token": TOKEN } });
          const j = await res.json();
          const s = normalizeCharging(j.state || {});
          if (env.Q05PUSH) {
            const pid = env.Q05PUSH.idFromName("push");
            await env.Q05PUSH.get(pid).fetch("https://do.internal/evaluate", {
              method: "POST",
              body: JSON.stringify(s),
            });
          }
          const nid = env.Q05NIGHT.idFromName("night");
          await env.Q05NIGHT.get(nid).fetch("https://do.internal/point", {
            method: "POST",
            body: JSON.stringify({
              t: Math.floor(Date.now() / 1000),
              at: s.at || null,
              soc: s.soc === undefined ? null : s.soc,
              range: s.range === undefined ? null : s.range,
              cabin: s.cabin === undefined ? null : s.cabin,
              outside: s.outside === undefined ? null : s.outside,
              climate: s.climate === undefined ? null : s.climate,
              queue: (j.queue || []).length,
              ver: s.appVersion || null,
              build: s.appBuild || null,
            }),
          });
        } catch (e) { }
      })());
    }
  },
  async fetch(request, env) {
    const url = new URL(request.url);
    const path = url.pathname;
    const local = ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname);
    const external = !local && url.protocol === "https:" && url.origin === env.Q05_PUBLIC_ORIGIN;
    const sandbox = external && env.Q05_PROFILE === "https-sandbox";
    const vehicle = external && env.Q05_PROFILE === "https-vehicle";
    // Полный самостоятельный профиль: весь набор функций действующего Q05 Cloud.
    const hosted = external && env.Q05_PROFILE === "selfhosted";
    if (!local && !sandbox && !vehicle && !hosted) {
      return new Response("Окружение не разрешено конфигурацией Worker.", { status: 403 });
    }
    const full = local || hosted;
    const method = request.method;
    const isRead = method === "GET" || method === "HEAD";
    const publicPage = /^\/(?:demo\/?|demo-manifest\.webmanifest|install\/?|install\.html)$/.test(path);
    const publicAsset = /^\/(?:app-icon-(?:192|512)\.png|apple-touch-icon\.png|logo-titanium\.png|manifest\.webmanifest|sw\.js|fonts\/roboto-(?:latin|cyrillic)\.woff2)$/.test(path);
    // Урезанные профили стенда отдают только публичные страницы и телеметрию.
    // Полный профиль повторяет маршрутизацию действующего Q05 Cloud, где
    // доступ определяют проверки ролей ниже, а не список путей.
    if (!full) {
      const allowed = (isRead && (publicPage || publicAsset || path === "/" || path === "/index.html"))
        || ((method === "GET" || method === "POST") && (path === "/login" || path === "/pair"))
        || (method === "POST" && ["/api/pair/issue", "/api/pair/revoke", "/api/status"].includes(path))
        || (method === "GET" && path === "/api/state")
        || (vehicle && method === "GET" && path === "/api/poll");
      if (!allowed) return new Response(null, { status: 404, headers: { "cache-control": "no-store" } });
    }
    if (isRead && publicAsset && env.ASSETS) return env.ASSETS.fetch(request);
    if (isRead && ["/install", "/install/"].includes(path) && env.ASSETS) {
      return env.ASSETS.fetch(new Request(new URL("/install.html", url), request));
    }
    if ((request.method === "GET" || request.method === "HEAD") && INSTALL_ASSETS.has(path) && env.ASSETS) {
      return env.ASSETS.fetch(request);
    }
    // Публичный демонстрационный режим: без авторизации, без доступа к автомобилю.
    const DEMO_PUBLIC_ASSETS = new Set([
      "/logo-titanium.png",
      "/app-icon-192.png", "/app-icon-512.png", "/apple-touch-icon.png",
      "/manifest.webmanifest", "/sw.js",
    ]);
    if ((request.method === "GET" || request.method === "HEAD") && env.ASSETS) {
      const demoPath = path.replace(/\/+$/, "");
      if (path === "/demo-manifest.webmanifest") {
        const demoManifest = {
          id: "/demo",
          name: "Q05 Cloud",
          short_name: "Q05 Cloud",
          description: "Демонстрационная версия Q05 Cloud",
          start_url: "/demo",
          scope: "/demo",
          display: "standalone",
          orientation: "portrait",
          background_color: "#0a0a0b",
          theme_color: "#0a0a0b",
          lang: "ru",
          icons: [
            { src: "/app-icon-192.png", sizes: "192x192", type: "image/png", purpose: "any" },
            { src: "/app-icon-512.png", sizes: "512x512", type: "image/png", purpose: "any maskable" },
          ],
        };
        return new Response(JSON.stringify(demoManifest, null, 1), {
          status: 200,
          headers: { "content-type": "application/manifest+json; charset=utf-8", "cache-control": "no-store" },
        });
      }
      if (demoPath === "/demo") {
        const assetUrl = new URL(request.url);
        assetUrl.pathname = "/index.html";
        assetUrl.search = "";
        const demoResponse = await env.ASSETS.fetch(new Request(assetUrl.toString(), {
          method: request.method,
          headers: request.headers,
        }));
        let demoHtml = await demoResponse.text();
        // Демо устанавливается на домашний экран как отдельное PWA со своим манифестом.
        const demoHead = [
          '<link rel="manifest" href="/demo-manifest.webmanifest">',
          '<meta name="apple-mobile-web-app-capable" content="yes">',
          '<meta name="apple-mobile-web-app-title" content="Q05 Cloud">',
          '<meta name="apple-mobile-web-app-status-bar-style" content="black-translucent">',
          '<meta name="mobile-web-app-capable" content="yes">',
        ].join("");
        demoHtml = demoHtml.replace('<link rel="manifest" href="/manifest.webmanifest">', "");
        demoHtml = demoHtml.replace("</head>", demoHead + "</head>");
        // Демо-страница не должна иметь возможности обращаться к API/сети:
        // CSP connect-src 'none' делает это невозможным даже при ошибке в JS.
        const demoHeaders = new Headers(demoResponse.headers);
        demoHeaders.delete("content-length");
        demoHeaders.set("content-type", "text/html; charset=utf-8");
        demoHeaders.set("cache-control", "no-store");
        demoHeaders.set("Content-Security-Policy",
          "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; "
          + "img-src 'self' data: https://tile.openstreetmap.org; font-src 'self' data:; connect-src 'none'; worker-src 'none'; "
          + "manifest-src 'self'; base-uri 'none'; form-action 'none'");
        return new Response(demoHtml, { status: demoResponse.status, headers: demoHeaders });
      }
      if (DEMO_PUBLIC_ASSETS.has(path)) {
        return env.ASSETS.fetch(request);
      }
    }
    if (vehicle) {
      const keys = [env.Q05_ADMIN_KEY, env.Q05_DEVICE_TOKEN];
      if (!keys.every(key => typeof key === "string" && /^[a-f0-9]{64}$/.test(key)) || keys[0] === keys[1]) {
        return Response.json({ error: "vehicle_credentials_not_configured" }, {
          status: 503, headers: { "cache-control": "no-store" },
        });
      }
    }
    // Самостоятельный профиль работает только с раздельными ключами и паролем
    // владельца. Иначе он отказывает целиком, а не открывает урезанный доступ.
    if (hosted) {
      const adminKey = env.Q05_ADMIN_KEY;
      const deviceKey = env.Q05_DEVICE_TOKEN;
      const webPassword = env.Q05_WEB_PASSWORD;
      if (![adminKey, deviceKey].every(key => typeof key === "string" && /^[a-f0-9]{64}$/.test(key))
          || adminKey === deviceKey
          || typeof webPassword !== "string" || webPassword.length < 32) {
        return Response.json({ error: "hosted_credentials_not_configured" }, {
          status: 503, headers: { "cache-control": "no-store" },
        });
      }
    }
    const auth = request.headers.get("Authorization");
    const admin = typeof env.Q05_ADMIN_KEY === "string" && env.Q05_ADMIN_KEY.length >= 32
      && auth === "Bearer " + env.Q05_ADMIN_KEY;
    const password = env.Q05_WEB_PASSWORD;
    const hasPassword = full && typeof password === "string" && password.length >= 32;
    const now = Math.floor(Date.now() / 1000);
    const origin = request.headers.get("Origin");
    const site = request.headers.get("Sec-Fetch-Site");
    const sameOrigin = (!origin || origin === url.origin) && (!site || site === "same-origin");
    const streamTest = url.searchParams.get("streamTest") === "1";
    const testQuery = streamTest ? "?streamTest=1" : "";
    const pairingEnabled = env.Q05_PAIRING_ENABLED === "1";
    if (path === "/api/pair/issue" || path === "/api/pair/revoke") {
      if (!pairingEnabled) return new Response(null, {status: 404});
      if (!admin) return new Response(null, {status: 401});
      if (request.method !== "POST") return new Response(null, {status: 405});
      if (path.endsWith("/revoke")) return pairingRequest(env, "revoke", {});
      const code = pairingToken();
      const stored = await pairingRequest(env, "issue", {digest: await pairingDigest(code), expires: now + PAIR_CODE_AGE});
      if (!stored.ok) return stored;
      return Response.json({url: url.origin + "/pair#" + code, expiresIn: PAIR_CODE_AGE}, {
        headers: {"cache-control": "no-store"},
      });
    }
    if (path === "/pair") {
      if (!pairingEnabled) return new Response(null, {status: 404});
      if (request.method === "GET") return pairingPage();
      if (request.method !== "POST" || !sameOrigin || origin !== url.origin) return new Response(null, {status: 403});
      const code = request.headers.get("X-Q05-Pair-Code");
      if (typeof code !== "string" || !PAIR_TOKEN.test(code)) return new Response(null, {status: 400});
      const token = pairingToken();
      const redeemed = await pairingRequest(env, "redeem", {
        digest: await pairingDigest(code), session: await pairingDigest(token), expires: now + WEB_SESSION_AGE,
      });
      if (!redeemed.ok) return redeemed;
      return new Response(null, {status: 204, headers: {
        "cache-control": "no-store",
        "set-cookie": `__Host-q05-pair=${token}; Max-Age=${WEB_SESSION_AGE}; Path=/; Secure; HttpOnly; SameSite=Lax`,
      }});
    }
    if (path === "/login" && (sandbox || vehicle)) {
      return new Response("Для входа откройте одноразовую ссылку от администратора вашего стенда.", {
        status: method === "GET" ? 200 : 405,
        headers: { "content-type": "text/plain; charset=utf-8", "cache-control": "no-store" },
      });
    }
    if (path === "/login") {
      if (request.method === "GET") return loginPage(false, streamTest);
      if (request.method !== "POST" || !sameOrigin || origin !== url.origin) return new Response(null, { status: 403 });
      const limitKey = "login:" + clientKey(request);
      if (loginBlocked(limitKey)) {
        return new Response("Слишком много попыток. Повторите позже.", {
          status: 429, headers: { "cache-control": "no-store", "retry-after": "300" },
        });
      }
      if (!hasPassword || !(request.headers.get("Content-Type") || "").startsWith("application/x-www-form-urlencoded")
          || Number(request.headers.get("Content-Length")) > 1024 || tooLarge(request, 1024)) return loginPage(true, streamTest);
      const form = new URLSearchParams((await request.text()).slice(0, 1025));
      if (form.get("password") !== password) {
        noteLoginFailure(limitKey);
        return loginPage(true, streamTest);
      }
      clearLoginFailures(limitKey);
      const expires = now + WEB_SESSION_AGE;
      const signature = await webSessionSignature(password, expires);
      return new Response(null, { status: 303, headers: {
        location: "/" + testQuery, "cache-control": "no-store",
        "set-cookie": `__Host-q05=${expires}.${signature}; Max-Age=${WEB_SESSION_AGE}; Path=/; Secure; HttpOnly; SameSite=Lax`,
      } });
    }
    const session = /(?:^|;\s*)__Host-q05=(\d{1,12})\.([a-f0-9]{64})(?:;|$)/.exec(request.headers.get("Cookie") || "");
    const expires = Number(session?.[1]);
    const passwordBrowser = hasPassword && session && expires > now && expires <= now + WEB_SESSION_AGE
      && session[2] === await webSessionSignature(password, expires);
    const pairCookie = /(?:^|;\s*)__Host-q05-pair=([a-f0-9]{64})(?:;|$)/.exec(request.headers.get("Cookie") || "");
    const browser = passwordBrowser || (pairingEnabled && pairCookie && (await pairingRequest(env, "session", {
      digest: await pairingDigest(pairCookie[1]),
    })).ok);
    const deviceRoute = ["/api/poll", "/api/status", "/api/version", "/api/ota/manifest", "/api/camera/device/key", "/warmcfg.apk"].includes(path);
    const cameraDeviceRoute = (path.startsWith("/api/camera/device/") && path !== "/api/camera/device/key")
      || path === "/api/wake/ws";
    const device = deviceRoute && typeof env.Q05_DEVICE_TOKEN === "string" && env.Q05_DEVICE_TOKEN.length >= 32
      && request.headers.get("X-Token") === env.Q05_DEVICE_TOKEN;
    const cameraDevice = cameraDeviceRoute && typeof env.CAMERA_DEVICE_KEY === "string"
      && env.CAMERA_DEVICE_KEY.length >= 32 && auth === "Bearer " + env.CAMERA_DEVICE_KEY;
    const wsTokenRoute = path === "/api/camera/stream/ws" && url.searchParams.get("t");
    if (!(cameraDeviceRoute ? cameraDevice : device || browser || wsTokenRoute || (admin && path.startsWith("/api/")))) {
      const headers = { "cache-control": "no-store" };
      if (request.method === "GET" && (path === "/" || path === "/index.html")) {
        return new Response(null, { status: 303, headers: { ...headers, location: "/login" + testQuery } });
      }
      return new Response(null, { status: 401, headers });
    }
    if (browser && request.method !== "GET" && request.method !== "HEAD") {
      if (!sameOrigin) {
        return new Response(null, { status: 403 });
      }
    }
    if (!cameraDevice) {
      const headers = new Headers(request.headers);
      headers.set("X-Token", TOKEN);
      if (browser) headers.delete("Authorization");
      request = new Request(request, { headers });
    }
    if (path === "/cron" || path.startsWith("/internal/")) return new Response(null, { status: 404 });
    if (path === "/api/ota/manifest") {
      if (!device) return new Response(null, { status: 403 });
      if (!env.ASSETS) return new Response("manifest asset missing", { status: 404 });
      const assetUrl = new URL("/ota/manifest.txt", url);
      return env.ASSETS.fetch(new Request(assetUrl, { method: request.method, headers: request.headers }));
    }
    if (path === "/warmcfg.apk" && !otaSha(env)) {
      return new Response("OTA не настроена", { status: 404, headers: { "cache-control": "no-store" } });
    }
    if (!path.startsWith("/api/") && path !== "/" && path !== "/index.html" && env.ASSETS) {
      return env.ASSETS.fetch(request);
    }
    // Ограничения размера тела: без них отчёт машины или команда могут
    // раздуть состояние в Durable Object до отказа записи.
    if (path === "/api/status" && tooLarge(request, 65536)) {
      return new Response(null, { status: 413 });
    }
    if (path === "/api/command" && tooLarge(request, 8192)) {
      return new Response(null, { status: 413 });
    }
    const bodyLimit = BODY_LIMITS.get(path);
    if (bodyLimit && method !== "GET" && method !== "HEAD" && tooLarge(request, bodyLimit)) {
      return new Response(null, { status: 413 });
    }

    // Телеметрию и очередь команд трогает только машина. Раньше сюда
    // проходили браузер и админ, то есть веб мог забрать команду у ГУ.
    if (path === "/api/poll" || path === "/api/status") {
      if (!device) return new Response(null, { status: 403 });
    }

    if (path === "/api/status") {
      // Полный профиль принимает штатный отчёт ГУ целиком, как действующий
      // Q05 Cloud. Урезанный стенд ограничен тремя полями имитатора, а профиль
      // телеметрии пропускает только белый список полей.
      const raw = await readBoundedJson(request, vehicle || full ? 65536 : 4096);
      if (raw === reportTooLarge) return new Response(null, { status: 413 });
      let sample = raw;
      if (vehicle) {
        sample = projectVehicleReport(raw);
        if (sample === invalidReport) return new Response(null, { status: 400 });
      } else if (!full) {
        const ranges = { soc: [0, 100], range: [0, 1500], cabin: [-50, 80] };
        if (!sample || typeof sample !== "object" || Array.isArray(sample)
            || Object.keys(sample).length !== Object.keys(ranges).length
            || !Object.entries(ranges).every(([key, [min, max]]) =>
              Number.isFinite(sample[key]) && sample[key] >= min && sample[key] <= max)) {
          return new Response(null, { status: 400 });
        }
      } else if (!sample || typeof sample !== "object" || Array.isArray(sample)) {
        return new Response(null, { status: 400 });
      }
      const headers = new Headers(request.headers);
      headers.delete("Content-Length");
      headers.set("Content-Type", "application/json");
      request = new Request(request.url, { method, headers, body: JSON.stringify(sample) });
    }

    // Профиль телеметрии принимает штатный опрос Android без выдачи команд.
    if (vehicle && path === "/api/poll") {
      return new Response(null, { status: 204, headers: { "cache-control": "no-store" } });
    }

    // Управление привязкой сборки: только админ-ключ.
    if (path === "/api/admin/cert") {
      if (!admin) return new Response(null, { status: 403 });
      if (request.method === "DELETE") {
        const res = await env.Q05CERT.get(env.Q05CERT.idFromName("certs")).fetch("https://do.internal/clear", { method: "POST" });
        certCache = { at: 0, list: null };
        return res;
      }
      if (request.method === "POST") {
        let body = {};
        try { body = await request.json(); } catch (e) {}
        const cert = String(body && body.cert || "").trim().toLowerCase();
        if (!/^[0-9a-f]{64}$/.test(cert)) {
          return new Response(JSON.stringify({ error: "bad_cert" }), { status: 400, headers: { "content-type": "application/json" } });
        }
        const res = await env.Q05CERT.get(env.Q05CERT.idFromName("certs")).fetch("https://do.internal/add", {
          method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ cert }),
        });
        certCache = { at: 0, list: null };
        return res;
      }
      if (request.method === "PUT" || request.method === "PATCH") {
        let body = {};
        try { body = await request.json(); } catch (e) {}
        const enabled = body && body.camEnforce === true;
        const res = await env.Q05CERT.get(env.Q05CERT.idFromName("certs")).fetch("https://do.internal/set-cam", {
          method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ enabled }),
        });
        certCache = { at: 0, list: null };
        return res;
      }
      const list = await allowedCerts(env);
      let camEnforce = false;
      try {
        const st = await env.Q05CERT.get(env.Q05CERT.idFromName("certs")).fetch("https://do.internal/list");
        camEnforce = !!(await st.json()).camEnforce;
      } catch (e) {}
      return new Response(JSON.stringify({ certs: list, enforced: list.length > 0, camEnforce }), {
        headers: { "content-type": "application/json", "cache-control": "no-store" },
      });
    }

    // Проверка привязки для камерного канала: включается отдельно (camEnforce),
    // потому что живые камеры должны быть проверены после установки сборки.
    if (cameraDeviceRoute) {
      const allow = await allowedCerts(env);
      if (allow.length) {
        let camEnforce = false;
        try {
          const st = await env.Q05CERT.get(env.Q05CERT.idFromName("certs")).fetch("https://do.internal/list");
          camEnforce = !!(await st.json()).camEnforce;
        } catch (e) {}
        if (camEnforce) {
          const cert = String(request.headers.get("X-Cert") || "").trim().toLowerCase();
          if (!allow.includes(cert)) return certForbidden();
        }
      }
    }

    // Проверка привязки сборки для канала машины.
    if (path === "/api/poll" || path === "/api/status") {
      const allow = await allowedCerts(env);
      if (allow.length) {
        const cert = String(request.headers.get("X-Cert") || "").trim().toLowerCase();
        if (!allow.includes(cert)) return certForbidden();
      }
    }

    if (path === "/api/state/refresh") {
      if (request.method !== "POST") return new Response(null, { status: 405 });
      // Кнопкой пользуется веб-сессия; проверку X-Token убрали, она всегда
      // проходила из-за перезаписи заголовка выше.
      if (!(browser || admin)) return new Response(null, { status: 401 });
      const cam = env.Q05CAM.get(env.Q05CAM.idFromName("cam"));
      return cam.fetch("https://do.internal/internal/state-refresh", { method: "POST" });
    }
    if (path === "/api/command" && request.method === "POST") {
      if (!admin) {
        let body;
        try { body = await request.clone().json(); } catch {}
        if (!isUserCommand(typeof body?.cmd === "string" ? body.cmd.trim() : "")) {
          return Response.json({ error: "command_not_allowed" }, { status: 403 });
        }
      }
    }
    // Версия отдаётся самим воркером: он обновляется сразу, без ожидания DO
    // Ключ камер для ГУ. Нужен только токен устройства: приложение забирает его
    // после физического подтверждения на экране автомобиля.
    if (path === "/api/camera/device/key") {
      // ВАЖНО: заголовок X-Token выше уже перезаписан на внутренний TOKEN,
      // поэтому проверять его здесь бессмысленно. Решаем по принципалу:
      // ключ отдаём только самому устройству (Q05_DEVICE_TOKEN).
      if (!device) {
        return Response.json({ error: "unauthorized" }, { status: 401 });
      }
      const key = env.CAMERA_DEVICE_KEY;
      if (typeof key !== "string" || key.length < 32) {
        return Response.json({ error: "camera_disabled" }, { status: 404 });
      }
      return Response.json({ key }, { headers: { "cache-control": "no-store" } });
    }

    // Главная страница отдаётся без кэширования: иначе телефон показывает
    // старую копию после публикации. Полный профиль отдаёт действующий
    // интерфейс Q05 Cloud, урезанные профили — компактную панель телеметрии.
    if ((path === "/" || path === "/index.html") && env.ASSETS) {
      const asset = new URL(full ? "/index.html" : "/status.html", url);
      if (!full && vehicle) asset.searchParams.set("mode", "vehicle");
      asset.searchParams.set("__v", String(Date.now()));
      const assetResponse = await env.ASSETS.fetch(new Request(asset, request));
      const body = !full && vehicle && method !== "HEAD" ? (await assetResponse.text())
        .replace('<html lang="ru">', '<html lang="ru" data-profile="vehicle">') : assetResponse.body;
      return new Response(body, {
        status: assetResponse.status,
        headers: {
          "content-type": "text/html; charset=utf-8",
          "cache-control": "no-store, no-cache, must-revalidate, max-age=0",
          "pragma": "no-cache",
        },
      });
    }

    const pushAdmin = env.Q05_ADMIN_KEY && request.headers.get("Authorization") === "Bearer " + env.Q05_ADMIN_KEY;
    // Самопроверка Web Push: притворяемся push-сервисом и запоминаем тело.
    if (path === "/api/push/probe-endpoint" && request.method === "POST") {
      if (!pushAdmin) return new Response(null, { status: 403 });
      const bytes = new Uint8Array(await request.arrayBuffer());
      let s = "";
      for (const byte of bytes) s += String.fromCharCode(byte);
      if (env.Q05PUSH) {
        const pid = env.Q05PUSH.idFromName("push");
        await env.Q05PUSH.get(pid).fetch("https://do.internal/probe-store", {
          method: "POST",
          body: JSON.stringify({ body: btoa(s) }),
        });
      }
      return new Response(null, { status: 201 });
    }

    if (path === "/api/push/probe-last" && env.Q05PUSH) {
      if (!pushAdmin) return new Response(null, { status: 403 });
      const pid = env.Q05PUSH.idFromName("push");
      return env.Q05PUSH.get(pid).fetch("https://do.internal/probe-last");
    }

    // ---- push-уведомления ----
    if (path.startsWith("/api/push/") && env.Q05PUSH) {
      try {
        const authorized = pushAdmin
          || request.headers.get("X-Token") === TOKEN
          || request.headers.get("Authorization") === "Bearer " + TOKEN;
        if (!authorized) return new Response(null, { status: 401 });
        if (path === "/api/push/evaluate" || path === "/api/push/probe-store") {
          return new Response(null, { status: 404 });
        }
        if ((path === "/api/push/test" || path === "/api/push/count" || path === "/api/push/clear") && !pushAdmin) {
          return new Response(null, { status: 403 });
        }
        const pid = env.Q05PUSH.idFromName("push");
        const target = "https://do.internal" + path.slice("/api/push".length) + new URL(request.url).search;
        const init = { method: request.method, headers: request.headers };
        if (request.method !== "GET" && request.method !== "HEAD") {
          init.body = await request.arrayBuffer();
        }
        return await env.Q05PUSH.get(pid).fetch(new Request(target, init));
      } catch (error) {
        return Response.json({ ok: false, error: String(error) }, { status: 500 });
      }
    }

    if (path === "/api/night") {
      if (!env.Q05NIGHT) return Response.json({ points: [] });
      const nid = env.Q05NIGHT.idFromName("night");
      return env.Q05NIGHT.get(nid).fetch("https://do.internal/night", { headers: request.headers });
    }

    if (path === "/api/version") {
      return new Response(JSON.stringify(versionInfo(env)), {
        headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
      });
    }
    if (path === "/api/health/history" && request.method === "GET") {
      return bhForward(env, request, "/api/bh/history");
    }
    if (path === "/api/health/history/save" && request.method === "POST") {
      if (tooLarge(request, 16384)) return new Response(null, { status: 413 });
      return bhForward(env, request, "/api/bh/save");
    }
    if (path === "/api/health/history/settings" && request.method === "POST") {
      if (tooLarge(request, 4096)) return new Response(null, { status: 413 });
      return bhForward(env, request, "/api/bh/settings");
    }

    // Поток обслуживает отдельный объект, чтобы не зависеть от кода основного.
    const isStream = path.startsWith("/api/camera/stream/")
      || path === "/api/camera/access"
      || path === "/api/camera/device/stream" || path === "/api/camera/device/ws"
      || path === "/api/wake/ws" || path === "/api/wake/send" || path === "/api/wake/log";
    if (isStream && env.Q05CAM) {
      const camId = env.Q05CAM.idFromName("cam");
      return env.Q05CAM.get(camId).fetch(request);
    }

    const id = env.Q05.idFromName("q05");
    if (path === "/api/state" && request.method === "GET") {
      const response = await env.Q05.get(id).fetch(request);
      if (!response.ok) return response;
      const data = await response.json();
      data.state = normalizeCharging(data.state || {});
      data.carId = env.Q05_CAR_ID || "q05";
      return Response.json(data, { headers:{"cache-control":"no-store"} });
    }

    // Long-poll: держим соединение машины открытым, пока не появится команда.
    // Опрос идёт через воркер, чтобы не блокировать Durable Object.
    if (path === "/api/poll") {
      const rawWait = Number(new URL(request.url).searchParams.get("wait") || 0);
      // Number("abc") даёт NaN: Math.min/Math.max пропускают его дальше,
      // deadline становится NaN, условие "время вышло" никогда не истинно —
      // и цикл крутится вечно. Проверяем явно.
      const waitSec = Number.isFinite(rawWait) ? Math.min(50, Math.max(0, rawWait)) : 0;
      const deadline = Date.now() + waitSec * 1000;
      let rounds = 0;
      for (;;) {
        if (++rounds > 90) return new Response(null, { status: 204 });
        const res = await env.Q05.get(id).fetch(new Request(request.url, { method: "GET", headers: request.headers }));
        if (res.status !== 204 || Date.now() >= deadline) return res;
        if (res.body) { try { await res.body.cancel(); } catch (e) {} }
        const remainingMs = deadline - Date.now();
        if (remainingMs > 0) {
          await new Promise((resolve) => setTimeout(resolve, Math.min(2000, remainingMs)));
        }
      }
    }

    return env.Q05.get(id).fetch(request);
  },
};

export class Q05 {
  constructor(state, env) {
    this.camera = new CameraRelay({ ...env, Q05_TOKEN: TOKEN }, state);
    this.adminKey = env?.Q05_ADMIN_KEY;
    this.env = env || {};
    this.state = state;
    this.data = null;
  }

  async load() {
    if (this.data) return this.data;
    const saved = await this.state.storage.get("data");
    this.data = saved || { state: {}, queue: [], history: [], seq: 0, schedule: [], offAt: 0, sentryOffAt: 0, certs: [] };
    return this.data;
  }

  async save() {
    await this.state.storage.put("data", this.data);
  }

  /* --- Журнал здоровья батареи: отдельные ключи, без обрезки по году --- */
  bhPrefix() {
    const car = this.env.Q05_CAR_ID || "q05";
    return "bh:" + String(car).replace(/[^a-zA-Z0-9_-]/g, "_") + ":";
  }
  bhOwner() {
    return this.env.Q05_OWNER_ID || "owner";
  }
  async bhSettings() {
    const saved = await this.state.storage.get(this.bhPrefix() + "settings");
    const defaults = { auto: true, intervalDays: 7 };
    if (!saved || typeof saved !== "object") return defaults;
    return {
      auto: saved.auto !== false,
      intervalDays: BH_INTERVALS.has(Number(saved.intervalDays)) ? Number(saved.intervalDays) : 7,
      updatedAt: saved.updatedAt || null,
    };
  }
  async bhList() {
    const map = await this.state.storage.list({ prefix: this.bhPrefix() + "rec:" });
    return [...map.values()].sort((a, b) => a.at - b.at);
  }
  async bhGet() {
    const records = await this.bhList();
    const settings = await this.bhSettings();
    const lastAt = records.length ? records[records.length - 1].at : null;
    const intervalSec = settings.intervalDays * 86400;
    return {
      records,
      settings,
      lastAt,
      nextAt: settings.auto && lastAt ? lastAt + intervalSec : null,
      serverNow: Math.floor(Date.now() / 1000),
      carId: this.env.Q05_CAR_ID || "q05",
      ownerId: this.bhOwner(),
    };
  }
  async bhSaveSnapshot(raw) {
    const snapshot = sanitizeHealthSnapshot(raw);
    if (!snapshot) return this.json(400, { error: "invalid_snapshot" });
    const now = Math.floor(Date.now() / 1000);
    // Только фактические свежие измерения; старый кэш и задним числом не пишем.
    if (snapshot.at > now + 300 || now - snapshot.at > BH_STALE_SEC) {
      return this.json(409, { error: "stale_snapshot", serverNow: now });
    }
    const settings = await this.bhSettings();
    if (!settings.auto) return this.json(200, { created: false, reason: "disabled", nextAt: null });
    const intervalSec = settings.intervalDays * 86400;
    // Durable Object обрабатывает запросы последовательно, поэтому проверка
    // последней записи и вставка новой не могут переплестись между устройствами.
    const records = await this.bhList();
    const last = records.length ? records[records.length - 1] : null;
    if (last) {
      if (snapshot.at <= last.at + 60) {
        return this.json(200, { created: false, reason: "duplicate", nextAt: last.at + intervalSec });
      }
      if (snapshot.at - last.at < intervalSec) {
        return this.json(200, { created: false, reason: "interval", nextAt: last.at + intervalSec });
      }
    }
    const record = Object.assign({
      id: (crypto.randomUUID ? crypto.randomUUID() : String(now) + "-" + Math.random().toString(16).slice(2)),
      carId: this.env.Q05_CAR_ID || "q05",
      ownerId: this.bhOwner(),
      savedAt: now,
    }, snapshot);
    const key = this.bhPrefix() + "rec:" + String(snapshot.at).padStart(14, "0") + ":" + record.id.slice(0, 8);
    await this.state.storage.put(key, record);
    this.event("История батареи: запись SOH " + record.soh + " % от " + new Date(snapshot.at * 1000).toISOString().slice(0, 10));
    return this.json(200, { created: true, record, nextAt: snapshot.at + intervalSec });
  }

  /** Разрешённые сертификаты: пусто = проверка выключена. */
  certAllowed(request) {
    const allow = this.data.certs || [];
    if (!allow.length) return true;
    const cert = String(request.headers.get("X-Cert") || "").trim().toLowerCase();
    return allow.includes(cert);
  }

  event(text) {
    this.data.history.push({ at: Math.floor(Date.now() / 1000), text });
    if (this.data.history.length > 200) this.data.history = this.data.history.slice(-200);
  }

  json(code, obj) {
    return new Response(JSON.stringify(obj), {
      status: code,
      headers: { "content-type": "application/json; charset=utf-8" },
    });
  }

  async pairing(action, request) {
    if (request.method !== "POST") return new Response(null, {status: 405});
    const body = await request.json();
    const now = Math.floor(Date.now() / 1000);
    const key = "vehicle-pairing";
    if (action === "session") {
      const state = await this.state.storage.get(key);
      return new Response(null, {status: state?.sessions[body.digest] > now ? 204 : 401});
    }
    const status = await this.state.storage.transaction(async storage => {
      const state = await storage.get(key) || {invite: null, sessions: {}};
      if (action === "revoke") {
        await storage.put(key, {invite: null, sessions: {}});
        return 204;
      }
      if (action === "issue") {
        state.invite = {digest: body.digest, expires: body.expires};
      } else if (action === "redeem") {
        if (state.invite?.digest !== body.digest || state.invite.expires <= now) return 401;
        state.invite = null;
        state.sessions[body.session] = body.expires;
      } else {
        return 404;
      }
      state.sessions = Object.fromEntries(Object.entries(state.sessions).filter(([, expires]) => expires > now));
      await storage.put(key, state);
      return 204;
    });
    return new Response(null, {status, headers: {"cache-control": "no-store"}});
  }

  async fetch(request) {
    const requestPath = new URL(request.url).pathname;
    if (requestPath.startsWith("/internal/pair/")) return this.pairing(requestPath.split("/").pop(), request);
    if (requestPath.startsWith("/api/camera/")) return this.camera.fetch(request);
    await this.load();
    const url = new URL(request.url);
    const token = request.headers.get("X-Token") || "";
    const now = Math.floor(Date.now() / 1000);

    if (url.pathname === "/") {
      const html = `<!doctype html><meta charset=utf-8><title>Q05 Cloud</title>
<style>body{background:#111;color:#ddd;font:14px system-ui;padding:20px}pre{background:#1b1b1b;padding:12px;border-radius:8px}</style>
<h3>Состояние машины</h3><pre>${JSON.stringify(this.data.state, null, 1)}</pre>
<h3>В очереди: ${this.data.queue.length}</h3>
<pre>${this.data.history.slice(-15).map((h) => `${h.at}  ${h.text}`).join("\n")}</pre>`;
      return new Response(html, { headers: { "content-type": "text/html; charset=utf-8" } });
    }

    // Вызов из cron идёт без токена — обрабатываем до проверки
    if (url.pathname === "/cron") {
      return this.json(200, await this.cronTick());
    }

    if (token !== TOKEN) return this.json(401, { error: "no token" });

    if (url.pathname === "/api/version") {
      return this.json(200, { versionCode: VERSION_CODE, versionName: VERSION_NAME });
    }

    if (url.pathname === "/api/apk") {
      return new Response("APK не загружен", { status: 404 });
    }

    if (url.pathname === "/api/night") {
      return this.json(200, { points: this.data.night || [] });
    }

    if (url.pathname === "/api/bh/history" && request.method === "GET") {
      return this.json(200, await this.bhGet());
    }
    if (url.pathname === "/api/bh/save" && request.method === "POST") {
      let body = {};
      try { body = await request.json(); } catch (e) {}
      return this.bhSaveSnapshot(body && body.snapshot);
    }
    if (url.pathname === "/api/bh/settings" && request.method === "POST") {
      let body = {};
      try { body = await request.json(); } catch (e) {}
      const prefs = { auto: body.auto !== false, intervalDays: Number(body.intervalDays), updatedAt: Math.floor(Date.now() / 1000) };
      if (!BH_INTERVALS.has(prefs.intervalDays)) return this.json(400, { error: "bad_interval" });
      await this.state.storage.put(this.bhPrefix() + "settings", prefs);
      this.event("История батареи: интервал " + prefs.intervalDays + " дн., автозапись " + (prefs.auto ? "вкл" : "выкл"));
      return this.json(200, { settings: await this.bhSettings(), lastAt: (await this.bhGet()).lastAt, nextAt: (await this.bhGet()).nextAt });
    }
    if (url.pathname === "/api/state") {
      const state = {...this.data.state};
      const lastGood = this.data.stateGood;
      const sleepingSensors = state.cabin === -40 && state.outside === -40;
      if (lastGood && (state.soc == null || sleepingSensors)) {
        for (const key of ["soc","range","tpms","tpmsTemp","chargeLimit","cabin","outside"]) {
          if (lastGood[key] == null) continue;
          if (state[key] == null || (sleepingSensors && state[key] === -40)) state[key] = lastGood[key];
        }
        state.staleData = true;
      }
      return this.json(200, {
        state,
        stateRefresh: this.data.stateRefresh || null,
        settingsSnapshot: this.data.settingsSnapshot || null,
        commandReplies: this.data.commandReplies || [],
        queue: this.data.queue,
        history: this.data.history.slice(-40),
        schedule: this.data.schedule || [],
      });
    }

    if (url.pathname === "/api/sentry" && request.method === "POST") {
      const parsed = await this.readBody(request, 1024);
      if (parsed.tooLarge) return this.json(413, { error: "too_large" });
      const body = parsed.body && typeof parsed.body === "object" ? parsed.body : {};
      const hours = Math.max(0, Math.min(72, Number(body.hours) || 0));
      const nowSec = Math.floor(Date.now() / 1000);
      this.data.sentryOffAt = hours > 0 ? nowSec + hours * 3600 : 0;
      this.event(hours > 0 ? ("Охрана включена на " + hours + " ч, выключится автоматически") : "Автоотключение охраны отменено");
      await this.save();
      return this.json(200, { sentryOffAt: this.data.sentryOffAt });
    }

    if (url.pathname === "/api/schedule") {
      if (request.method === "POST") {
        const parsed = await this.readBody(request, 16384);
        if (parsed.tooLarge) return this.json(413, { error: "too_large" });
        const body = parsed.body && typeof parsed.body === "object" ? parsed.body : {};
        const timers = body && body.timers;
        if (!Array.isArray(timers) || timers.length > MAX_TIMERS) {
          return this.json(400, { error: "bad_schedule" });
        }
        const clean = [];
        for (const timer of timers) {
          if (!timer || typeof timer !== "object" || Array.isArray(timer)) return this.json(400, { error: "bad_timer" });
          const time = String(timer.time || "");
          const match = /^([01]?[0-9]|2[0-3]):([0-5][0-9])$/.exec(time);
          const dur = Number(timer.dur);
          const temp = Number(timer.temp);
          if (typeof timer.on !== "boolean" || !match
              || typeof timer.days !== "string" || !/^[1-7]{0,7}$/.test(timer.days)
              || !Number.isFinite(dur) || dur < 5 || dur > 180
              || !Number.isFinite(temp) || temp < 17.5 || temp > 32.5) {
            return this.json(400, { error: "bad_timer" });
          }
          const entry = {
            on: timer.on,
            time: match[1].padStart(2, "0") + ":" + match[2],
            days: timer.days,
            dur: Math.round(dur),
            temp: Math.round(temp * 2) / 2,
          };
          if (typeof timer.lastFired === "string" && /^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(timer.lastFired)) {
            entry.lastFired = timer.lastFired;
          }
          clean.push(entry);
        }
        this.data.schedule = clean;
        this.event("Расписание сохранено");
        await this.save();
      }
      return this.json(200, { timers: this.data.schedule || [] });
    }



    if (url.pathname === "/api/admin/cert") {
      const admin = typeof this.adminKey === "string" && this.adminKey.length >= 32
        && request.headers.get("Authorization") === "Bearer " + this.adminKey;
      if (!admin) return this.json(403, { error: "admin_only" });
      if (request.method === "GET") {
        return this.json(200, { certs: this.data.certs || [], enforced: (this.data.certs || []).length > 0 });
      }
      if (request.method === "DELETE") {
        this.data.certs = [];
        this.event("Привязка сборки отключена");
        await this.save();
        return this.json(200, { certs: [], enforced: false });
      }
      let body = {};
      if (request.method !== "GET" && request.method !== "DELETE") {
        const parsed = await this.readBody(request, 1024);
        if (parsed.tooLarge) return this.json(413, { error: "too_large" });
        body = parsed.body && typeof parsed.body === "object" ? parsed.body : {};
      }
      const cert = String(body?.cert || "").trim().toLowerCase();
      if (!/^[0-9a-f]{64}$/.test(cert)) return this.json(400, { error: "bad_cert" });
      const certs = this.data.certs || [];
      if (!certs.includes(cert)) certs.push(cert);
      this.data.certs = certs;
      this.event("Разрешён сертификат сборки " + cert.slice(0, 12) + "…");
      await this.save();
      return this.json(200, { certs: this.data.certs, enforced: true });
    }

    if (url.pathname === "/api/command" && request.method === "POST") {
      const parsed = await this.readBody(request, 8192);
      if (parsed.tooLarge) return this.json(413, { error: "too_large" });
      const body = parsed.body && typeof parsed.body === "object" ? parsed.body : {};
      const cmd = typeof body?.cmd === "string" ? body.cmd.trim() : "";
      if (!cmd) return this.json(400, { error: "empty cmd" });
      const admin = typeof this.adminKey === "string" && this.adminKey.length >= 32
        && request.headers.get("Authorization") === "Bearer " + this.adminKey;
      if (!isUserCommand(cmd) && !admin) return this.json(403, { error: "command_not_allowed" });
      const idempotencyKey = request.headers.get("Idempotency-Key") || "";
      if (/^[A-Za-z0-9_-]{8,64}$/.test(idempotencyKey)) {
        const recent = (this.data.idempotent || []).find(entry => entry.key === idempotencyKey && now - entry.at < 600);
        if (recent) {
          const existing = (this.data.queue || []).find(item => item.id === recent.id);
          return this.json(200, { queued: existing || { id: recent.id, cmd: recent.cmd }, duplicate: true });
        }
        this.data.idempotent = (this.data.idempotent || []).concat({ key: idempotencyKey, id: this.data.seq + 1, cmd, at: now }).slice(-20);
      }
      this.data.seq += 1;
      const item = { id: this.data.seq, cmd, at: now, expiresAt: now + MANUAL_COMMAND_TTL };
      if (cmd === "sentry" || cmd === "sentry off") {
        item.sentryHours = cmd === "sentry" ? 24 : 0;
        this.data.queue = this.data.queue.filter(queued => queued.automatic || (queued.cmd !== "sentry" && queued.cmd !== "sentry off"));
      }
      if (this.data.queue.length >= MAX_QUEUE) {
        return this.json(429, { error: "queue_full" });
      }
      if (admin) item.admin = true;
      this.data.queue.push(item);
      this.event(`команда #${item.id}: ${cmd}`);
      await this.save();
      return this.json(200, { queued: item });
    }

    const cancel = /^\/api\/command\/(\d+)$/.exec(url.pathname);
    if (cancel && request.method === "DELETE") {
      if (typeof this.adminKey !== "string" || this.adminKey.length < 32 ||
          request.headers.get("Authorization") !== "Bearer " + this.adminKey) {
        return this.json(403, { error: "forbidden" });
      }
      const index = this.data.queue.findIndex(item => item.id === Number(cancel[1]) && !item.automatic);
      if (index < 0) return this.json(404, { error: "not_pending" });
      const [item] = this.data.queue.splice(index, 1);
      this.event(`отменена #${item.id}: ${item.cmd}`);
      await this.save();
      return this.json(200, { cancelled: item.id });
    }

    if (url.pathname === "/api/poll") {
      if (!this.certAllowed(request)) return this.json(403, { error: "cert_not_allowed" });
      if (!this.data.queue.length) return new Response(null, { status: 204 });
      let item = this.data.queue.shift();
      const nowSec2 = Math.floor(Date.now() / 1000);
      while (item && ((!item.admin && !isUserCommand(item.cmd))
             || (!item.automatic && nowSec2 >= (item.expiresAt ?? item.at + MANUAL_COMMAND_TTL)))) {
        this.event("Пропущена устаревшая команда: " + item.cmd);
        item = this.data.queue.shift();
      }
      if (!item) { await this.save(); return new Response(null, { status: 204 }); }
      if (item.climateMinutes) this.data.offAt = nowSec2 + item.climateMinutes * 60;
      if (item.sentryHours != null) this.data.sentryOffAt = item.sentryHours ? nowSec2 + item.sentryHours * 3600 : 0;
      this.event(`выдана #${item.id}: ${item.cmd}`);
      await this.save();
      return this.json(200, item);
    }

    if (url.pathname === "/api/status" && request.method === "POST") {
      if (!this.certAllowed(request)) return this.json(403, { error: "cert_not_allowed" });
      let body = {};
      try {
        body = await request.json();
      } catch (e) {}
      // Машина присылает полное состояние — заменяем целиком, чтобы не
      // оставались устаревшие поля (например, «-1%» окон с прошлого раза).
      const state = { ...body, at: now };
      // Спящая машина отдаёт нули и −40 °C. Такой отчёт не должен затирать
      // последние осмысленные значения, иначе в интерфейсе появляется мусор.
      const sane = (state.soc !== null && state.soc !== undefined && state.soc > 0)
        && !(state.cabin === -40 && state.outside === -40);
      if (sane) {
        this.data.stateGood = {
          soc: state.soc, range: state.range, temp: state.temp,
          cabin: state.cabin, outside: state.outside, tpms: state.tpms,
          tpmsTemp: state.tpmsTemp, chargeLimit: state.chargeLimit,
          windowsPer: state.windowsPer, windows: state.windows,
          locked: state.locked, trunk: state.trunk, sentry: state.sentry,
          at: now,
        };
      }
      // Датчики салона и улицы на спящей машине не читаются. Держим последние
      // известные значения и помечаем их как несвежие.
      const prev = this.data.state || {};
      for (const key of ["cabin", "outside"]) {
        if (state[key] === null || state[key] === undefined) {
          if (prev[key] !== null && prev[key] !== undefined) {
            state[key] = prev[key];
            state[key + "Stale"] = true;
          }
        } else {
          state[key + "Stale"] = false;
        }
      }
      this.data.state = state;
      if (Number.isSafeInteger(body.commandId) && typeof body.cmd === "string" && isUserCommand(body.cmd) &&
          typeof body.reply === "string" &&
          this.data.history.some(event => event.text === `выдана #${body.commandId}: ${body.cmd}`)) {
        const replies = (this.data.commandReplies || []).filter(reply => reply.id !== body.commandId);
        const reply = { id: body.commandId, detail: body.reply.slice(0, 1500), at: now };
        if (body.cmd === "settings" && body.reply.length <= 16384) {
          try {
            const settings = JSON.parse(body.reply);
            if (settings && typeof settings === "object" && !Array.isArray(settings) &&
                Object.values(settings).every(value => typeof value === "string")) {
              reply.settings = settings;
              reply.detail = "Настройки получены";
              this.data.settingsSnapshot = reply;
            }
          } catch {
            // Keep the short diagnostic when the head unit returns invalid JSON.
          }
        }
        replies.push(reply);
        this.data.commandReplies = replies.slice(-40);
      }
      if (typeof body.refreshId === "string" && /^[a-f0-9-]{36}$/.test(body.refreshId)) {
        this.data.stateRefresh = { id: body.refreshId, at: now };
      }
      this.event(`состояние: ${JSON.stringify(body).slice(0, 200)}`);
      await this.save();
      return this.json(200, { ok: true });
    }

    return this.json(404, { error: "not found" });
  }
  /** Проверка расписания: раз в минуту из cron. Время — Иркутск (UTC+8). */
  /** Раз в минуту пишем срез состояния в кольцевой буфер — переживает ночь. */
  appendNightPoint() {
    try {
      const s = this.data.state || {};
      const arr = this.data.night || [];
      arr.push({
        t: Math.floor(Date.now() / 1000),
        at: s.at || null,
        soc: s.soc === undefined ? null : s.soc,
        range: s.range === undefined ? null : s.range,
        cabin: s.cabin === undefined ? null : s.cabin,
        outside: s.outside === undefined ? null : s.outside,
        climate: s.climate === undefined ? null : s.climate,
        queue: (this.data.queue || []).length,
        ver: s.appVersion || null,
        build: s.appBuild || null,
      });
      this.data.night = arr.slice(-1500);
    } catch (e) { }
  }

  /** Автоматическая команда не должна переполнять очередь, если ГУ долго нет. */
  pushAutomatic(item) {
    if (this.data.queue.length >= MAX_QUEUE) {
      this.event("Очередь заполнена — автоматическая команда пропущена");
      return false;
    }
    this.data.queue.push(item);
    return true;
  }

  /** Чтение JSON с реальным ограничением размера: Content-Length не всегда есть. */
  async readBody(request, limit) {
    const raw = await readBoundedJson(request, limit);
    if (raw === reportTooLarge) return { tooLarge: true };
    return { body: raw === invalidReport ? {} : raw };
  }

  async cronTick() {
    this.appendNightPoint();
    const nowUtc = Date.now();
    const local = localNow(this.env);
    const hh = local.hh;
    const mm = local.mm;
    const iso = local.iso;
    const today = local.today;
    const nowSec = Math.floor(nowUtc / 1000);
    let fired = null, stopped = false;

    // автоотключение охраны
    if (this.data.sentryOffAt && nowSec >= this.data.sentryOffAt) {
      this.data.sentryOffAt = 0;
      this.data.seq += 1;
      this.pushAutomatic({ id: this.data.seq, cmd: "sentry off", at: nowSec, automatic: true });
      this.event("Отключение охраны в очереди — истекло заданное время");
      stopped = true;
    }

    // Автопрогрев: если водитель уже в машине (открыто и зажигание включено),
    // не выключаем климат по таймеру расписания.
    if (this.data.offAt) {
      const st = this.data.state || {};
      const stateFresh = Number.isFinite(st.at) && nowSec - st.at >= 0 && nowSec - st.at <= 180;
      const driverInside = stateFresh && st.locked === false && st.ignition_on === true;
      if (driverInside) {
        this.data.offAt = 0;
        this.event("Расписание: водитель в автомобиле — автозавершение климата отменено");
        stopped = true;
      } else if (nowSec >= this.data.offAt) {
        this.data.offAt = 0;
        this.data.seq += 1;
        this.pushAutomatic({ id: this.data.seq, cmd: "climate off", at: nowSec, expiresAt: nowSec + 5400 });
        this.event("Расписание: отключение климата в очереди");
        stopped = true;
      }
    }

    for (const t of (this.data.schedule || [])) {
      if (!t || !t.on || !t.time) continue;
      if (String(t.time) !== hh + ":" + mm) continue;
      if (!String(t.days || "").includes(String(iso))) continue;
      if (t.lastFired === today) continue;
      const mins = Math.max(5, Math.min(180, Number(t.dur) || 30));
      const requestedTemp = Number(t.temp || 22);
      const temp = Number.isFinite(requestedTemp) ? Math.max(17.5, Math.min(32.5, requestedTemp)) : 22;
      this.data.seq += 1;
      if (!this.pushAutomatic({ id: this.data.seq, cmd: "climate on " + temp, at: nowSec,
          expiresAt: nowSec + Math.min(5400, mins * 60), climateMinutes: mins })) {
        continue;
      }
      t.lastFired = today;
      const tempLabel = temp === 17.5 ? "MIN" : temp === 32.5 ? "MAX" : temp + "°";
      this.event("Расписание: запуск климата в очереди на " + tempLabel + ", " + mins + " мин");
      fired = t.time;
    }

    if (fired || stopped) await this.save();
    return { fired, stopped, queued: this.data.queue.length };
  }}


/**
 * Отдельный Durable Object только для видеопотока.
 *
 * Зачем отдельный: живой Durable Object держит тот код, с которым был запущен,
 * и основной Q05 к моменту правок уже работал. Новый класс стартует сразу с
 * актуальным кодом, а заодно кадры не мешают очереди команд и телеметрии.
 */
export class Q05Cam {
  constructor(state, env) {
    this.camera = new CameraRelay({ ...env, Q05_TOKEN: TOKEN }, state);
    this.ws = null;
  }

  /**
   * Постоянный канал с машиной: одно TLS-рукопожатие на весь просмотр, дальше
   * кадры идут бинарными сообщениями без новых соединений. Именно накладные
   * расходы на каждое соединение не давали потоку подняться выше 0,5 кадра/с.
   */
  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/api/camera/stream/debug") {
      return Response.json({
        ws: !!this.ws,
        messages: this.messages || 0,
        hasFrame: !!this.camera.streamFrame,
        seq: this.camera.streamSeq,
      });
    }
    if (url.pathname === "/api/camera/device/ws") {
      if (request.headers.get("Upgrade") !== "websocket") {
        return new Response("upgrade required", { status: 426 });
      }
      const key = request.headers.get("Authorization") || "";
      if (!this.camera.deviceKey || key !== "Bearer " + this.camera.deviceKey) {
        return new Response("unauthorized", { status: 401 });
      }
      const pair = new WebSocketPair();
      const client = pair[0];
      const server = pair[1];
      server.accept();
      this.ws = server;
      server.addEventListener("message", (ev) => {
        this.messages = (this.messages || 0) + 1;
        const data = ev.data;
        if (data instanceof ArrayBuffer) {
          this.camera.acceptFrame(new Uint8Array(data));
        } else if (ArrayBuffer.isView(data)) {
          this.camera.acceptFrame(new Uint8Array(data.buffer, data.byteOffset, data.byteLength));
        }
      });
      server.addEventListener("close", () => { if (this.ws === server) this.ws = null; });
      server.addEventListener("error", () => { if (this.ws === server) this.ws = null; });
      return new Response(null, { status: 101, webSocket: client });
    }
    return this.camera.fetch(request);
  }
}

export class Q05Cam2 {
  constructor(state, env) {
    this.camera = new CameraRelay({ ...env, Q05_TOKEN: TOKEN }, state);
    this.ws = null;
  }

  /**
   * Постоянный канал с машиной: одно TLS-рукопожатие на весь просмотр, дальше
   * кадры идут бинарными сообщениями без новых соединений. Именно накладные
   * расходы на каждое соединение не давали потоку подняться выше 0,5 кадра/с.
   */
  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/api/camera/stream/debug") {
      return Response.json({
        ws: !!this.ws,
        messages: this.messages || 0,
        hasFrame: !!this.camera.streamFrame,
        seq: this.camera.streamSeq,
      });
    }
    if (url.pathname === "/api/camera/device/ws") {
      if (request.headers.get("Upgrade") !== "websocket") {
        return new Response("upgrade required", { status: 426 });
      }
      const key = request.headers.get("Authorization") || "";
      if (!this.camera.deviceKey || key !== "Bearer " + this.camera.deviceKey) {
        return new Response("unauthorized", { status: 401 });
      }
      const pair = new WebSocketPair();
      const client = pair[0];
      const server = pair[1];
      server.accept();
      this.ws = server;
      server.addEventListener("message", (ev) => {
        this.messages = (this.messages || 0) + 1;
        const data = ev.data;
        if (data instanceof ArrayBuffer) {
          this.camera.acceptFrame(new Uint8Array(data));
        } else if (ArrayBuffer.isView(data)) {
          this.camera.acceptFrame(new Uint8Array(data.buffer, data.byteOffset, data.byteLength));
        }
      });
      server.addEventListener("close", () => { if (this.ws === server) this.ws = null; });
      server.addEventListener("error", () => { if (this.ws === server) this.ws = null; });
      return new Response(null, { status: 101, webSocket: client });
    }
    return this.camera.fetch(request);
  }
}

export class Q05Cam3 {
  constructor(state, env) {
    this.camera = new CameraRelay({ ...env, Q05_TOKEN: TOKEN }, state);
    this.ws = null;
  }

  /**
   * Постоянный канал с машиной: одно TLS-рукопожатие на весь просмотр, дальше
   * кадры идут бинарными сообщениями без новых соединений. Именно накладные
   * расходы на каждое соединение не давали потоку подняться выше 0,5 кадра/с.
   */
  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/api/camera/stream/debug") {
      return Response.json({
        ws: !!this.ws,
        messages: this.messages || 0,
        hasFrame: !!this.camera.streamFrame,
        seq: this.camera.streamSeq,
        viewers: this.camera.viewerSockets ? this.camera.viewerSockets().length : 0,
        lastLen: this.lastLen === undefined ? null : this.lastLen,
        lastHead: this.lastHead || null,
      });
    }
    if (url.pathname === "/api/camera/device/ws") {
      if (request.headers.get("Upgrade") !== "websocket") {
        return new Response("upgrade required", { status: 426 });
      }
      const key = request.headers.get("Authorization") || "";
      if (!this.camera.deviceKey || key !== "Bearer " + this.camera.deviceKey) {
        return new Response("unauthorized", { status: 401 });
      }
      const pair = new WebSocketPair();
      const client = pair[0];
      const server = pair[1];
      server.accept();
      this.ws = server;
      server.addEventListener("message", async (ev) => {
        this.messages = (this.messages || 0) + 1;
        const d = ev.data;
        let buf = null;
        try {
          if (d instanceof ArrayBuffer) buf = new Uint8Array(d);
          else if (ArrayBuffer.isView(d)) buf = new Uint8Array(d.buffer, d.byteOffset, d.byteLength);
          else if (d && typeof d.arrayBuffer === "function") buf = new Uint8Array(await d.arrayBuffer());
        } catch (e) { }
        this.lastLen = buf ? buf.length : -1;
        this.lastHead = buf && buf.length > 1 ? (buf[0] + "," + buf[1]) : "нет";
        if (buf) this.camera.acceptFrame(buf);
        this.lastAccepted = !!this.camera.streamFrame;
      });
      server.addEventListener("close", () => { if (this.ws === server) this.ws = null; });
      server.addEventListener("error", () => { if (this.ws === server) this.ws = null; });
      return new Response(null, { status: 101, webSocket: client });
    }
    return this.camera.fetch(request);
  }
}

export class Q05Cam4 {
  constructor(state, env) {
    this.camera = new CameraRelay({ ...env, Q05_TOKEN: TOKEN }, state);
    this.ws = null;
  }

  /**
   * Постоянный канал с машиной: одно TLS-рукопожатие на весь просмотр, дальше
   * кадры идут бинарными сообщениями без новых соединений. Именно накладные
   * расходы на каждое соединение не давали потоку подняться выше 0,5 кадра/с.
   */
  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/api/camera/stream/debug") {
      return Response.json({
        ws: !!this.ws,
        messages: this.messages || 0,
        hasFrame: !!this.camera.streamFrame,
        seq: this.camera.streamSeq,
        lastLen: this.lastLen === undefined ? null : this.lastLen,
        lastHead: this.lastHead || null,
      });
    }
    if (url.pathname === "/api/camera/device/ws") {
      if (request.headers.get("Upgrade") !== "websocket") {
        return new Response("upgrade required", { status: 426 });
      }
      const key = request.headers.get("Authorization") || "";
      if (!this.camera.deviceKey || key !== "Bearer " + this.camera.deviceKey) {
        return new Response("unauthorized", { status: 401 });
      }
      const pair = new WebSocketPair();
      const client = pair[0];
      const server = pair[1];
      server.accept();
      this.ws = server;
      server.addEventListener("message", async (ev) => {
        this.messages = (this.messages || 0) + 1;
        const d = ev.data;
        let buf = null;
        try {
          if (d instanceof ArrayBuffer) buf = new Uint8Array(d);
          else if (ArrayBuffer.isView(d)) buf = new Uint8Array(d.buffer, d.byteOffset, d.byteLength);
          else if (d && typeof d.arrayBuffer === "function") buf = new Uint8Array(await d.arrayBuffer());
        } catch (e) { }
        this.lastLen = buf ? buf.length : -1;
        this.lastHead = buf && buf.length > 1 ? (buf[0] + "," + buf[1]) : "нет";
        if (buf) this.camera.acceptFrame(buf);
        this.lastAccepted = !!this.camera.streamFrame;
      });
      server.addEventListener("close", () => { if (this.ws === server) this.ws = null; });
      server.addEventListener("error", () => { if (this.ws === server) this.ws = null; });
      return new Response(null, { status: 101, webSocket: client });
    }
    return this.camera.fetch(request);
  }

  /** Hibernation API: сообщения от сокета приходят сюда, даже если объект спал. */
  async webSocketMessage(ws, message) {
    return this.camera.handleWakeMessage(ws, message);
  }

  async webSocketClose(ws, code, reason) {
    return this.camera.handleWakeClose(ws, code, reason);
  }

  async webSocketError(ws, error) {
    return this.camera.handleWakeClose(ws, 1006, String(error));
  }
}

/**
 * Ночной журнал: кольцевой буфер срезов состояния.
 *
 * Отдельный класс — потому что живой Durable Object держит тот код, с которым
 * запущен, и новые маршруты в основном объекте не появляются без перезапуска.
 */
export class Q05Night {
  constructor(state, env) {
    this.state = state;
  }

  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/point" && request.method === "POST") {
      let p = null;
      try { p = await request.json(); } catch (e) { }
      if (!p) return new Response("bad", { status: 400 });
      const arr = (await this.state.storage.get("points")) || [];
      arr.push(p);
      await this.state.storage.put("points", arr.slice(-1500));
      return Response.json({ ok: true, count: Math.min(arr.length, 1500) });
    }
    if (url.pathname === "/night") {
      const arr = (await this.state.storage.get("points")) || [];
      return Response.json({ points: arr });
    }
    return new Response("not found", { status: 404 });
  }
}

export { Q05Push };

export class Q05Cam5 {
  constructor(state, env) {
    this.camera = new CameraRelay({ ...env, Q05_TOKEN: TOKEN }, state);
    this.ws = null;
  }

  /**
   * Постоянный канал с машиной: одно TLS-рукопожатие на весь просмотр, дальше
   * кадры идут бинарными сообщениями без новых соединений. Именно накладные
   * расходы на каждое соединение не давали потоку подняться выше 0,5 кадра/с.
   */
  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/api/camera/stream/debug") {
      return Response.json({
        ws: !!this.ws,
        messages: this.messages || 0,
        hasFrame: !!this.camera.streamFrame,
        seq: this.camera.streamSeq,
        lastLen: this.lastLen === undefined ? null : this.lastLen,
        lastHead: this.lastHead || null,
      });
    }
    if (url.pathname === "/api/camera/device/ws") {
      if (request.headers.get("Upgrade") !== "websocket") {
        return new Response("upgrade required", { status: 426 });
      }
      const key = request.headers.get("Authorization") || "";
      if (!this.camera.deviceKey || key !== "Bearer " + this.camera.deviceKey) {
        return new Response("unauthorized", { status: 401 });
      }
      const pair = new WebSocketPair();
      const client = pair[0];
      const server = pair[1];
      server.accept();
      this.ws = server;
      server.addEventListener("message", async (ev) => {
        this.messages = (this.messages || 0) + 1;
        const d = ev.data;
        let buf = null;
        try {
          if (d instanceof ArrayBuffer) buf = new Uint8Array(d);
          else if (ArrayBuffer.isView(d)) buf = new Uint8Array(d.buffer, d.byteOffset, d.byteLength);
          else if (d && typeof d.arrayBuffer === "function") buf = new Uint8Array(await d.arrayBuffer());
        } catch (e) { }
        this.lastLen = buf ? buf.length : -1;
        this.lastHead = buf && buf.length > 1 ? (buf[0] + "," + buf[1]) : "нет";
        if (buf) this.camera.acceptFrame(buf);
        this.lastAccepted = !!this.camera.streamFrame;
      });
      server.addEventListener("close", () => { if (this.ws === server) this.ws = null; });
      server.addEventListener("error", () => { if (this.ws === server) this.ws = null; });
      return new Response(null, { status: 101, webSocket: client });
    }
    return this.camera.fetch(request);
  }

  /** Hibernation API: сообщения от сокета приходят сюда, даже если объект спал. */
  async webSocketMessage(ws, message) {
    return this.camera.handleWakeMessage(ws, message);
  }

  async webSocketClose(ws, code, reason) {
    return this.camera.handleWakeClose(ws, code, reason);
  }

  async webSocketError(ws, error) {
    return this.camera.handleWakeClose(ws, 1006, String(error));
  }
}

/**
 * Ночной журнал: кольцевой буфер срезов состояния.
 *
 * Отдельный класс — потому что живой Durable Object держит тот код, с которым
 * запущен, и новые маршруты в основном объекте не появляются без перезапуска.
 */

export class Q05Cam6 {
  constructor(state, env) {
    this.camera = new CameraRelay({ ...env, Q05_TOKEN: TOKEN }, state);
    this.ws = null;
  }

  /**
   * Постоянный канал с машиной: одно TLS-рукопожатие на весь просмотр, дальше
   * кадры идут бинарными сообщениями без новых соединений. Именно накладные
   * расходы на каждое соединение не давали потоку подняться выше 0,5 кадра/с.
   */
  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/api/camera/stream/debug") {
      return Response.json({
        ws: !!this.ws,
        messages: this.messages || 0,
        hasFrame: !!this.camera.streamFrame,
        seq: this.camera.streamSeq,
        viewers: this.camera.viewerSockets ? this.camera.viewerSockets().length : 0,
        lastLen: this.lastLen === undefined ? null : this.lastLen,
        lastHead: this.lastHead || null,
      });
    }
    if (url.pathname === "/api/camera/device/ws") {
      if (request.headers.get("Upgrade") !== "websocket") {
        return new Response("upgrade required", { status: 426 });
      }
      const key = request.headers.get("Authorization") || "";
      if (!this.camera.deviceKey || key !== "Bearer " + this.camera.deviceKey) {
        return new Response("unauthorized", { status: 401 });
      }
      const pair = new WebSocketPair();
      const client = pair[0];
      const server = pair[1];
      server.accept();
      this.ws = server;
      server.addEventListener("message", async (ev) => {
        this.messages = (this.messages || 0) + 1;
        const d = ev.data;
        let buf = null;
        try {
          if (d instanceof ArrayBuffer) buf = new Uint8Array(d);
          else if (ArrayBuffer.isView(d)) buf = new Uint8Array(d.buffer, d.byteOffset, d.byteLength);
          else if (d && typeof d.arrayBuffer === "function") buf = new Uint8Array(await d.arrayBuffer());
        } catch (e) { }
        this.lastLen = buf ? buf.length : -1;
        this.lastHead = buf && buf.length > 1 ? (buf[0] + "," + buf[1]) : "нет";
        if (buf) this.camera.acceptFrame(buf);
        this.lastAccepted = !!this.camera.streamFrame;
      });
      server.addEventListener("close", () => { if (this.ws === server) this.ws = null; });
      server.addEventListener("error", () => { if (this.ws === server) this.ws = null; });
      return new Response(null, { status: 101, webSocket: client });
    }
    return this.camera.fetch(request);
  }

  /** Hibernation API: сообщения от сокета приходят сюда, даже если объект спал. */
  async webSocketMessage(ws, message) {
    return this.camera.handleWakeMessage(ws, message);
  }

  async webSocketClose(ws, code, reason) {
    return this.camera.handleWakeClose(ws, code, reason);
  }

  async webSocketError(ws, error) {
    return this.camera.handleWakeClose(ws, 1006, String(error));
  }
}

/**
 * Ночной журнал: кольцевой буфер срезов состояния.
 *
 * Отдельный класс — потому что живой Durable Object держит тот код, с которым
 * запущен, и новые маршруты в основном объекте не появляются без перезапуска.
 */

/** Список разрешённых сертификатов сборки (привязка APK к серверу). */
export class Q05Cert {
  constructor(state, env) {
    this.state = state;
    this.env = env;
  }

  async read() {
    return (await this.state.storage.get("certs")) || [];
  }

  async camEnforced() {
    return (await this.state.storage.get("camEnforce")) === true;
  }

  async fetch(request) {
    const url = new URL(request.url);
    if (url.pathname === "/list") {
      const certs = await this.read();
      const camEnforce = await this.camEnforced();
      return new Response(JSON.stringify({ certs, camEnforce }), { headers: { "content-type": "application/json" } });
    }
    if (url.pathname === "/set-cam") {
      let body = {};
      try { body = await request.json(); } catch (e) {}
      const enabled = body && body.enabled === true;
      await this.state.storage.put("camEnforce", enabled);
      return new Response(JSON.stringify({ camEnforce: enabled }), { headers: { "content-type": "application/json" } });
    }
    if (url.pathname === "/clear") {
      await this.state.storage.put("certs", []);
      return new Response(JSON.stringify({ certs: [] }), { headers: { "content-type": "application/json" } });
    }
    if (url.pathname === "/add") {
      let body = {};
      try { body = await request.json(); } catch (e) {}
      const cert = String(body && body.cert || "").trim().toLowerCase();
      const certs = await this.read();
      if (/^[0-9a-f]{64}$/.test(cert) && !certs.includes(cert)) certs.push(cert);
      await this.state.storage.put("certs", certs);
      return new Response(JSON.stringify({ certs }), { headers: { "content-type": "application/json" } });
    }
    return new Response(null, { status: 404 });
  }
}
