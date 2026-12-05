// Web Push: подписки и отправка зашифрованных уведомлений (aes128gcm + VAPID).
// Отдельный Durable Object, чтобы не зависеть от кода основного объекта.

const PUSH_KEY = "subs";

function b64urlToBytes(s) {
  s = s.replace(/-/g, "+").replace(/_/g, "/");
  const pad = s.length % 4 ? 4 - (s.length % 4) : 0;
  const bin = atob(s + "=".repeat(pad));
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function bytesToB64url(bytes) {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function concat(...parts) {
  const total = parts.reduce((n, p) => n + p.length, 0);
  const out = new Uint8Array(total);
  let off = 0;
  for (const p of parts) { out.set(p, off); off += p.length; }
  return out;
}

async function hkdf(ikm, salt, info, length) {
  const key = await crypto.subtle.importKey("raw", ikm, "HKDF", false, ["deriveBits"]);
  const bits = await crypto.subtle.deriveBits(
    { name: "HKDF", hash: "SHA-256", salt, info },
    key,
    length * 8
  );
  return new Uint8Array(bits);
}

async function vapidJwt(env, audience) {
  const jwk = JSON.parse(env.VAPID_PRIVATE_JWK);
  const key = await crypto.subtle.importKey(
    "jwk", jwk, { name: "ECDSA", namedCurve: "P-256" }, false, ["sign"]
  );
  const header = { typ: "JWT", alg: "ES256" };
  const payload = {
    aud: audience,
    exp: Math.floor(Date.now() / 1000) + 12 * 3600,
    sub: env.VAPID_SUBJECT || "mailto:q05@example.com",
  };
  const enc = (o) => bytesToB64url(new TextEncoder().encode(JSON.stringify(o)));
  const unsigned = enc(header) + "." + enc(payload);
  const sig = new Uint8Array(await crypto.subtle.sign(
    { name: "ECDSA", hash: "SHA-256" }, key, new TextEncoder().encode(unsigned)
  ));
  return unsigned + "." + bytesToB64url(sig);
}

async function encryptPayload(payload, p256dhB64, authB64) {
  const uaPublic = b64urlToBytes(p256dhB64);
  const authSecret = b64urlToBytes(authB64);

  const uaKey = await crypto.subtle.importKey(
    "raw", uaPublic, { name: "ECDH", namedCurve: "P-256" }, false, []
  );
  const asPair = await crypto.subtle.generateKey(
    { name: "ECDH", namedCurve: "P-256" }, true, ["deriveBits"]
  );
  const asPublic = new Uint8Array(await crypto.subtle.exportKey("raw", asPair.publicKey));
  const shared = new Uint8Array(await crypto.subtle.deriveBits(
    { name: "ECDH", public: uaKey }, asPair.privateKey, 256
  ));

  const salt = crypto.getRandomValues(new Uint8Array(16));

  const prk = await hkdf(
    shared, authSecret,
    concat(new TextEncoder().encode("WebPush: info\0"), uaPublic, asPublic), 32
  );
  const cek = await hkdf(prk, salt, new TextEncoder().encode("Content-Encoding: aes128gcm\0"), 16);
  const nonce = await hkdf(prk, salt, new TextEncoder().encode("Content-Encoding: nonce\0"), 12);

  const aesKey = await crypto.subtle.importKey("raw", cek, "AES-GCM", false, ["encrypt"]);
  const plain = concat(new TextEncoder().encode(payload), new Uint8Array([2]));
  const cipher = new Uint8Array(await crypto.subtle.encrypt(
    { name: "AES-GCM", iv: nonce, tagLength: 128 }, aesKey, plain
  ));

  const rs = new Uint8Array(4);
  new DataView(rs.buffer).setUint32(0, 4096, false);

  return concat(salt, rs, new Uint8Array([asPublic.length]), asPublic, cipher);
}

export class Q05Push {
  constructor(state, env) {
    this.state = state;
    this.env = env;
  }


  /**
   * Сравнивает новое состояние с предыдущим и решает, о чём уведомить.
   * Вызывается из cron раз в минуту.
   */
  async evaluate(state) {
    if (!state || typeof state !== "object") return { skipped: true };
    const prev = (await this.state.storage.get("prev")) || null;
    const now = Date.now();
    const ageMinutes = state.at ? (now - state.at * 1000) / 60000 : null;
    const results = [];

    const notify = async (title, body, tag) => {
      results.push({ title, tag });
      await this.sendToAll(title, body, tag);
    };

    // 1. Потеря и восстановление связи
    const lostBefore = prev ? prev.lost === true : false;
    const lostNow = ageMinutes == null ? lostBefore : ageMinutes > 10;
    if (lostNow && !lostBefore) await notify("Q05: связь потеряна", "Машина не выходит на связь больше 10 минут", "link-lost");
    if (!lostNow && lostBefore) await notify("Q05: связь восстановлена", "Машина снова на связи", "link-restored");

    // 2. Низкое давление в шинах
    const pressures = Array.isArray(state.tpms) ? state.tpms : [];
    const lowBefore = prev ? prev.lowPressure === true : false;
    const validPressure = pressures.filter(p => Number.isFinite(p) && p > 0);
    const telemetryFresh = ageMinutes != null && ageMinutes < 2.5 && !state.staleData;
    const lowNow = telemetryFresh && validPressure.length
      ? validPressure.some(p => p < 2.0) || (validPressure.length < 4 && lowBefore)
      : lowBefore;
    if (lowNow && !lowBefore) await notify("Q05: низкое давление", "Проверьте давление в шинах", "tpms");

    // 3. Переходы состояния климата по свежей телеметрии
    const climate = telemetryFresh && typeof state.climate === "boolean" ? state.climate : prev?.climate ?? null;
    const charging = telemetryFresh && typeof state.charging === "boolean" ? state.charging : prev?.charging ?? null;
    if (prev?.climate === false && climate === true) {
      await notify("Q05: климат включился", "Климат в автомобиле запущен", "climate-on");
    }
    if (prev?.climate === true && climate === false) {
      await notify("Q05: климат выключен", "Прогрев или охлаждение завершены", "climate");
    }

    // 4. Зарядка завершилась
    if (prev?.charging === true && charging === false) {
      await notify("Q05: зарядка завершена", state.soc != null ? "Заряд " + state.soc + "%" : "Проверьте автомобиль", "charge");
    }

    const sentry = telemetryFresh && typeof state.sentry === "boolean" ? state.sentry : prev?.sentry ?? null;
    if (typeof prev?.sentry === "boolean" && prev.sentry !== sentry) {
      if (state.sentryVehicle === sentry) {
        const status = sentry ? "включена" : "выключена";
        await notify("Q05: охрана " + status, "Автомобиль подтвердил изменение режима", "sentry");
      } else {
        const action = sentry ? "включение" : "выключение";
        await notify("Q05: запрошено " + action + " охраны", "Подтверждения от автомобиля пока нет", "sentry");
      }
    }
    const locked = telemetryFresh && typeof state.locked === "boolean" ? state.locked : prev?.locked ?? null;
    const positions = Array.isArray(state.windowsPer) ? state.windowsPer : [];
    const open = positions.some(p => Number.isInteger(p) && p > 0 && p <= 100) ||
      /^(?:[1-9][0-9]?|100)%$/.test(state.windows);
    const closed = state.windows === "closed" || state.windows === "0%" ||
      (positions.length === 4 && positions.every(p => p === 0));
    const windowsOpen = telemetryFresh ? (open ? true : closed ? false : prev?.windowsOpen ?? null)
      : prev?.windowsOpen ?? null;
    if (telemetryFresh && open && (prev?.windowsOpen !== true || (prev?.locked === false && locked === true))) {
      await notify("Q05: окно открыто", locked ? "Машина заперта, но осталось открытое окно" : "Проверьте состояние стёкол", "windows-open");
    }

    await this.state.storage.put("prev", {
      at: state.at || null,
      lost: lostNow,
      lowPressure: lowNow,
      climate,
      charging,
      sentry,
      locked,
      windowsOpen,
    });

    return { ok: true, notified: results };
  }

  async subs() {
    return (await this.state.storage.get(PUSH_KEY)) || [];
  }

  async sendToAll(title, body, tag) {
    const subs = await this.subs();
    const payload = JSON.stringify({ title, body, tag, at: Date.now() });
    const results = [];
    const expired = new Set();
    for (const sub of subs) {
      if (tag !== "test" && Array.isArray(sub.topics) && !sub.topics.includes(tag)) continue;
      try {
        const audience = new URL(sub.endpoint).origin;
        const jwt = await vapidJwt(this.env, audience);
        const encrypted = await encryptPayload(payload, sub.keys.p256dh, sub.keys.auth);
        const res = await fetch(sub.endpoint, {
          method: "POST",
          headers: {
            "Content-Encoding": "aes128gcm",
            "Content-Type": "application/octet-stream",
            "TTL": "86400",
            "Authorization": `vapid t=${jwt}, k=${this.env.VAPID_PUBLIC_KEY}`,
          },
          body: encrypted,
        });
        results.push({ status: res.status });
        if (res.status === 404 || res.status === 410) expired.add(sub.endpoint);
      } catch (e) {
        results.push({ error: String(e) });
      }
    }
    if (expired.size) await this.state.storage.transaction(async storage => {
      const latest = (await storage.get(PUSH_KEY)) || [];
      await storage.put(PUSH_KEY, latest.filter(sub => !expired.has(sub.endpoint)));
    });
    return { sent: results.length, results };
  }

  async fetch(request) {
    const url = new URL(request.url);

    if (url.pathname === "/subscribe" && request.method === "POST") {
      let body = null;
      try { body = await request.json(); } catch (e) { }
      const sub = body && body.subscription;
      if (!sub || !sub.endpoint || !sub.keys || !sub.keys.p256dh || !sub.keys.auth) {
        return Response.json({ ok: false, error: "bad_subscription" }, { status: 400 });
      }
      const topics = ["link-lost","link-restored","tpms","climate-on","climate","charge","sentry","windows-open"];
      if (body.topics !== undefined && (!Array.isArray(body.topics) || body.topics.length > topics.length ||
          !body.topics.every(topic => topics.includes(topic)))) {
        return Response.json({ ok: false, error: "bad_topics" }, { status: 400 });
      }
      const total = await this.state.storage.transaction(async storage => {
        const subs = (await storage.get(PUSH_KEY)) || [];
        const previous = subs.find(item => item.endpoint === sub.endpoint);
        const list = subs.filter(item => item.endpoint !== sub.endpoint);
        list.push({ endpoint: sub.endpoint, keys: { p256dh: sub.keys.p256dh, auth: sub.keys.auth },
          topics: body.topics ?? previous?.topics ?? topics, at: Date.now() });
        const kept = list.slice(-25);
        await storage.put(PUSH_KEY, kept);
        return kept.length;
      });
      return Response.json({ ok: true, total });
    }

    if (url.pathname === "/preferences" && request.method === "POST") {
      let body;
      try { body = await request.json(); } catch {}
      const subscription = body?.subscription;
      const subs = await this.subs();
      const item = subs.find(sub => sub.endpoint === subscription?.endpoint &&
        sub.keys.auth === subscription?.keys?.auth && sub.keys.p256dh === subscription?.keys?.p256dh);
      return Response.json({ topics: item?.topics ?? null, subscribed: Boolean(item) });
    }

    if (url.pathname === "/unsubscribe" && request.method === "POST") {
      let body = null;
      try { body = await request.json(); } catch (e) { }
      const endpoint = body && body.endpoint;
      const subs = await this.subs();
      const list = subs.filter((s) => s.endpoint !== endpoint);
      await this.state.storage.put(PUSH_KEY, list);
      return Response.json({ ok: true, total: list.length });
    }

    if (url.pathname === "/test" && request.method === "POST") {
      const body = await request.text();
      let text = "Проверка уведомлений Q05";
      try { const j = JSON.parse(body); if (j && j.text) text = j.text; } catch (e) { }
      const result = await this.sendToAll("Q05", text, "test");
      return Response.json({ ok: true, ...result });
    }

    if (url.pathname === "/evaluate" && request.method === "POST") {
      let state = null;
      try { state = await request.json(); } catch (e) { }
      return Response.json(await this.evaluate(state));
    }

    if (url.pathname === "/probe-store" && request.method === "POST") {
      let body = null;
      try { body = await request.json(); } catch (e) { }
      await this.state.storage.put("probe", body && body.body ? body.body : null);
      return Response.json({ ok: true });
    }

    if (url.pathname === "/probe-last") {
      return Response.json({ body: (await this.state.storage.get("probe")) || null });
    }

    if (url.pathname === "/count") {
      return Response.json({ total: (await this.subs()).length });
    }

    if (url.pathname === "/clear" && request.method === "POST") {
      await this.state.storage.put(PUSH_KEY, []);
      return Response.json({ ok: true, total: 0 });
    }

    return new Response("not found", { status: 404 });
  }
}
