# Разработка и проверки

Материалы для изучения исходного кода и локальных проверок. Проект не сопровождается, установка на автомобиль и развёртывание рабочего экземпляра не поддерживаются.

## Структура

```text
.
├─ server/
│  ├─ worker.js              Worker (workerd/Cloudflare): роли, маршруты, Durable Objects
│  ├─ web/                   PWA: index.html, status.html, service worker, демо
│  ├─ wrangler.toml          локальный профиль
│  ├─ .dev.vars.example      шаблон локальных секретов
│  └─ camera.js, push.js, …  вспомогательные модули
├─ scripts/                  setup-local, stand, check-local, audit, smoke
├─ tests/                    node:test: роли, команды, OTA, камеры, push, лимиты
├─ assets/screenshots/       логотип, мобильные и десктопные снимки
├─ android/                  исследовательский снимок Android-приложения
├─ docs/                     функции, архитектура, стенд, скриншоты
└─ templates/                шаблон remote-conf для ГУ
```

Android-исходники опубликованы в `android/` как исследовательский снимок; сборка готового APK не подтверждена.

## Worker и PWA

- `server/worker.js` — единая точка: проверка origin, роли (`admin`, `device`, `browser`, `cameraDevice`), cookie `__Host-q05`, маршруты API, проксирование в Durable Objects.
- `server/web/index.html` — основной интерфейс и демо; `status.html` — публичная страница состояния.
- `server/web/sw.js` — service worker; статика отдаётся через assets binding.
- Durable Objects: состояние и очередь (`Q05`), камеры (`Q05CAM`), ночной журнал (`Q05NIGHT`), push (`Q05PUSH`), сертификаты (`Q05CERT`).

## Локальный запуск

```powershell
node scripts/setup-local.mjs
pnpm exec wrangler dev --config server/wrangler.toml --local --ip 127.0.0.1 --port 8787
```

- Демо: `http://localhost:8787/demo`
- Вход: `http://localhost:8787/login`, пароль — в `server/.dev.vars`.
- Отправка синтетического отчёта: `node scripts/local-client.mjs report`.

Локальный стенд использует loopback HTTP и собственные случайные секреты. Не коммитьте `server/.dev.vars` и локальное состояние `.wrangler`.

## Self-hosted runtime

Production работает не на Cloudflare, а на self-hosted `workerd` + Caddy + SQLite. Код тот же, но операционная обвязка отличается:

- Caddy завершает HTTPS и проксирует запросы в `workerd`;
- Worker видит внутренний `http`, поэтому login/QR требуют корректного `publicOrigin` (`X-Forwarded-Proto`);
- assets/cron в `workerd` запускаются с experimental-флагами;
- SQLite Durable Objects лежат на диске; backup — локальный архив, без репликации.

Конфигурация production, сертификаты и reverse-proxy патч в публичный репозиторий не входят. Подробнее — [SELFHOSTED.md](SELFHOSTED.md).

## Тесты и проверки

```powershell
pnpm install --frozen-lockfile
pnpm test
node scripts/audit.mjs
node scripts/check-local.mjs
```

- `pnpm test` — 22 теста: роли, отказы, отчёт, очередь, идемпотентность, расписание, история, привязка, камеры, push, OTA, лимиты.
- `audit.mjs` — запрещённые файлы и маркеры, PNG-блоки, история git.
- `check-local.mjs` — сквозной локальный прогон с перезапуском Worker.

`pnpm run build` выполняет `wrangler deploy --dry-run` и не публикует ресурсы.

## Конфигурация клиента

`templates/remote-conf.example`:

```text
cloud=https://<host>
cloudtoken=<Q05_DEVICE_TOKEN>
camerakey=<CAMERA_DEVICE_KEY>
tts=android
```

`cloud` — адрес self-hosted Worker (например, `https://q05.demetra.ru:5443`); для Cloudflare-демо это был бы `https://<worker>.workers.dev`. `tts=online` включается только при явном согласии на внешний синтез речи.

## Лицензия

MIT для собственного кода, copyright (c) 2026 sxlvn. Сторонние уведомления — `NOTICE.md`.
