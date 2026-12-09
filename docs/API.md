# API Q05 Cloud

Контракт HTTP API между PWA, головным устройством и Worker. Источник истины — [`server/worker.js`](../server/worker.js), тесты — [`tests/`](../tests). Код совместим с Cloudflare Workers и `workerd`; текущий production работает на self-hosted `workerd` + Caddy. Это техническая документация исследовательского снимка, а не описание поддерживаемого сервиса.

## Базовые правила

- База: `https://<host>`; текущий production — `https://q05.demetra.ru:5443`, демо — `https://cloud.q05.workers.dev`. Все пути ниже относительны.
- Формат: JSON UTF-8, если не указано иное.
- Ответы API отдаются с `cache-control: no-store`.
- Один Worker обслуживает один автомобиль.
- Версионирования путей нет: контракт соответствует текущему снимку кода.

## Аутентификация

| Роль | Как передаётся | Область |
|---|---|---|
| Устройство | `X-Token: <Q05_DEVICE_TOKEN>` | `/api/poll`, `/api/status`, `/api/version`, `/api/ota/manifest`, `/warmcfg.apk`, `/api/camera/device/key` |
| Администратор | `Authorization: Bearer <Q05_ADMIN_KEY>` | `/api/*`, кроме `/api/poll`, `/api/status` и `/api/ota/manifest` (только устройство) |
| Браузер | cookie `__Host-q05` после `/login` или `__Host-q05-pair` после `/pair` | интерфейс, `/api/state`, `/api/command`, расписание, история |
| Камера-устройство | `Authorization: Bearer <CAMERA_DEVICE_KEY>` | `/api/camera/device/*`, `/api/wake/ws`; `X-Cert` — привязка сборки |

Для браузерных изменяющих запросов (`POST`, `PUT`, `PATCH`, `DELETE`) требуется совпадение `Origin` с origin Worker. Иначе — `403`.

При включённой привязке сборки проверяется `X-Cert` (SHA-256 сертификата подписи APK) для `/api/poll`, `/api/status` и камерных маршрутов устройства.

## Общие ответы

| Код | Значение |
|---|---|
| `200` | Успех |
| `204` | Успех без тела; для `/api/poll` — команды нет |
| `400` | Некорректное тело, поле или формат |
| `401` | Нет аутентификации или сессия недействительна |
| `403` | Роль, origin, сертификат или команда не разрешены |
| `404` | Маршрут отключён или отсутствует ресурс |
| `405` | Метод не разрешён |
| `413` | Тело больше лимита |
| `429` | Очередь переполнена или превышен лимит попыток входа |
| `503` | Не заданы обязательные секреты профиля |

Ошибки обычно имеют вид `{ "error": "код" }`, например `command_not_allowed`, `queue_full`, `bad_timer`, `cert_not_allowed`.

## Состояние и телеметрия

### `POST /api/status`

Принимает отчёт головного устройства.

- Роль: устройство.
- Тело: полный отчёт ГУ, до 64 КиБ. Сервер добавляет поле `at` (Unix-время).
- Ответ: `200 { "ok": true }`.
- `400` — тело не является объектом; `413` — превышен размер.
- Если в отчёте есть `commandId`, `cmd` и `reply`, сервер сохраняет ответ на команду в `commandReplies` (до 40 записей). Для `cmd: "settings"` дополнительно разбирается JSON-снимок настроек.

Основные поля отчёта, которые использует PWA: `soc`, `range`, `temp`, `cabin`, `outside`, `tpms`, `tpmsTemp`, `chargeLimit`, `windowsPer`, `windows`, `locked`, `trunk`, `sentry`, `ignition_on`, `climate`, `appVersion`, `appBuild`. Полный набор зависит от версии Android-клиента; сервер хранит отчёт целиком.

### `GET /api/state`

- Роль: браузер или администратор.
- Ответ:

```json
{
  "state": {},
  "stateRefresh": { "id": "uuid", "at": 0 },
  "settingsSnapshot": { "id": 1, "detail": "...", "settings": {}, "at": 0 },
  "commandReplies": [{ "id": 1, "detail": "...", "at": 0 }],
  "queue": [{ "id": 1, "cmd": "lock", "at": 0, "expiresAt": 0 }],
  "history": [{ "at": 0, "text": "..." }],
  "schedule": [],
  "carId": "q05"
}
```

`state` может содержать `staleData: true`, `cabinStale` и `outsideStale`, если машина спала и сервер подставил последнее известное значение. `history` — последние 40 событий.

## Команды

### `POST /api/command`

- Роль: браузер или администратор.
- Тело: `{ "cmd": "lock" }`.
- Браузер ограничен белым списком `isUserCommand` в `worker.js`; администратор может отправить любую команду.
- Заголовок `Idempotency-Key` (необязательно): `8..64` символа `[A-Za-z0-9_-]`. Повтор с тем же ключом в течение 10 минут возвращает существующую команду с `duplicate: true`.
- Ответ: `{ "queued": { "id": 1, "cmd": "lock", "at": 0, "expiresAt": 0 } }`.
- `403 command_not_allowed` — команда не в белом списке; `429 queue_full` — очередь заполнена.
- Ручная команда живёт 30 минут (`MANUAL_COMMAND_TTL`).

### `DELETE /api/command/:id`

- Роль: администратор.
- Удаляет непринятую ручную команду из очереди.
- Ответ: `{ "cancelled": 1 }` или `404 not_pending`.

### `GET /api/poll?wait=N`

- Роль: устройство.
- `wait` — long-poll в секундах, `0..50`; по умолчанию `0`.
- Ответ: `200` с элементом очереди или `204`, если команды нет.
- Элемент содержит `id`, `cmd`, `at`, `expiresAt`, при необходимости `admin`, `automatic`, `sentryHours`, `climateMinutes`.
- Просроченные и запрещённые команды пропускаются.

## Расписание

### `GET /api/schedule`

- Роль: браузер или администратор.
- Ответ: `{ "timers": [...] }`.

### `POST /api/schedule`

- Тело: `{ "timers": [ ... ] }`, не больше 32 таймеров.
- Поля таймера: `on` (boolean), `time` (`HH:MM`), `days` (строка из цифр `1..7`), `dur` (`5..180` минут), `temp` (`17.5..32.5`), опционально `lastFired` (`YYYY-MM-DD`).
- Ответ: `{ "timers": [...] }`; ошибки — `400 bad_schedule` / `bad_timer`; `413 too_large`.

### `POST /api/sentry`

- Роль: браузер или администратор.
- Тело: `{ "hours": 0..72 }`; `0` отменяет автоотключение.
- Ответ: `{ "sentryOffAt": 0 }`.

## История и диагностика

Подробное описание полей АКБ и поездок — [HEALTH-TRIPS.md](HEALTH-TRIPS.md).

| Маршрут | Роль | Ответ |
|---|---|---|
| `GET /api/health/history` | браузер/админ | `{records, settings, lastAt, nextAt, serverNow, carId, ownerId}` |
| `POST /api/health/history/save` | браузер/админ | результат сохранения снимка АКБ |
| `POST /api/health/history/settings` | браузер/админ | `{settings, lastAt, nextAt}`; `intervalDays` — `7/14/30` |
| `GET /api/night` | браузер/админ | `{points: [...]}` — до 1500 точек |
| `POST /api/state/refresh` | браузер/админ | запрос обновления состояния через камерный DO |
| `GET /api/version` | устройство/браузер/админ | `{versionCode, versionName, pageBuild, timezone, apkSha256}` |

## OTA

### `GET /api/ota/manifest`

- Роль: устройство (`X-Token`).
- Отдаёт содержимое `server/web/ota/manifest.txt` из assets binding.
- Ответ: текст манифеста `Q05OTA1...`.
- `401` — нет аутентификации или неверный токен; `403` — запрос не от устройства (например, браузер); `404` — assets не настроены.

### `GET /warmcfg.apk`

- Требует авторизации; предназначен устройству.
- Отдаёт APK только при заданном `Q05_OTA_SHA256`; иначе `404`.
- APK в публичном репозитории отсутствует.

Формат манифеста и проверки — в [OTA.md](OTA.md).

## Привязка и вход

| Маршрут | Роль | Ответ |
|---|---|---|
| `GET/POST /login` | публично | страница входа; успешный POST — `303` и cookie `__Host-q05` |
| `GET /pair` | публично при `Q05_PAIRING_ENABLED=1` | страница привязки |
| `POST /pair` | публично | `204` и cookie `__Host-q05-pair`; нужен `X-Q05-Pair-Code` и точный `Origin` |
| `POST /api/pair/issue` | админ | `{url, expiresIn}`; ссылка действует 10 минут |
| `POST /api/pair/revoke` | админ | `204`; отзывает приглашение и сессии привязки |

## Привязка сборки

### `/api/admin/cert`

- Роль: администратор.
- `GET` — `{certs, enforced, camEnforce}`.
- `POST` `{cert}` — добавить SHA-256 сертификата (64 hex).
- `DELETE` — очистить список.
- `PUT`/`PATCH` `{camEnforce: true|false}` — включить проверку сертификата для камер.
- Пока список пуст, проверка сертификата отключена.

## Камеры и пробуждение

Камерные маршруты обслуживает отдельный Durable Object (`server/camera.js`):

- `GET /api/camera/access` — доступность камер.
- `POST /api/camera/stream/ws-token` — короткоживущий токен потока.
- `WS /api/camera/stream/ws` — видеопоток.
- `POST /api/camera/request`, `GET /api/camera/frame` — запрос и получение кадра.
- `POST /api/camera/stream/start` — аренда с `view`, `transport` и `quality` (`0..2`).
- `GET/PUT /api/camera/device/stream` — состояние потока устройства и приём кадра.
- `POST /api/camera/device/poll`, `PUT /api/camera/device/frame` — обмен кадрами.
- `WS /api/wake/ws`, `POST /api/wake/send`, `GET /api/wake/log` — канал пробуждения и журнал.
- `GET /api/camera/device/key` — выдача ключа камеры устройству; `404 camera_disabled`, если ключ не задан.

Точные поля камерных запросов и качество потока описаны в [CAMERAS.md](CAMERAS.md) и `camera.js`; это исследовательский контракт, а не стабильный SDK.

## Push

Маршруты `/api/push/*` обслуживает `Q05Push`:

- `POST /api/push/subscribe`, `POST /api/push/unsubscribe`;
- `GET /api/push/count`, `POST /api/push/preferences`, `POST /api/push/test`, `POST /api/push/clear`.

Доступ: администратор или внутренний токен Worker. Доставка зависит от браузера и push-сервиса.

## Лимиты

| Ограничение | Значение |
|---|---|
| Очередь команд | 200 |
| Таймеры расписания | 32 |
| TTL ручной команды | 1800 секунд |
| Тело `/api/status` | 64 КиБ |
| Тело `/api/command` | 8 КиБ |
| Тело `/api/schedule` | 16 КиБ |
| Тело `/api/sentry` | 1 КиБ |
| `Idempotency-Key` | 8–64 символа, память 10 минут, до 20 записей |
| Попытки входа | 10 за 5 минут на адрес |

## Связанные документы

- [BACKEND.md](BACKEND.md) — устройство Worker и Durable Objects.
- [COMMANDS.md](COMMANDS.md) — команды автомобиля.
- [DATA.md](DATA.md) — модель хранения.
- [OTA.md](OTA.md) — манифест и проверки обновления.
- [WAKE.md](WAKE.md) — удержание ГУ и каналы пробуждения.
