<p align="center">
  <img src="assets/screenshots/project-logo.png" width="160" alt="Q05 Cloud">
</p>

<h1 align="center">Q05 Cloud</h1>

<p align="center">
  Личный экспериментальный проект по удалённому управлению Changan Qiyuan Q05.
</p>

## Статус проекта

> **Это личный экспериментальный проект, а не готовый продукт.**
>
> - Основные задачи, ради которых создавался Q05 Cloud, реализованы.
> - Текущая production-схема — self-hosted `workerd` + Caddy + SQLite; демонстрационная версия остаётся на Cloudflare.
> - Исходный код опубликован для ознакомления и самостоятельного изучения технической реализации.
> - Готовый установочный APK не предоставляется.
> - Распространение приложения и техническая поддержка не предусмотрены.
> - Разработка ведётся нерегулярно, без обязательств по срокам и поддержке.

<p align="center">
  <img src="https://img.shields.io/badge/status-personal%20project-blueviolet" alt="Personal project">
  <img src="https://img.shields.io/badge/hosting-self--hosted-blue" alt="Self-hosted">
  <img src="https://img.shields.io/badge/source-available-blue" alt="Source available">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-green" alt="MIT"></a>
</p>

<p align="center">
  <a href="https://cloud.q05.workers.dev/demo"><b>Демонстрационная версия</b></a>
  ·
  <a href="docs/SCREENSHOTS.md">Все скриншоты</a>
  ·
  <a href="#документация">Документация</a>
</p>

## О проекте

Q05 Cloud — личный проект, в рамках которого я исследовал удалённое управление Changan Qiyuan Q05 со смартфона и компьютера: климат, заряд и диагностику батареи, камеры, поездки, геолокацию и другие функции автомобиля.

Проект вырос из практической задачи — получить собственный канал связи с автомобилем, не зависящий от сторонней подписки. Для этого были изучены головное устройство C281MCA2, его системный Android-слой и протоколы обмена с автомобилем, после чего собраны Worker, совместимый с Cloudflare Workers и `workerd`, веб-приложение и Android-приложение для головного устройства.

Сейчас основные задачи проекта решены, а production перенесён с Cloudflare Workers на собственный сервер с `workerd`, Caddy и SQLite. Репозиторий публикуется как технический архив: исходный код, архитектура, исследования и скриншоты реализованного интерфейса. Это не страница загрузки и не предложение готового решения.

## Демонстрационная версия

[**cloud.q05.workers.dev/demo**](https://cloud.q05.workers.dev/demo) — витрина веб-интерфейса с синтетическими данными, оставшаяся на Cloudflare Workers. Разделы и элементы управления можно открыть, но команды автомобилю не отправляются, а показания вымышлены. Это не текущий production-сервер автомобиля.

## Интерфейс приложения

<table>
  <tr>
    <td align="center"><a href="assets/screenshots/mobile/01-overview.png"><img src="assets/screenshots/mobile/01-overview.png" width="260" alt="Главный экран"></a><br><sub>Главный экран</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/03-climate-schedule.png"><img src="assets/screenshots/mobile/03-climate-schedule.png" width="260" alt="Расписание климата"></a><br><sub>Расписание климата</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/12-battery-diagnostics.png"><img src="assets/screenshots/mobile/12-battery-diagnostics.png" width="260" alt="Диагностика батареи"></a><br><sub>Диагностика батареи</sub></td>
  </tr>
  <tr>
    <td align="center"><a href="assets/screenshots/mobile/14-trips.png"><img src="assets/screenshots/mobile/14-trips.png" width="260" alt="Поездки"></a><br><sub>Поездки</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/20-lights.png"><img src="assets/screenshots/mobile/20-lights.png" width="260" alt="Управление светом"></a><br><sub>Управление светом</sub></td>
    <td align="center"><a href="assets/screenshots/mobile/07-windows.png"><img src="assets/screenshots/mobile/07-windows.png" width="260" alt="Стёкла"></a><br><sub>Стёкла</sub></td>
  </tr>
</table>

[Полная галерея](docs/SCREENSHOTS.md)

### Интерфейс головного устройства

Снимки локальной рабочей сборки 427 на Changan Qiyuan Q05.

<table>
  <tr>
    <td align="center"><a href="assets/screenshots/head-unit/01-home.png"><img src="assets/screenshots/head-unit/01-home.png" width="260" alt="Главный экран Q05 Cloud на головном устройстве"></a></td>
    <td align="center"><a href="assets/screenshots/head-unit/02-battery-preheat.png"><img src="assets/screenshots/head-unit/02-battery-preheat.png" width="260" alt="Подогрев АКБ на головном устройстве"></a></td>
    <td align="center"><a href="assets/screenshots/head-unit/08-event-log.png"><img src="assets/screenshots/head-unit/08-event-log.png" width="260" alt="Журнал событий на головном устройстве"></a></td>
  </tr>
</table>

[Все снимки ГУ](docs/SCREENSHOTS.md#снимки-с-гу)

## Что реализовано

Проект состоит из серверной части на Worker (`workerd`/Cloudflare), веб-приложения (PWA) и Android-приложения для головного устройства. Степень готовности и проверенности разных частей отличается; ниже перечислено то, что было реализовано и испытано в рамках проекта.

| Со смартфона или компьютера | Что доступно в интерфейсе |
|---|---|
| Климат и сиденья | Температура, расписание климата, подогрев и вентиляция сидений |
| Батарея и зарядка | Заряд, запас хода, лимит зарядки, напряжение 12 В, диагностика АКБ и история её состояния |
| Автомобиль | Замки, стёкла, зеркала, свет и багажник на совместимом ГУ |
| Камеры | Снимки, видеопоток и выбор качества low/medium/high на совместимом ГУ |
| Поездки и обслуживание | Пробег, расход, расчёт стоимости по тарифу и отметки о техобслуживании |
| Геолокация | Положение автомобиля на карте и открытие маршрута в навигаторе |
| Уведомления | Настройка событий и Web Push |

**На головном устройстве** реализованы применение выбранного режима движения при запуске и озвучивание событий. Штатное расписание подогрева АКБ зависит от интерфейса прошивки. Оригинальный голосовой пакет в репозиторий не входит. [Подробности функций](docs/FUNCTIONS.md) · [Свой голосовой пакет](docs/VOICE_PACK.md)

## Как это устроено

```text
Браузер / PWA
      │ HTTPS
      ▼
    Caddy  ── TLS, Let's Encrypt, reverse proxy
      │ HTTP
      ▼
    workerd ─── Durable Objects + SQLite
      ▲          состояние, камеры, ночной журнал, push, сертификаты
      │ отчёты и очередь команд
      ▼
Android-приложение на головном устройстве
      ▼
Автомобиль
```

Головное устройство передаёт телеметрию на self-hosted Worker и забирает из очереди доступные команды. Веб-приложение работает через тот же Worker. Cloudflare Workers остаётся совместимым runtime и площадкой демо, но не обслуживает текущий production-канал автомобиля.

### Технические особенности

- **Worker + workerd + Durable Objects.** Один и тот же Worker-код работает на Cloudflare Workers и на `workerd`. Состояние, очередь команд, расписание, история батареи, камеры, ночной журнал, push-подписки и сертификаты разделены между пятью Durable Object с SQLite-хранилищем.
- **Self-hosted production.** Caddy завершает HTTPS, `workerd` выполняет Worker, SQLite хранит Durable Objects на диске. Резервная копия — локальный архив SQLite; репликации и Cloudflare time-travel в этой схеме нет.
- **Планировщик.** Cron-триггер раз в минуту обслуживает расписание климата, автоотключение охраны, push-уведомления и ночной журнал.
- **PWA.** Интерфейс для телефона и компьютера, service worker и демонстрационный режим с синтетическими данными.
- **Android-клиент.** Системное приложение головного устройства: отчёты, очередь команд, камеры, OTA и голосовые события. Требует системных привилегий и совместимой прошивки.
- **Камеры.** Аренда кадра, качество low/medium/high, короткоживущие токены и отдельные ключи устройства и зрителя.
- **Безопасность.** Разделение ролей, подписанные сессии, проверка Origin, белый список команд, ограничения очереди и размеров запросов, проверка подписи APK при OTA.
- **Изоляция.** Один экземпляр Worker обслуживает один автомобиль; данные и ключи разных экземпляров не пересекаются.

Подробнее о self-hosted схеме — [docs/SELFHOSTED.md](docs/SELFHOSTED.md), об архитектуре — [docs/BACKEND.md](docs/BACKEND.md) и [android/ARCHITECTURE.md](android/ARCHITECTURE.md).

## Состав репозитория

```text
server/          Worker, PWA, Durable Objects, статика
android/         исследовательский снимок Android-приложения для ГУ
tests/           тесты Worker и PWA
scripts/         локальный стенд, проверки и вспомогательные утилиты
assets/          логотип и скриншоты интерфейса
docs/            функции, архитектура, разработка, скриншоты, голосовой пакет
templates/       шаблон конфигурации головного устройства
```

APK, голосовое аудио, приватные ключи и установочные сборки в репозитории отсутствуют.

## Проверенная среда

Q05 Cloud проверялся на одном Changan Qiyuan Q05 с головным устройством **C281MCA2**. В настройках ГУ отображается **SDA OS-N 1.2.1**, Android через ADB сообщает полный идентификатор сборки **`SWC.5446.RC281MCA203`** (`ro.build.display.id`). Другие прошивки и конфигурации не проверялись.

Текущий production работает на self-hosted `workerd` + Caddy; демонстрационная версия — на Cloudflare Workers. Текущая локальная сборка на ГУ — **478 / 5.67.87-q05cloud-app**; в публичном Android-снимке — исследовательские исходники 430, и он не является установочной поставкой.

## Документация

| Документ | Что внутри |
|---|---|
| [docs/FUNCTIONS.md](docs/FUNCTIONS.md) | Матрица реализованных функций и зависимостей |
| [docs/API.md](docs/API.md) | HTTP API, роли, запросы, ответы и лимиты |
| [docs/COMMANDS.md](docs/COMMANDS.md) | Команды автомобиля, обработчики и ID свойств |
| [docs/WAKE.md](docs/WAKE.md) | Удержание ГУ, пробуждение MCU и RTC-будильники |
| [docs/BACKEND.md](docs/BACKEND.md) | Устройство серверной части, профили, Durable Objects, безопасность |
| [docs/SELFHOSTED.md](docs/SELFHOSTED.md) | Текущая self-hosted схема, переезд с Cloudflare и ограничения |
| [docs/DATA.md](docs/DATA.md) | Модель хранения Durable Objects и резервное копирование |
| [docs/OTA.md](docs/OTA.md) | Манифест OTA, подпись и проверки |
| [docs/ANDROID-BUILD.md](docs/ANDROID-BUILD.md) | Сборка Android-клиента и инструменты |
| [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) | Структура кода, локальный запуск, тесты и проверки |
| [docs/STAND.md](docs/STAND.md) | Локальный стенд и API |
| [docs/ANDROID.md](docs/ANDROID.md) | Границы Android-части и риски |
| [docs/SCREENSHOTS.md](docs/SCREENSHOTS.md) | Полная галерея интерфейса |
| [docs/VOICE_PACK.md](docs/VOICE_PACK.md) | Формат и сборка собственного голосового пакета |
| [android/README.md](android/README.md) | Android-исходники и их происхождение |
| [android/MISSING.md](android/MISSING.md) | Что намеренно не входит в Android-снимок |
| [NOTICE.md](NOTICE.md) | Сторонние материалы и лицензии |

## Ограничения

- **Готового APK нет.** Android-исходники опубликованы как исследовательский снимок; установочная сборка не предоставляется, а её сборка и установка на автомобиль не поддерживаются.
- **Нет технической поддержки.** Проект не сопровождается, гарантий совместимости и сроков ответа нет.
- **Автомобильные функции требуют системных привилегий.** Android-клиент рассчитан на UID 1000, root/ADB и совместимую прошивку. Неверные команды и системные права могут повлиять на автомобиль.
- **Демо — только витрина.** Данные в нём синтетические, команды не отправляются; демо не связано с текущим production-сервером.
- **Self-hosted зависит от хоста.** Нет HA, репликации и Cloudflare time-travel; доступность, резервные копии и сертификаты — ответственность владельца.
- **Внешние сервисы.** Push, карты и тайлы не являются инфраструктурой автора и могут иметь собственные условия.
- **Один автомобиль на экземпляр.** Мультиавтомобильный режим не реализован.

## Если нужно готовое решение

Если вам необходимо готовое решение для удалённого управления автомобилем, рекомендую обратить внимание на проект **Chantel** — [https://chantel.online/](https://chantel.online/). Это не реклама и не партнёрская рекомендация, просто проект, который мне понравился.

## Лицензия

[MIT](LICENSE) применяется к собственному коду в пределах подтверждённых прав. Проект предоставляется «как есть», без обещаний поддержки, совместимости и дальнейших обновлений.
