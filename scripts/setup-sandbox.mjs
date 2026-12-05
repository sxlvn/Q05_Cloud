import { randomBytes } from "node:crypto";
import { readFile, writeFile } from "node:fs/promises";

const [account, subdomain, name, profile = "https-sandbox"] = process.argv.slice(2);
if (!["https-sandbox", "https-vehicle"].includes(profile)) throw new Error("Неизвестный профиль Worker");
const label = /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/;
if (!/^[a-f0-9]{32}$/.test(account ?? "") || !label.test(subdomain ?? "")
    || !label.test(name ?? "") || !name.startsWith("q05-sandbox-")) {
  throw new Error("Укажите Account ID, поддомен workers.dev и имя q05-sandbox-…");
}

const origin = "https://" + name + "." + subdomain + ".workers.dev";
const configFile = new URL("../server/wrangler.sandbox.toml", import.meta.url);
const secretsFile = new URL("../server/.env.sandbox-secrets.json", import.meta.url);
const template = await readFile(new URL("../server/wrangler.toml", import.meta.url), "utf8");
const config = template.replace('name = "q05-cloud-local"', 'name = "' + name + '"\naccount_id = "' + account + '"')
  .replace("workers_dev = false", "workers_dev = true")
  .replace('Q05_PAIRING_ENABLED = "0"', 'Q05_PAIRING_ENABLED = "1"')
  .trimEnd() + '\nQ05_PROFILE = "' + profile + '"\nQ05_PUBLIC_ORIGIN = "' + origin + '"\n';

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
await writeOnce(secretsFile, JSON.stringify({
  Q05_ADMIN_KEY: randomBytes(32).toString("hex"),
  Q05_DEVICE_TOKEN: randomBytes(32).toString("hex"),
}, null, 2) + "\n");
console.log("Конфигурация подготовлена локально для " + origin);
