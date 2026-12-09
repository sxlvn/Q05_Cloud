# Self-hosted Q05 Cloud

Техническая справка о текущей production-схеме Q05 Cloud. Это не руководство по развёртыванию и не предложение установки: проект личный, без поддержки и гарантий.

## Текущая схема

Production перенесён с Cloudflare Workers на собственный сервер:

```text
https://q05.demetra.ru:5443
```

Схема:

```text
PWA / Android-клиент
        │ HTTPS
        ▼
      Caddy  ── TLS, Let's Encrypt, reverse proxy
        │ HTTP
        ▼
      workerd ── Worker.js, assets, cron
        │
        ▼
  Durable Objects + SQLite на диске
```

- **workerd** — тот же runtime, что используется Cloudflare Workers; `server/worker.js`, `server/camera.js` и `server/push.js` выполняются без переписывания на Node.js.
- **Caddy** завершает HTTPS и проксирует запросы в workerd.
- **SQLite** хранит состояние Durable Objects на локальном диске; это не реплицируемое облачное хранилище.
- **Демо** `https://cloud.q05.workers.dev/demo` остаётся на Cloudflare Workers как витрина интерфейса с синтетическими данными.

## Зачем переносили

Причина — не желание сменить платформу, а фактическая проблема мобильного канала автомобиля:

- через мобильный интерфейс `ccmni1` TCP до Cloudflare открывался, но TLS-сессия не завершалась (`Read timed out`);
- в логах Cloudflare были массовые `499` с мобильного IP;
- телеметрия периодически не доходила, команды не ставились в очередь;
- новый сервер прошёл с `ccmni1` 28 проверок: DNS, TCP, TLS 1.3, GET, POST/PUT до 128 КиБ, WebSocket и 10 повторов TLS+GET.

После переключения телеметрия и камера пошли через новый сервер; мобильный путь был подтверждён отдельным тестом. Безопасная команда из очереди не проверялась: для неё не было admin-доступа.

## Клиент и переключение

Переключение выполнялось на стороне головного устройства заменой `/data/local/tmp/remote-conf`:

```text
cloud=https://q05.demetra.ru:5443
cloudtoken=<production device token>
camerakey=<production camera key>
```

APK при этом не пересобирался: версия 478 поддерживает HTTPS с нестандартным портом. Для отката сохраняется копия предыдущего `remote-conf`; возврат выполняется заменой файла и перезапуском приложения.

## Совместимость кода

Публичный серверный код остаётся Workers-совместимым. В нём используются стандартные API, которые поддерживает workerd:

- `fetch`, `Request`, `Response`, `URL`;
- `crypto.subtle`;
- `DurableObject` и `state.storage`;
- `WebSocketPair` и WebSocket-hibernation;
- `env.ASSETS.fetch`;
- `scheduled`/cron;
- `ctx.waitUntil`.

Специфичных для Cloudflare `request.cf`, R2/KV/D1 или `HTMLRewriter` в коде нет. Поэтому один и тот же Worker может работать и на Cloudflare, и на workerd.

## Reverse proxy

При работе за Caddy Worker видит внутренний `http`, а браузер приходит с `Origin: https://…`. Для login, QR-привязки и cookie `__Host-` нужен корректный публичный origin.

В тестовом/миграционном комплекте для этого использовался минимальный патч копии Worker:

```text
X-Forwarded-Proto: https  →  publicOrigin = https://<host>
```

Патч не входит в публичный `server/worker.js` как отдельная функция; это операционная адаптация конкретного reverse proxy. При самостоятельном запуске за HTTPS-прокси её нужно учесть.

## Переезд данных

Полный дамп Durable Objects с Cloudflare без изменения production Worker невозможен: существующие endpoints отдают только часть данных.

Что переносилось:

- состояние автомобиля (`state`);
- расписание климата;
- часть истории АКБ и ночных точек — в зависимости от доступного export/import;
- сертификат сборки.

Что не переносится автоматически:

- очередь команд и история событий сверх последних 40;
- `commandReplies` сверх последних 40;
- push-подписки;
- полный SQLite-дамп Durable Object;
- приватные GPS/логи из полного экспорта.

Push-подписки после переезда нужно создавать заново. Историю АКБ, ночной журнал и очередь следует переносить отдельной миграционной логикой или принимать потери.

## Backup и эксплуатация

В self-hosted схеме нет Cloudflare time-travel и репликации. Резервная копия — это остановка workerd, копирование SQLite-файлов Durable Objects в архив и восстановление из него.

Ограничения текущей схемы:

- один хост, один автомобиль, без HA и репликации;
- доступность зависит от питания, сети и обслуживания сервера;
- assets и cron в workerd запускаются с experimental-флагами;
- обновление workerd требует регрессии assets/cron/WebSocket;
- Caddy/сертификаты и firewall — зона ответственности владельца;
- публичный `/diag/*` на новом сервере был временным и требует отключения или авторизации.

## Что осталось на Cloudflare

- демонстрационная версия `cloud.q05.workers.dev/demo`;
- совместимость кода с Cloudflare Workers как альтернативным runtime;
- старые данные и настройки Cloudflare, если владелец решит вернуться.

Cloudflare больше не является основным production-каналом автомобиля. Демо не связано с текущим сервером и не является каналом управления.

## Связанные документы

- [BACKEND.md](BACKEND.md) — устройство Worker и Durable Objects.
- [DATA.md](DATA.md) — модель хранения и ограничения миграции.
- [API.md](API.md) — HTTP-контракт.
- [OTA.md](OTA.md) — обновления и подпись.
- [ANDROID-BUILD.md](ANDROID-BUILD.md) — сборка Android-клиента.
