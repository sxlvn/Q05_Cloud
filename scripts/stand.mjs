import { writeFile } from "node:fs/promises";
import { connect, origin, sample } from "./local-client.mjs";

const { request, admin, device } = await connect();
const action = process.argv[2];
if (action === "report") {
  const response = await request("/api/status", {
    method: "POST", headers: device, body: JSON.stringify(sample),
  });
  if (!response.ok) throw new Error("Worker отклонил отчёт (" + response.status + ")");
  console.log("Имитатор отправил демонстрационный отчёт.");
} else if (action === "invite") {
  const response = await request("/api/pair/issue", { method: "POST", headers: admin });
  if (!response.ok) throw new Error("Worker отклонил выдачу приглашения (" + response.status + ")");
  const { url } = await response.json();
  if (new URL(url).origin !== origin) throw new Error("Неверный адрес приглашения");
  await writeFile(new URL("../.local-invite.txt", import.meta.url), url, { mode: 0o600 });
  console.log("Одноразовое приглашение сохранено в .local-invite.txt.");
} else if (action === "revoke") {
  const response = await request("/api/pair/revoke", { method: "POST", headers: admin });
  if (!response.ok) throw new Error("Worker отклонил отзыв (" + response.status + ")");
  console.log("Приглашение и сессии по приглашениям отозваны.");
} else {
  throw new Error("Укажите report, invite или revoke");
}
