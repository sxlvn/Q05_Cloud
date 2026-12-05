// Service worker: приём push-уведомлений и открытие приложения по нажатию.
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (event) => event.waitUntil(self.clients.claim()));

self.addEventListener("push", (event) => {
  let data = {};
  try {
    data = event.data ? event.data.json() : {};
  } catch (e) {
    try { data = { body: event.data ? event.data.text() : "" }; } catch (e2) { data = {}; }
  }
  const title = data.title || "Q05";
  const options = {
    body: data.body || "",
    tag: data.tag || "q05",
    icon: "/app-icon-192.png",
    badge: "/logo-titanium.png",
    renotify: true,
    data: { url: data.url || "/" },
  };
  event.waitUntil(self.registration.showNotification(title, options));
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  event.waitUntil((async () => {
    const target = (event.notification.data && event.notification.data.url) || "/";
    const all = await self.clients.matchAll({ type: "window", includeUncontrolled: true });
    for (const client of all) {
      if (client.url.startsWith(self.location.origin)) {
        await client.focus();
        return;
      }
    }
    await self.clients.openWindow(target);
  })());
});
