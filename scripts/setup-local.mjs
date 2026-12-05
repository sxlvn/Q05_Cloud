import { randomBytes } from "node:crypto";
import { writeFile } from "node:fs/promises";

const file = new URL("../server/.dev.vars", import.meta.url);
const names = ["Q05_ADMIN_KEY", "Q05_DEVICE_TOKEN", "Q05_WEB_PASSWORD", "CAMERA_DEVICE_KEY", "CAMERA_VIEWER_KEY"];
const config = names.map(name => name + "=" + randomBytes(32).toString("hex"));

try {
  await writeFile(file, [...config, "Q05_PAIRING_ENABLED=1", ""].join("\n"), {
    flag: "wx", mode: 0o600,
  });
  console.log("Создана локальная конфигурация стенда.");
} catch (error) {
  if (error.code !== "EEXIST") throw error;
  console.log("Локальная конфигурация уже существует.");
}
