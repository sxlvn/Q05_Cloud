const VIEWS = new Set(["overview", "front", "rear", "left", "right"]);
const TTL_MS = 90_000;
const CLAIM_MS = 25_000;
const FRAME_LIMIT = 256 * 1024;
const KEY = "camera_ticket";
const KEY_LEASE = "camera_lease";
const WAKE_KEY = "wake_events";
const LEASE_MS = 120_000;

function reply(body, status = 200) {
  return Response.json(body, { status, headers: { "cache-control": "no-store" } });
}

function hasKey(request, key) {
  if (typeof key !== "string" || key.length < 32) return false;
  return request.headers.get("Authorization") === "Bearer " + key;
}

async function readJpeg(request) {
  const reader = request.body?.getReader();
  if (!reader) return null;
  const frame = new Uint8Array(FRAME_LIMIT);
  let size = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      if (value.length > FRAME_LIMIT - size) {
        await reader.cancel();
        return null;
      }
      frame.set(value, size);
      size += value.length;
    }
  } finally {
    reader.releaseLock();
  }
  if (size < 8 || frame[0] !== 0xff || frame[1] !== 0xd8
      || frame[size - 2] !== 0xff || frame[size - 1] !== 0xd9) return null;
  return frame.slice(0, size);
}

/**
 * Одиночный снимок с регистратора: телефон просит кадр, машина его снимает и
 * отдаёт. Заявка живёт в хранилище Durable Object, а не в памяти: объект может
 * быть выгружен между запросами, и тогда машина видела бы «нет заявок».
 *
 * Кадр в JSON не укладывается (до 256 КБ), поэтому он хранится отдельным ключом
 * в виде base64 — Durable Object storage не принимает ArrayBuffer напрямую.
 */
export class CameraRelay {
  constructor(env, state) {
    this.deviceKey = env?.CAMERA_DEVICE_KEY;
    this.viewerKey = env?.CAMERA_VIEWER_KEY;
    // Обычный токен сайта: с ним камеры открываются без приватной ссылки.
    this.watchToken = env?.Q05_TOKEN || "q05demo";
    this.state = state || null;
    this.storage = state?.storage || null;
    this.streamFrame = null;   // последний кадр потока — в памяти, пока идёт просмотр
    this.streamSeq = 0;
    this.wakeSocket = null;    // постоянный канал «проснись»
    this.wakeConnId = null;
    this.viewerToken = null;   // короткоживущий токен для WebSocket-зрителя
  }

  get ready() {
    return typeof this.deviceKey === "string" && this.deviceKey.length >= 32 &&
      typeof this.viewerKey === "string" && this.viewerKey.length >= 32 &&
      this.deviceKey !== this.viewerKey;
  }

  async read() {
    if (!this.storage) return null;
    const t = await this.storage.get(KEY);
    if (!t) return null;
    if (t.expiresAt <= Date.now()) {
      await this.storage.delete(KEY);
      return null;
    }
    return t;
  }

  async write(t) {
    if (!this.storage) return;
    await this.storage.put(KEY, t);
  }

  async clear() {
    if (this.storage) await this.storage.delete(KEY);
  }

  /** Кадр пришёл по WebSocket: проверяем JPEG и кладём в память. */
  acceptFrame(bytes) {
    if (!bytes || bytes.length < 8 || bytes.length > FRAME_LIMIT) return false;
    // Достаточно начала JPEG: у некоторых кодировщиков в конце бывает хвост.
    if (bytes[0] !== 0xff || bytes[1] !== 0xd8) return false;
    this.streamFrame = bytes;
    this.streamSeq += 1;
    return true;
  }

  async wakeLog(entry) {
    try {
      const events = (await this.storage.get(WAKE_KEY)) || [];
      events.push(entry);
      await this.storage.put(WAKE_KEY, events.slice(-400));
    } catch (e) { }
  }

  /** Кадр от машины: пришёл бинарным сообщением по WebSocket. */
  async handleCameraMessage(ws, message) {
    try {
      let bytes = null;
      if (typeof message === "string") {
        return;
      } else if (message instanceof ArrayBuffer) {
        bytes = new Uint8Array(message);
      } else if (message && typeof message.arrayBuffer === "function") {
        bytes = new Uint8Array(await message.arrayBuffer());
      } else if (message && message.buffer) {
        bytes = new Uint8Array(message.buffer);
      }
      if (bytes) this.acceptFrame(bytes);
    } catch (e) { }
  }

  /** Сообщение от приложения (ping или ack метки). */
  async handleWakeMessage(ws, message) {
    let connId = "unknown";
    try {
      const att = ws.deserializeAttachment && ws.deserializeAttachment();
      if (att && att.conn) connId = att.conn;
    } catch (e) { }
    let text = message;
    if (typeof text !== "string") {
      try {
        text = text && typeof text.text === "function"
          ? await text.text()
          : new TextDecoder().decode(new Uint8Array(message));
      } catch (e) { return; }
    }
    this.onWakeAck(text, connId);
  }

  async handleWakeClose(ws, code, reason) {
    let connId = "unknown";
    try {
      const att = ws.deserializeAttachment && ws.deserializeAttachment();
      if (att && att.conn) connId = att.conn;
    } catch (e) { }
    await this.wakeLog({ ev: "close", conn: connId, code: code || 0, reason: reason || "", at: Date.now() });
  }

  onWakeAck(text, connId) {
    try {
      const o = JSON.parse(text);
      this.wakeLog({
        ev: o.ev || "ack",
        label: o.label || null,
        at: o.at || null,
        recvAt: Date.now(),
        conn: connId,
        boot: o.boot || null,
      });
    } catch (e) { }
  }

  async leaseActive() {
    if (!this.storage) return null;
    const lease = await this.storage.get(KEY_LEASE);
    if (!lease || lease.until <= Date.now()) return null;
    return lease;
  }

  /** Бинарный пакет для WebSocket-зрителя: 4 байта seq + JPEG. */
  streamPacket() {
    const frame = this.streamFrame;
    if (!frame || !frame.length) return null;
    const out = new Uint8Array(4 + frame.length);
    new DataView(out.buffer).setUint32(0, this.streamSeq >>> 0);
    out.set(frame, 4);
    return out;
  }

  viewerSockets() {
    const sockets = (this.state && this.state.getWebSockets) ? this.state.getWebSockets() : [];
    return sockets.filter((ws) => {
      try {
        const att = ws.deserializeAttachment && ws.deserializeAttachment();
        return !!(att && att.viewer);
      } catch (e) { return false; }
    });
  }

  sendStreamFrame(ws) {
    try {
      if (!ws || ws.readyState !== 1) return;
      const packet = this.streamPacket();
      if (packet) ws.send(packet);
    } catch (e) { }
  }

  broadcastStreamFrame() {
    for (const ws of this.viewerSockets()) this.sendStreamFrame(ws);
  }

  closeStreamViewers(code, reason) {
    for (const ws of this.viewerSockets()) {
      try { ws.close(code, reason); } catch (e) { }
    }
  }

  async fetch(request) {
    if (!this.ready) return reply({ error: "camera_disabled" }, 404);

    const url = new URL(request.url);
    const method = request.method;
    if (url.hostname === "do.internal" && url.pathname === "/internal/state-refresh" && method === "POST") {
      const sockets = (this.state?.getWebSockets?.() || []).filter(candidate => candidate.readyState === WebSocket.OPEN);
      // Приоритет — каналу, с которого последним приходила активность.
      const socket = sockets.find(candidate => {
        try {
          const att = candidate.deserializeAttachment && candidate.deserializeAttachment();
          return att && this.wakeConnId && att.conn === this.wakeConnId;
        } catch (e) {
          return false;
        }
      }) || sockets.at(-1);
      if (!socket) return reply({ requested: false }, 409);
      const conn = socket.deserializeAttachment()?.conn;
      const now = Date.now();
      if (this.stateRefresh && this.stateRefresh.conn === conn && now - this.stateRefresh.at < 10000) {
        return reply({ requested: true, refreshId: this.stateRefresh.id }, 202);
      }
      try {
        const refreshId = crypto.randomUUID();
        socket.send(JSON.stringify({ t: "state-refresh", refreshId }));
        this.stateRefresh = { id: refreshId, at: now, conn };
        return reply({ requested: true, refreshId }, 202);
      } catch {
        return reply({ requested: false }, 409);
      }
    }
    const device = url.pathname.startsWith("/api/camera/device/") || url.pathname === "/api/wake/ws";
    // Зритель может авторизоваться обычным токеном сайта — тогда приватная
    // ссылка с ключом не нужна. Машина по-прежнему обязана прислать ключ устройства.
    const byToken = !device && request.headers.get("X-Token") === this.watchToken;
    const wsToken = url.pathname === "/api/camera/stream/ws" ? url.searchParams.get("t") : null;
    if (!wsToken && !byToken && !hasKey(request, device ? this.deviceKey : this.viewerKey)) {
      return reply({ error: "unauthorized" }, 401);
    }
    if (method === "GET" && url.pathname === "/api/camera/access") return reply({ ready: true });

    // Короткоживущий токен: WebSocket в WebView не всегда несёт cookie.
    if (method === "POST" && url.pathname === "/api/camera/stream/ws-token") {
      const lease = await this.storage.get(KEY_LEASE);
      if (!lease || lease.until <= Date.now()) return reply({ error: "no_lease" }, 409);
      const token = crypto.randomUUID().replace(/-/g, "");
      const until = Date.now() + 60000;
      this.viewerToken = { token, until };
      return reply({ token, until });
    }

    // WebSocket-пуш только для просмотра: машина по-прежнему шлёт JPEG в PUT.
    if (url.pathname === "/api/camera/stream/ws") {
      if (request.headers.get("Upgrade") !== "websocket") {
        return new Response("upgrade required", { status: 426 });
      }
      const supplied = url.searchParams.get("t");
      if (supplied) {
        const vt = this.viewerToken;
        if (!vt || vt.token !== supplied || vt.until <= Date.now()) {
          return reply({ error: "bad_ws_token" }, 401);
        }
      }
      const lease = await this.storage.get(KEY_LEASE);
      if (!lease || lease.until <= Date.now()) return reply({ error: "no_lease" }, 409);
      if (this.viewerSockets().length >= 4) return reply({ error: "too_many_viewers" }, 429);
      const pair = new WebSocketPair();
      const client = pair[0];
      const server = pair[1];
      this.state.acceptWebSocket(server);
      try { server.serializeAttachment({ viewer: true }); } catch (e) { }
      this.sendStreamFrame(server);
      return new Response(null, { status: 101, webSocket: client });
    }

    // ---- поток (MJPEG-подобный): телефон держит аренду, машина шлёт кадры ----
    // ---- канал пробуждения: постоянное соединение и метки ----
    // ---- кадры от машины по WebSocket (быстрый путь потока) ----
    if (url.pathname === "/api/camera/device/ws") {
      if (request.headers.get("Upgrade") !== "websocket") {
        return new Response("upgrade required", { status: 426 });
      }
      const pair = new WebSocketPair();
      const client = pair[0];
      const server = pair[1];
      this.state.acceptWebSocket(server);
      try { server.serializeAttachment({ conn: "cam-" + crypto.randomUUID(), camera: true }); } catch (e) { }
      return new Response(null, { status: 101, webSocket: client });
    }

    if (url.pathname === "/api/wake/ws") {
      if (request.headers.get("Upgrade") !== "websocket") {
        return new Response("upgrade required", { status: 426 });
      }
      const pair = new WebSocketPair();
      const client = pair[0];
      const server = pair[1];
      // Hibernation API: сокет регистрируется в самом объекте, поэтому живёт,
      // когда объект выгружен из памяти. Входящее сообщение будит объект.
      this.state.acceptWebSocket(server);
      const connId = crypto.randomUUID();
      this.wakeConnId = connId;
      try { server.serializeAttachment({ conn: connId }); } catch (e) { }
      // Если приложение переподключилось, старый сокет мог остаться «открытым»
      // по мнению сервера. Закрываем все прежние каналы, иначе запрос
      // обновления уходит в мёртвый сокет и теряется.
      try {
        for (const old of this.state.getWebSockets()) {
          if (old === server) continue;
          let att = null;
          try { att = old.deserializeAttachment && old.deserializeAttachment(); } catch (e) { }
          if (att && att.camera) continue;
          try { old.close(1000, "replaced"); } catch (e) { }
        }
      } catch (e) { }
      await this.wakeLog({ ev: "connect", conn: connId, at: Date.now() });
      return new Response(null, { status: 101, webSocket: client });
    }

    if (method === "POST" && url.pathname === "/api/wake/send") {
      const label = url.searchParams.get("label") || crypto.randomUUID();
      const at = Date.now();
      const socks = (this.state && this.state.getWebSockets) ? this.state.getWebSockets() : [];
      if (!socks.length) {
        await this.wakeLog({ ev: "send_no_channel", label, at });
        return reply({ ok: false, error: "no_channel", label, at }, 409);
      }
      let delivered = 0;
      for (const s of socks) {
        try {
          s.send(JSON.stringify({ t: "wake", label, at }));
          delivered++;
        } catch (e) { }
      }
      await this.wakeLog({ ev: "send", label, at, conn: this.wakeConnId, socks: delivered });
      return reply({ ok: delivered > 0, label, at, conn: this.wakeConnId, socks: delivered },
        delivered > 0 ? 200 : 500);
    }

    if (method === "GET" && url.pathname === "/api/wake/log") {
      const events = (await this.storage.get(WAKE_KEY)) || [];
      return reply({ events: events.slice(-200) });
    }

    if (method === "POST" && url.pathname === "/api/camera/stream/start") {
      const view = url.searchParams.get("view") || "overview";
      if (!VIEWS.has(view)) return reply({ error: "invalid_view" }, 400);
      const previous = await this.leaseActive();
      const transport = url.searchParams.get("transport") === "stream" ? "stream" : "snapshot";
      const quality = Math.max(0, Math.min(2, Number(url.searchParams.get("quality") ?? 1)));
      const lease = { view, transport, quality, until: Date.now() + LEASE_MS };
      await this.storage.put(KEY_LEASE, lease);
      if (previous?.view !== view || previous?.transport !== transport) this.streamFrame = null;
      if (!previous || previous.transport !== transport) {
        for (const socket of this.state?.getWebSockets?.() || []) {
          try { socket.send(JSON.stringify({ t: "camera-stream", transport })); } catch {}
        }
      }
      return reply({ ok: true, view, until: lease.until });
    }

    if (method === "POST" && url.pathname === "/api/camera/stream/stop") {
      await this.storage.delete(KEY_LEASE);
      this.streamFrame = null;
      this.closeStreamViewers(1000, "lease stopped");
      return reply({ ok: true });
    }

    if (method === "GET" && url.pathname === "/api/camera/device/stream") {
      const lease = await this.storage.get(KEY_LEASE);
      if (!lease || lease.until <= Date.now()) return reply({ active: false });
      return reply({ active: true, view: lease.view, transport: lease.transport || "snapshot", quality: lease.quality == null ? 1 : lease.quality, until: lease.until });
    }

    if (method === "PUT" && url.pathname === "/api/camera/device/stream") {
      const lease = await this.storage.get(KEY_LEASE);
      if (!lease || lease.until <= Date.now()) return reply({ error: "no_lease" }, 409);
      if (request.headers.get("content-type") !== "image/jpeg") return reply({ error: "expected_jpeg" }, 415);
      const frame = await readJpeg(request);
      if (!frame) return reply({ error: "invalid_jpeg" }, 400);
      this.streamFrame = frame;
      this.streamSeq += 1;
      this.broadcastStreamFrame();
      return new Response(null, { status: 204 });
    }

    if (method === "GET" && url.pathname === "/api/camera/stream/frame") {
      const lease = await this.storage.get(KEY_LEASE);
      if (!lease || lease.until <= Date.now()) return reply({ error: "no_lease" }, 404);
      if (!this.streamFrame) return new Response(null, { status: 204 });
      // after=seq: не отдаём тот же кадр повторно — страница получает
      // только новый JPEG и не тратит трафик на дубли.
      const afterRaw = url.searchParams.get("after");
      const after = afterRaw === null || afterRaw === "" ? null : Number(afterRaw);
      if (after !== null && Number.isFinite(after) && this.streamSeq <= after) {
        return new Response(null, { status: 204 });
      }
      return new Response(this.streamFrame, {
        headers: {
          "content-type": "image/jpeg",
          "cache-control": "no-store",
          "x-content-type-options": "nosniff",
          "x-frame-seq": String(this.streamSeq),
        },
      });
    }

    if (method === "POST" && url.pathname === "/api/camera/request") {
      const view = url.searchParams.get("view");
      if (!VIEWS.has(view)) return reply({ error: "invalid_view" }, 400);
      const current = await this.read();
      if (current && current.view === view && !current.frame && current.expiresAt > Date.now()) {
        return reply({ id: current.id }, 202);
      }
      const ticket = { id: crypto.randomUUID(), view, expiresAt: Date.now() + TTL_MS, claimed: false };
      await this.write(ticket);
      return reply({ id: ticket.id }, 202);
    }

    if (method === "GET" && url.pathname === "/api/camera/frame") {
      const current = await this.read();
      if (!current || url.searchParams.get("id") !== current.id) return reply({ error: "expired" }, 404);
      if (!current.frame) return reply({ pending: true }, 202);
      const bytes = Uint8Array.from(atob(current.frame), (c) => c.charCodeAt(0));
      await this.clear();
      return new Response(bytes, {
        headers: {
          "content-type": "image/jpeg",
          "cache-control": "no-store",
          "x-content-type-options": "nosniff",
        },
      });
    }

    if (method === "POST" && url.pathname === "/api/camera/device/poll") {
      const current = await this.read();
      const now = Date.now();
      if (!current || current.frame || current.expiresAt <= now) {
        return new Response(null, { status: 204 });
      }
      // Захват ограничен CLAIM_MS. После таймаута/сетевой ошибки ГУ может
      // забрать заявку снова; attempt защищает от позднего PUT.
      if (current.claimed && current.claimExpiresAt && current.claimExpiresAt > now) {
        return new Response(null, { status: 204 });
      }
      current.claimed = true;
      current.attempt = (current.attempt || 0) + 1;
      current.claimExpiresAt = now + CLAIM_MS;
      await this.write(current);
      return reply({ id: current.id, view: current.view, expiresAt: current.expiresAt,
        attempt: current.attempt });
    }

    if (method === "PUT" && url.pathname === "/api/camera/device/frame") {
      const current = await this.read();
      const attempt = Number(url.searchParams.get("attempt") || 0);
      if (!current || !current.claimed || current.frame
          || current.id !== url.searchParams.get("id")
          || attempt !== Number(current.attempt || 0)) {
        return reply({ error: "unknown_capture" }, 409);
      }
      if (request.headers.get("content-type") !== "image/jpeg") return reply({ error: "expected_jpeg" }, 415);
      const frame = await readJpeg(request);
      if (!frame) return reply({ error: "invalid_jpeg" }, 400);
      let binary = "";
      for (let i = 0; i < frame.length; i++) binary += String.fromCharCode(frame[i]);
      const fresh = await this.read();
      if (!fresh || fresh.id !== current.id || fresh.frame) return reply({ error: "expired_or_cancelled" }, 409);
      fresh.frame = btoa(binary);
      fresh.expiresAt = Math.max(fresh.expiresAt, Date.now() + 30_000);
      await this.write(fresh);
      return new Response(null, { status: 204 });
    }

    return reply({ error: "not_found" }, 404);
  }
}
