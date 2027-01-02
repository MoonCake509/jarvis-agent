# Развёртывание сервера Jarvis на VPS

Файлы для запуска `server/` (Python 3.12, FastAPI, Uvicorn) на своём VPS с TLS.

**Честно о проверке.** На сервере сборки Docker CLI есть, но daemon не запущен,
поэтому `docker build` и `docker compose up` **не выполнялись**. Файлы ниже
написаны по исходникам `server/jarvis_server` и `server/README.md`; команды —
инструкция, а не отчёт о проверке. Первое развёртывание нужно проверить самому:
`curl` к `/api/v1/auth/check` и вход в веб-клиент `/web/login`.

## Что нужно

- VPS с Linux и доменом, направленным на его IP (для сертификата Let's Encrypt).
- Открытые порты 80 и 443.
- Секреты в `deploy/.env` (в репозиторий не попадает, см. `deploy/.gitignore`).

## Вариант A: Docker Compose (сервер + Caddy)

```bash
cp deploy/.env.example deploy/.env    # домен, токен, ключ резервных копий
docker compose -f deploy/docker-compose.yml up -d --build
docker compose -f deploy/docker-compose.yml logs -f jarvis
```

Сборка идёт из корня репозитория (`context: ..`), образ `jarvis-server:1.1.3`.
Данные — в именованном томе `jarvis-data`: `/data/jarvis.db`, `/data/backups`,
`/data/token.txt` (если `JARVIS_TOKEN` не задан, сервер создаёт токен сам).

Блок 21 (M2): порт 8150 наружу **не публикуется** — у `jarvis` только `expose`,
снаружи отвечает Caddy. Оба контейнера сидят во внутренней сети
`jarvis-internal` (`172.28.0.0/24`) со статическими адресами: Caddy —
`172.28.0.10`, сервер — `172.28.0.20`. Заголовкам `X-Forwarded-For` и
`X-Forwarded-Proto` сервер верит только от Caddy, поэтому в
`JARVIS_TRUSTED_PROXIES` по умолчанию указан один его адрес, а не вся сеть
Docker. Если подсеть `172.28.0.0/24` уже занята на вашем VPS, поменяйте её в
`deploy/docker-compose.yml` и в `JARVIS_TRUSTED_PROXIES`.

## Вариант B: systemd + Caddy на хосте

```bash
sudo useradd --system --home /opt/jarvis jarvis
sudo cp -r server /opt/jarvis/server
sudo -u jarvis python3.12 -m venv /opt/jarvis/venv
sudo -u jarvis /opt/jarvis/venv/bin/pip install -r /opt/jarvis/server/requirements.txt
sudo install -D -m 600 deploy/.env.example /etc/jarvis/server.env   # заполнить
sudo cp deploy/jarvis-server.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now jarvis-server
```

В `Caddyfile` для этого варианта замените `jarvis:8150` на `127.0.0.1:8150`
и запустите Caddy отдельно: `caddy run --config deploy/Caddyfile`.

## Переменные окружения

| Переменная | По умолчанию | Назначение |
| --- | --- | --- |
| `JARVIS_HOST` | `127.0.0.1` | адрес прослушивания; в контейнере `0.0.0.0` |
| `JARVIS_PORT` | `8150` | порт сервера |
| `JARVIS_TOKEN` | — | Bearer-токен; без него создаётся `data/token.txt` |
| `JARVIS_DB` | `data/jarvis.db` | файл SQLite; в контейнере `/data/jarvis.db` |
| `JARVIS_BACKUP_KEY` | — | ключ шифрования резервных копий (ADR-085) |
| `JARVIS_IMAP_*`, `JARVIS_SMTP_*` | — | почта; без них `/mail/*` отвечает 503 |
| `JARVIS_PDF_FONT` | — | TTF-шрифт для PDF; иначе ищутся Arial/DejaVuSans |
| `JARVIS_TRUSTED_PROXIES` | `127.0.0.1,::1` | сети, от которых веб-клиент верит `X-Forwarded-For` и `X-Forwarded-Proto` (блок 20, блок 21): Caddy добавляет заголовки сам, и лимит входа считается по реальному посетителю. В `docker-compose.yml` по умолчанию `127.0.0.1,::1,172.28.0.10` — только адрес Caddy; вся сеть Docker (`172.16.0.0/12`) больше не доверенная |
| `JARVIS_COOKIE_SECURE` | `auto` | флаг `Secure` сессионной cookie веб-клиента (блок 21, M1): `auto` — по схеме запроса или по `X-Forwarded-Proto: https` от доверенного прокси; `true`/`false` — безусловно |
| `JARVIS_SMTP_ALLOW_CLEARTEXT` | `false` | разрешить отправку письма открытым текстом, если `STARTTLS` не удался (блок 21, H3). По умолчанию отказ `STARTTLS` — это отказ от отправки |

## Проверка после запуска

```bash
curl -H "Authorization: Bearer $JARVIS_TOKEN" https://<домен>/api/v1/auth/check
```

Ожидается `200` и JSON с `ok`. Веб-клиент: `https://<домен>/web/login`.

## Чего здесь нет

- Конфига nginx: TLS делает Caddy, сертификаты выпускаются автоматически.
- Автоматического резервного копирования по расписанию: копии делает сам сервер
  (`POST /api/v1/backup/export`), шифрование — только при заданном `JARVIS_BACKUP_KEY`.
- Десктоп-клиента: его не делаем, для компьютера есть веб-клиент `/web/*`.
