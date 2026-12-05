# Развёртывание из GitHub

Возможны два пути Cloudflare. Оба требуют отдельного разрешения владельца; в v0.1.0-beta автоматического деплоя из репозитория нет.

## Workers Builds

Cloudflare Workers Builds подключает Git-репозиторий и собирает Worker при push.

1. В панели Cloudflare: **Workers & Pages → Create → Connect to Git**, выберите репозиторий и ветку.
2. Build command: `pnpm install --frozen-lockfile`.
3. Deploy command: `pnpm exec wrangler deploy --config server/wrangler.selfhosted.toml`.
4. Переменные `Q05_PROFILE`, `Q05_PUBLIC_ORIGIN`, `Q05_TIMEZONE`, `Q05_OTA_VERSION_*` должны быть в конфиге; секреты (`Q05_ADMIN_KEY`, `Q05_DEVICE_TOKEN`, `Q05_WEB_PASSWORD`, ключи камер, VAPID) задаются в **Settings → Variables and Secrets** и не попадают в репозиторий.
5. Миграции `v1`–`v2` применяются при первом деплое; повторные деплои сохраняют Durable Object.

Ограничение: конфигурация `server/wrangler.selfhosted.toml` содержит имя Worker и origin конкретного владельца и исключена из Git. Для Workers Builds её нужно либо закоммитить в отдельную приватную ветку без секретов, либо генерировать в build step из переменных окружения.

## GitHub Actions

Шаблон ручного запуска (не добавлен в репозиторий, чтобы не выполнять деплой случайно):

```yaml
name: Deploy Q05 Cloud
on:
  workflow_dispatch:
permissions:
  contents: read
jobs:
  deploy:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: pnpm/action-setup@v4
        with:
          version: 11.25.0
      - uses: actions/setup-node@v4
        with:
          node-version: 24.22.3
      - run: pnpm install --frozen-lockfile
      - run: pnpm exec wrangler deploy --config server/wrangler.selfhosted.toml
        env:
          CLOUDFLARE_API_TOKEN: ${{ secrets.CLOUDFLARE_API_TOKEN }}
          CLOUDFLARE_ACCOUNT_ID: ${{ secrets.CLOUDFLARE_ACCOUNT_ID }}
```

Секреты GitHub: `CLOUDFLARE_API_TOKEN` (шаблон «Edit Cloudflare Workers», ограниченный аккаунтом) и `CLOUDFLARE_ACCOUNT_ID`. Секреты Worker (`Q05_*`, VAPID, камеры) должны быть заранее заданы в Cloudflare; `wrangler deploy` без `--secrets-file` их не удаляет.

## Сравнение

| Критерий | Workers Builds | GitHub Actions | INSTALL.ps1 |
|---|---|---|---|
| Настройка | Панель Cloudflare | Workflow + секреты GitHub | Локальный запуск |
| Секреты | Secrets Cloudflare | Secrets GitHub + Cloudflare | Локальный файл |
| Ручное подтверждение | Нет (push) | `workflow_dispatch` | Да, два подтверждения |
| Риск случайного деплоя | Есть | Низкий | Нет |
| Подходит для v0.1.0-beta | После согласования | После согласования | Да |

Для первого публичного выпуска рекомендуется `INSTALL.ps1`: он не требует хранить секреты в GitHub и явно подтверждает аккаунт и деплой. CI-деплой можно включить позже отдельным решением.
