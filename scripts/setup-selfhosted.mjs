import { randomBytes, generateKeyPairSync } from "node:crypto";
import { readFile, writeFile } from "node:fs/promises";

const [account, subdomain, name, carId = "q05", otaCode = "312", otaName = "5.66",
  timezone = "Asia/Irkutsk", otaSha256 = ""] = process.argv.slice(2);
const label = /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/;
if (!/^[a-f0-9]{32}$/.test(account ?? "") || !label.test(subdomain ?? "")
    || !label.test(name ?? "") || !name.startsWith("q05-")) {
  throw new Error("Укажите Account ID, поддомен workers.dev и имя q05-…");
}
if (!/^[a-zA-Z0-9_-]{1,32}$/.test(carId)) throw new Error("Q05_CAR_ID: буквы, цифры, _ и -");
if (!/^[1-9][0-9]{0,9}$/.test(otaCode)) throw new Error("Q05_OTA_VERSION_CODE: положительное целое");
if (!/^[0-9][A-Za-z0-9._-]{0,47}$/.test(otaName)) throw new Error("Q05_OTA_VERSION_NAME: версия приложения");
try { new Intl.DateTimeFormat("en-US", { timeZone: timezone }).format(new Date()); }
catch { throw new Error("Q05_TIMEZONE: неизвестный часовой пояс IANA"); }
if (otaSha256 && !/^[a-fA-F0-9]{64}$/.test(otaSha256)) throw new Error("Q05_OTA_SHA256: 64 hex");

const origin = "https://" + name + "." + subdomain + ".workers.dev";
const configFile = new URL("../server/wrangler.selfhosted.toml", import.meta.url);
const secretsFile = new URL("../server/.env.selfhosted-secrets.json", import.meta.url);
const template = await readFile(new URL("../server/wrangler.toml", import.meta.url), "utf8");
const config = template.replace('name = "q05-cloud-local"', 'name = "' + name + '"\naccount_id = "' + account + '"')
  .replace("workers_dev = false", "workers_dev = true")
  .replace('Q05_PAIRING_ENABLED = "0"', 'Q05_PAIRING_ENABLED = "1"')
  .replace('Q05_CAR_ID = "q05"', 'Q05_CAR_ID = "' + carId + '"')
  .replace('Q05_TIMEZONE = "Asia/Irkutsk"', 'Q05_TIMEZONE = "' + timezone + '"')
  .trimEnd()
  + '\nQ05_PROFILE = "selfhosted"\nQ05_PUBLIC_ORIGIN = "' + origin + '"\n'
  + 'Q05_OTA_VERSION_CODE = "' + otaCode + '"\nQ05_OTA_VERSION_NAME = "' + otaName + '"\n'
  + (otaSha256 ? 'Q05_OTA_SHA256 = "' + otaSha256.toLowerCase() + '"\n' : '');

async function writeOnce(file, contents) {
  try {
    await writeFile(file, contents, { flag: "wx", mode: 0o600 });
    return true;
  } catch (error) {
    if (error.code !== "EEXIST") throw error;
    return false;
  }
}

if (!await writeOnce(configFile, config) && await readFile(configFile, "utf8") !== config) {
  throw new Error("Локальная конфигурация уже указывает на другой стенд. Используйте отдельную копию.");
}

// VAPID: ключ P-256 в формате JWK для подписи и несжатая точка для браузера.
const pair = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
const jwk = pair.privateKey.export({ format: "jwk" });
const publicKey = Buffer.concat([
  Buffer.from([4]),
  Buffer.from(jwk.x, "base64url"),
  Buffer.from(jwk.y, "base64url"),
]).toString("base64url");

const created = await writeOnce(secretsFile, JSON.stringify({
  Q05_ADMIN_KEY: randomBytes(32).toString("hex"),
  Q05_DEVICE_TOKEN: randomBytes(32).toString("hex"),
  Q05_WEB_PASSWORD: randomBytes(32).toString("hex"),
  CAMERA_DEVICE_KEY: randomBytes(32).toString("hex"),
  CAMERA_VIEWER_KEY: randomBytes(32).toString("hex"),
  VAPID_PUBLIC_KEY: publicKey,
  VAPID_PRIVATE_JWK: JSON.stringify(jwk),
  VAPID_SUBJECT: "mailto:owner@" + name + ".invalid",
}, null, 2) + "\n");

console.log("Конфигурация подготовлена локально для " + origin);
console.log("Секреты: " + (created ? "созданы" : "уже существуют") + " в server/.env.selfhosted-secrets.json");
console.log("Дальше:");
console.log("  pnpm exec wrangler deploy --config server/wrangler.selfhosted.toml --secrets-file server/.env.selfhosted-secrets.json");
console.log("  node scripts/selfhosted-client.mjs check");
