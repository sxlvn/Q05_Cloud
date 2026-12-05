import { execFileSync } from "node:child_process";
import { readFile, readdir } from "node:fs/promises";

const patterns = {
  privateKey: /-----BEGIN (?:[A-Z]+ )?PRIVATE KEY-----/,
  cloudToken: /(?:ghp_|github_pat_|AKIA|AIza)[0-9A-Za-z_]{16,}/,
  privatePath: /[A-Za-z]:[\\/](?:GPT|DSH|Users)[\\/]/i,
  credentialAssignment: /(?:Q05_ADMIN_KEY|Q05_WEB_PASSWORD|Q05_DEVICE_TOKEN)\s*=\s*['"]?[a-f0-9]{32,}/,
};
// POSIX ERE-варианты для git grep по истории (без (?:...) и lookaround).
const historyPatterns = {
  privateKey: "-----BEGIN ([A-Z]+ )?PRIVATE KEY-----",
  cloudToken: "(ghp_|github_pat_|AKIA|AIza)[0-9A-Za-z_]{16,}",
  privatePath: "[A-Za-z]:[\\\\/](GPT|DSH|Users)[\\\\/]",
  credentialAssignment: "(Q05_ADMIN_KEY|Q05_WEB_PASSWORD|Q05_DEVICE_TOKEN)[[:space:]]*=" +
    "[[:space:]]*[\"']?[a-f0-9]{32,}",
};
const forbidden = /(?:\.(?:apk|jks|keystore|pk8|p12|zip|log|pem)$|(?:^|\/)\.dev\.vars(?!\.example$))/i;

function check(label, data) {
  if (forbidden.test(label)) {
    console.error(label + " · запрещённое имя");
    process.exitCode = 1;
  }
  if (label.endsWith(".png")) {
    if (data.subarray(0, 8).toString("hex") !== "89504e470d0a1a0a") {
      console.error(label + " · неверная сигнатура PNG");
      process.exitCode = 1;
      return;
    }
    for (let offset = 8; offset + 12 <= data.length;) {
      const length = data.readUInt32BE(offset);
      const chunk = data.toString("ascii", offset + 4, offset + 8);
      if (["eXIf", "tEXt", "iTXt", "zTXt"].includes(chunk) || offset + length + 12 > data.length) {
        console.error(label + " · лишний или повреждённый блок PNG " + chunk);
        process.exitCode = 1;
        break;
      }
      offset += length + 12;
    }
    return;
  }
  if (/\.(jpg|woff2)$/.test(label)) return;
  for (const [type, pattern] of Object.entries(patterns)) {
    if (pattern.test(data.toString())) {
      console.error(label + " · " + type);
      process.exitCode = 1;
    }
  }
}

if (process.argv.includes("--bundle")) {
  for (const file of await readdir("server/dist")) check(file, await readFile("server/dist/" + file));
} else {
  for (const name of execFileSync("git", ["ls-files", "-z"]).toString().split("\0").filter(Boolean)) {
    check(name, await readFile(name));
  }
  // История: имена проверяем одним списком, содержимое — git grep по всем
  // ревизиям. Побайтовый разбор каждого blob слишком медленный на Windows.
  const added = execFileSync("git", ["log", "--all", "--pretty=format:", "--name-only", "--diff-filter=A"])
    .toString().split(/\r?\n/).filter(Boolean);
  for (const name of new Set(added)) {
    if (forbidden.test(name)) {
      console.error(name + " · запрещённое имя в истории");
      process.exitCode = 1;
    }
  }
  const revisions = execFileSync("git", ["rev-list", "--all"]).toString().trim().split(/\s+/).filter(Boolean);
  for (const [type, expression] of Object.entries(historyPatterns)) {
    try {
      const found = execFileSync("git", ["grep", "-I", "-n", "-E", "-e", expression, "--", ...revisions],
        { stdio: ["ignore", "pipe", "ignore"] }).toString().trim();
      if (found) {
        console.error("история · " + type + " в " + found.split("\n")[0]);
        process.exitCode = 1;
      }
    } catch (error) {
      if (error.status !== 1) throw error; // 1 = совпадений нет
    }
  }
}
if (!process.exitCode) console.log("Проверка локальных маркеров и состава прошла.");
