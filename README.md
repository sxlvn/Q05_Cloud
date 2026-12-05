<p align="center">
  <img src="assets/screenshots/project-logo.png" width="160" alt="Q05 Cloud">
</p>

<h1 align="center">Q05 Cloud</h1>

<p align="center">
  Собственная облачная панель для Changan Qiyuan Q05: телеметрия, климат, камеры, история и команды — без централизованного сервера автора.
</p>

<p align="center">
  <a href="https://cloud.q05.workers.dev/demo"><b>Открыть действующее демо</b></a>
  ·
  <a href="docs/INSTALL.md">Установка</a>
  ·
  <a href="docs/DEVELOPMENT.md">Разработка</a>
  ·
  <a href="docs/SCREENSHOTS.md">Все скриншоты</a>
</p>

## Мобильное приложение

Реальные снимки интерфейса из действующего демо. iPhone 16 Pro Max, viewport 440 × 956 CSS px, DPR 3, PNG. Развёрнутые экраны сохранены целиком, поэтому их высота больше стандартного кадра 1320 × 2868.

<table>
  <tr>
    <td align="center"><a href="assets/screenshots/mobile/01-overview.png"><img src="assets/screenshots/mobile/01-overview.png" width="220" alt="Главный экран"></a><br><sub>Главный экран</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/02-expanded.png"><img src="assets/screenshots/mobile/02-expanded.png" width="220" alt="Все карточки"></a><br><sub>Все карточки</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/03-climate-schedule.png"><img src="assets/screenshots/mobile/03-climate-schedule.png" width="220" alt="Расписание климата"></a><br><sub>Расписание климата</sub></td>
  </tr>
  <tr>
    <td align="center"><a href="assets/screenshots/mobile/04-climate-temperature.png"><img src="assets/screenshots/mobile/04-climate-temperature.png" width="220" alt="Температура климата"></a><br><sub>Температура климата</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/12-battery-diagnostics.png"><img src="assets/screenshots/mobile/12-battery-diagnostics.png" width="220" alt="Диагностика батареи"></a><br><sub>Диагностика батареи</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/14-trips.png"><img src="assets/screenshots/mobile/14-trips.png" width="220" alt="Поездки"></a><br><sub>Поездки</sub></td>
  </tr>
  <tr>
    <td align="center"><a href="assets/screenshots/mobile/23-cameras.png"><img src="assets/screenshots/mobile/23-cameras.png" width="220" alt="Камеры"></a><br><sub>Камеры</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/20-lights.png"><img src="assets/screenshots/mobile/20-lights.png" width="220" alt="Свет"></a><br><sub>Свет</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/24-head-unit-settings.png"><img src="assets/screenshots/mobile/24-head-unit-settings.png" width="220" alt="Настройки ГУ"></a><br><sub>Настройки ГУ</sub></td>
  </tr>
</table>

Полная мобильная и десктопная галерея — [docs/SCREENSHOTS.md](docs/SCREENSHOTS.md).

## Возможности

| Раздел | Что делает | Статус |
|---|---|---|
| Телеметрия | Заряд, запас хода, температура, шины, пробег, состояние климата и замков | Проверено на синтетических данных Cloudflare |
| Команды | Климат, замки, окна, свет, сиденья, багажник, люк, плафон, гудок | Серверная очередь проверена; физическое исполнение — на автомобиле |
| Расписание | Таймеры климата, часовой пояс IANA, автозавершение | Проверено, включая cron |
| История батареи | Снимки SOH, температуры, пробега; настройки интервала | Проверено |
| Поездки | Расход, периоды, тарифы | Проверено на синтетическом отчёте |
| Камеры | Снимок, поток, пробуждение, отдельные ключи | Снимок проверен; поток — на стенде |
| Push | Подписка, предпочтения, отправка | Подписка и обработка проверены; реальная доставка в браузер — на стенде |
| PWA | Установка на Android/iPhone, офлайн-оболочка | Проверено |
| OTA | Версия, выдача APK, SHA-256 и подпись | Серверная часть проверена; установка APK — на ГУ |
| Привязка | Одноразовая ссылка, отзыв | Проверено |

> Android-приложение ГУ в этот репозиторий пока не включено: вопросы происхождения части автомобильного слоя не решены. Локальный релизный комплект с Android хранится отдельно и не распространяется до разрешения. Поэтому установка APK на ГУ здесь не заявляется как проверенная.

## Голосовые пакеты

Штатный механизм озвучивания сохраняется. Оригинальный пакет не распространяется; собственные WAV-фразы, список всех 401 файла, тексты, формат 22050 Гц/16 бит/моно, FFmpeg и порядок установки — в [docs/VOICE_PACK.md](docs/VOICE_PACK.md). Шаблон без аудио: [templates/voice-pack](templates/voice-pack/README.md).

## Принцип работы

```text
Браузер / PWA  ──HTTPS──▶  ваш Cloudflare Worker
                                  │
                                  ▼
                         Durable Objects (SQLite)
                                  │
                                  ▲
                    приложение ГУ (Android)
                                  │
                                  ▼
                            автомобиль
```

- Каждый владелец разворачивает Worker в своём аккаунте Cloudflare.
- Секреты, ключи камер, VAPID и пароль создаются локально при установке.
- Сервер автора не используется; демо работает на синтетических данных.
- Головное устройство связывается с Worker по токену устройства.

## Поддерживаемые автомобили и требования

- **Автомобиль:** Changan Qiyuan Q05; исследованная прошивка — SWC.5446. Совместимость других версий не гарантируется.
- **ГУ:** Android 9+; для части функций нужны системные права, которые зависят от прошивки.
- **Cloudflare:** бесплатный аккаунт с Workers и Durable Objects (SQLite); пластиковые/платные ресурсы не требуются.
- **Компьютер:** Windows 10/11, Node.js 22+, pnpm 11.25+; для Android — JDK 17, build-tools 34, android.jar 33.
- **PWA:** современный Chrome/Safari; для push — поддержка Web Push на телефоне.

## Быстрый старт

```powershell
git clone https://github.com/sxlvn/Q05_Cloud.git
cd Q05_Cloud
.\INSTALL.cmd
```

Установщик проверит зависимости, откроет вход Cloudflare, покажет доступные аккаунты, создаст конфигурацию и секреты, выполнит dry-run, запросит подтверждение, развернёт Worker и выведет HTTPS-адрес.

## Подробная установка

Пошаговая инструкция для владельца без опыта программирования: [docs/INSTALL.md](docs/INSTALL.md).

Кратко:

1. Зарегистрируйте аккаунт Cloudflare и включите Workers.
2. Установите Node.js и pnpm.
3. Скачайте репозиторий и запустите `INSTALL.cmd`.
4. Войдите в Cloudflare в браузере, выберите аккаунт, подтвердите Worker.
5. Получите адрес `https://<worker>.<subdomain>.workers.dev`.
6. Откройте адрес, войдите паролем из `server/.env.selfhosted-secrets.json`.
7. Установите PWA на телефон, привяжите его одноразовой ссылкой.
8. Подключите ГУ к своему Worker (инструкция в `docs/INSTALL.md`).

## Самостоятельная сборка и доработка

- Worker и веб-приложение: [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md), `server/`, `tests/`.
- Android: локальный комплект на основе 427, сборка описана в `docs/DEVELOPMENT.md`; исходники не публикуются до разрешения прав.
- Конфигурационные шаблоны: `server/.dev.vars.example`, `templates/remote-conf.example`.
- Тесты: `pnpm test`, `node scripts/check-local.mjs`.

## Известные ограничения

- Один автомобиль на Worker; мультиавтомобильного режима нет.
- Нет экспорта Durable Object: сохраняйте состояние до обновления.
- Ограничение попыток входа локальное; для распределённого перебора включайте Cloudflare Rate Limiting.
- Реальная push-доставка и поток камеры требуют отдельного стенда.
- Android-приложение и APK не входят в репозиторий; установка на ГУ не проверялась.
- Бета без централизованной поддержки, гарантий совместимости и дальнейших обновлений.

## Лицензия и условия

Собственный код — MIT, copyright (c) 2026 sxlvn, при условии принадлежности прав. См. [LICENSE](LICENSE) и [NOTICE.md](NOTICE.md).

Проект распространяется бесплатно, без централизованного сервера автора, индивидуальной технической поддержки и гарантий. Автомобильные интерфейсы и сторонние компоненты могут иметь собственные условия; публичное распространение спорных частей не выполняется до разрешения.
