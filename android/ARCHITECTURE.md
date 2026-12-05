# Архитектура Android-части

## Слои

- **UI**: `HmiV4Activity`, `MainActivity`, иконки и панели. HMI — основная панель; отдельные экраны открывают настройки и сервисные действия.
- **Фоновые службы**: `RemoteService` (опрос облака, команды, состояние), `BookService`/`Booker` (расписание и журнал), `VoiceService`/`Clips`/`Speech` (озвучивание), `KeepAliveAccessibilityService` (удержание/перезапуск).
- **Транспорт**: `Cloud` (свой Worker, `cloud`/`cloudtoken` из `/data/local/tmp/remote-conf`), `Net` (TLS, HTTP, камера), `Remote` (команды/статус), `CameraClient`/`CameraHttpServer` (локальные камеры).
- **Автомобильный слой**: `CarLink`, `Poly`, `VCar`, `Protocol`, `Reserve`, `BatteryPreheat`, `ChargeWatch`, `DriveMode`, `WakeChannel`. Часть идентификаторов и последовательностей зависит от прошивки и не является публичным API.
- **OTA**: `Updater` + `ota/` (манифест, политика, состояние). В публичном снимке это исследовательский код без серверного эндпоинта и проверки на ГУ.

## Поток данных

1. `/data/local/tmp/remote-conf` задаёт HTTPS-адрес Worker и токен устройства.
2. `RemoteService` отправляет отчёт на Worker и опрашивает очередь команд.
3. Команда проходит проверку роли/белого списка в Worker, затем `Remote`/`Body`/`BodyExact` вызывает вендорные свойства или broadcast.
4. PWA получает состояние через Worker; телефон привязывается одноразовой ссылкой.
5. Голосовые клипы ищутся в `/data/local/tmp/tts`, затем `assets/tts`, затем Android TTS/сетевой резерв.

## Границы

- `Body`/`BodyExact` включены; их происхождение описано в `PROVENANCE.md`.
- `Protocol`/`Reserve`/`Camera*` содержат исследовательские идентификаторы прошивки; это не официальный SDK.
- OTA-ключ в `assets/ota` — только публичная часть; приватный ключ не публикуется.
- APK и аудио не входят.
