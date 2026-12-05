# Разработка Q05 Cloud

## Структура

```text
.
├─ INSTALL.cmd / INSTALL.ps1     автоматический установщик selfhosted
├─ server/
│  ├─ worker.js                  Cloudflare Worker: роли, маршруты, Durable Objects
│  ├─ web/                       PWA: index.html, status.html, service worker, demo
│  ├─ wrangler.toml              локальный профиль
│  ├─ .dev.vars.example          шаблон локальных секретов
│  └─ camera.js, push.js, …      вспомогательные модули
├─ scripts/                      setup, selfhosted-client, check-local, audit, smoke
├─ tests/                        node:test: роли, команды, OTA, камеры, push, лимиты
├─ assets/screenshots/           логотип, мобильные и десктопные снимки
├─ android/                     исследовательский снимок Android без Body/BodyExact
├─ docs/                         установка, эксплуатация, функции, GitHub-деплой
└─ templates/                    шаблон remote-conf для ГУ
```

Android-исходники опубликованы в android/ как неполный исследовательский снимок: Body и BodyExact исключены, сборка готового APK не поддерживается.

## Worker и PWA

- `server/worker.js` — единая точка: проверка origin, роли (`admin`, `device`, `browser`, `cameraDevice`), cookie `__Host-q05`, маршруты API, проксирование в Durable Objects.
- `server/web/index.html` — основной интерфейс и демо; `status.html` — публичная страница состояния.
- `server/web/sw.js` — service worker; статика отдаётся через assets binding.
- Durable Objects: состояние/очередь (`Q05`), камеры (`Q05CAM`), ночной журнал (`Q05NIGHT`), push (`Q05PUSH`), сертификаты (`Q05CERT`).

### Локальный запуск

```powershell
node scripts/setup-local.mjs
pnpm exec wrangler dev --config server/wrangler.toml --local --ip 127.0.0.1 --port 8787
```

- Демо: `http://localhost:8787/demo`
- Вход: `http://localhost:8787/login`, пароль — в `server/.dev.vars`.
- Отправка синтетического отчёта: `node scripts/local-client.mjs report`.

### Тесты и проверки

```powershell
pnpm test
node scripts/audit.mjs
node scripts/check-local.mjs
```

- `pnpm test` — 21 тест: роли, отказы, отчёт, очередь, идемпотентность, расписание, история, привязка, камеры, push, OTA, лимиты.
- `audit.mjs` — запрещённые файлы/маркеры, PNG-блоки, история git.
- `check-local.mjs` — сквозной локальный прогон с перезапуском Worker.

### Расширение

1. Новый маршрут добавляйте в `worker.js` с проверкой роли и лимита тела.
2. Команды — только через `isUserCommand` и очередь; не добавляйте произвольный shell.
3. Состояние храните в Durable Object; не держите секреты в коде.
4. Для UI используйте существующие компоненты `server/web/index.html`; соблюдайте CSP и `Origin`-проверки.
5. Добавьте тест в `tests/` на новую роль/лимит.

## Selfhosted-развёртывание

```powershell
.\INSTALL.cmd
```

Или вручную:

```powershell
node scripts/setup-selfhosted.mjs <account> <subdomain> <worker> <carId> Asia/Irkutsk
pnpm exec wrangler deploy --config server/wrangler.selfhosted.toml --secrets-file server/.env.selfhosted-secrets.json
node scripts/selfhosted-client.mjs check
```

`setup-selfhosted.mjs` создаёт конфигурацию и секреты; `--dry-run` проверяет сборку. Не коммитьте `wrangler.selfhosted.toml` и `.env.selfhosted-secrets.json`.

## Android

Android-исходники опубликованы в ../android/ как исследовательский снимок без Body/BodyExact. Готового APK нет, сборка не поддерживается. Ограничения — [ANDROID.md](ANDROID.md) и [android/README.md](../android/README.md).

## Конфигурация ГУ

`templates/remote-conf.example`:

```text
cloud=https://<worker>.workers.dev
cloudtoken=<Q05_DEVICE_TOKEN>
tts=android
```

`tts=online` — только явное согласие на внешний синтез.

## Лицензия

MIT для собственного кода, copyright (c) 2026 sxlvn. Сторонние уведомления — `NOTICE.md`.
