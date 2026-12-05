# Урезанный HTTPS-стенд на Cloudflare

Дополнительный профиль для оценки развёртывания без полного набора функций. Он обслуживает демо, приглашения и телеметрию: `https-sandbox` принимает только синтетический отчёт из трёх полей, `https-vehicle` — реальную форму отчёта с ограниченным набором сохраняемых полей и без команд. Полное самостоятельное развёртывание со всеми функциями описано в [SELFHOSTED](SELFHOSTED.md).

1. Создайте свой аккаунт Cloudflare. В разделе Workers & Pages настройте свой поддомен workers.dev. Скопируйте Account ID из панели этого аккаунта и запишите только часть имени перед .workers.dev.
2. Установите Node.js и pnpm согласно README и получите отдельную локальную копию исходников. Выберите уникальное имя с префиксом q05-sandbox-. Убедитесь в панели Cloudflare, что имя ещё свободно.
3. Подготовьте конфигурацию. Команды этого шага работают локально.

```powershell
pnpm install --frozen-lockfile
node scripts/setup-sandbox.mjs '<Account ID>' '<поддомен>' 'q05-sandbox-mytest'
pnpm exec wrangler deploy --config server/wrangler.sandbox.toml --dry-run
```

Скрипт один раз записывает случайный административный ключ и ключ имитатора в server/.env.sandbox-secrets.json. Оба файла исключены из Git. Для Windows ограничьте права доступа к рабочей копии. Храните ключи в своём защищённом хранилище. При повторном запуске для той же установки файлы сохраняются.

4. После допуска внешнего теста выполните вход через браузер, сверьте аккаунт и самостоятельно запустите единственную изменяющую внешнюю команду. Она создаёт новый Worker, статические assets и пространство SQLite Durable Objects по миграции v1.

```powershell
pnpm exec wrangler login
pnpm exec wrangler whoami
pnpm exec wrangler deploy --config server/wrangler.sandbox.toml --secrets-file server/.env.sandbox-secrets.json
```

Worker принимает HTTPS-запросы только для точного URL из конфигурации. /demo доступен с демонстрационными данными. Для приватной страницы единственный штатный путь — одноразовое приглашение от администратора. Внешний профиль не принимает пароль браузера. Пока проверены маршрутизация и сборка, а внешний экземпляр, его расходы и работа с телефона ещё требуют отдельного прогона.

5. Запишите Worker name, URL, Version ID и Deployment ID из CLI или панели. Сверьте /demo, отказ /api/state без авторизации, выдачу, погашение и отзыв приглашения, затем один синтетический отчёт. Для приглашения используйте POST /api/pair/issue с административным Bearer из вашего хранилища. /api/status принимает только X-Token имитатора и синтетические числовые поля по руководству [STAND](STAND.md).

Один Worker и одна привязка SQLite соответствуют одному стенду. Изменения production, миграция старых объектов и подключение живого ГУ требуют отдельных процедур. Для обновления сначала повторите dry-run, запишите текущий Version ID и проверьте совместимость хранения. Удаление Worker или DO может уничтожить данные: выполняйте только в правильном аккаунте и только когда закрыли вопрос резервирования. [Wrangler](https://developers.cloudflare.com/workers/wrangler/commands/workers/) · [Тарифы Durable Objects](https://developers.cloudflare.com/durable-objects/platform/pricing/)

Команды проверки после первого развёртывания выполняются только для выбранного синтетического окружения.

```powershell
node scripts/sandbox-client.mjs check
node scripts/sandbox-client.mjs report
node scripts/sandbox-client.mjs invite
Start-Process (Get-Content .local-invite.txt -Raw)
node scripts/sandbox-client.mjs revoke
```

Откройте приглашение и проверьте отчёт до отзыва. После отзыва обновление страницы должно вернуть форму приглашения. Используйте отдельную рабочую копию на каждый стенд.

## Минимальные действия владельца

1. Выберите отдельный тестовый аккаунт, настройте его поддомен workers.dev и проверьте, что имя будущего Worker свободно. Для подготовки нужны только Account ID, поддомен и новое имя формата q05-sandbox-. Ключи в чат передавать не требуется.
2. Для внешнего запуска войдите на своём ПК через `pnpm exec wrangler login`. Запустите команду ниже лично либо отдельно разрешите её выполнение для выбранного аккаунта и имени.

```powershell
$account = '<Account ID>'
$subdomain = '<поддомен>'
$worker = 'q05-sandbox-mytest'
./scripts/cloudflare-sandbox.ps1 -AccountId $account -Subdomain $subdomain -WorkerName $worker
./scripts/cloudflare-sandbox.ps1 -AccountId $account -Subdomain $subdomain -WorkerName $worker -ApplyTo "$account/$worker"
```

Первая команда генерирует параметры и выполняет dry-run. Вторая повторяет эту проверку, загружает конфигурацию и секреты, затем проверяет доступность демо и отказ приватного маршрута без авторизации. После этого сценарий report → invite → подтверждение в браузере → revoke проверяет синтетические данные и отзыв. Команда с ApplyTo предназначена для отдельного тестового Worker.
