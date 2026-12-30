# Сервер Jarvis

Серверная часть Jarvis: HTTP API для Android-клиента. Контракт API —
[docs/SERVER-API.md](../docs/SERVER-API.md). Отдельный компонент, от Android-кода
не зависит.

## Стек

- Python 3.12, FastAPI, Uvicorn, Pydantic v2.
- SQLite (стандартный модуль `sqlite3`), файл базы — один.
- PDF — `fpdf2` (нужен TrueType-шрифт с кириллицей: Arial в Windows,
  DejaVuSans в Linux — пакет `fonts-dejavu-core`).
- Почта — `imaplib` / `smtplib` из стандартной библиотеки.
- Тесты — pytest + httpx (TestClient), без сети и реального IMAP.

## Установка и запуск

```powershell
cd server
python -m venv .venv
.venv\Scripts\python.exe -m pip install -r requirements.txt
.venv\Scripts\python.exe -m jarvis_server
```

На Linux:

```bash
cd server
python3.12 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/python -m jarvis_server
```

Запуск одной командой: `python -m jarvis_server` (из каталога `server/`).

### Переменные окружения

| Переменная | По умолчанию | Назначение |
| --- | --- | --- |
| `JARVIS_HOST` | `127.0.0.1` | адрес прослушивания (для доступа из локальной сети — `0.0.0.0`) |
| `JARVIS_PORT` | `8150` | порт (чужие порты 8125, 8130, 8145–8147 не занимать) |
| `JARVIS_TOKEN` | — | Bearer-токен; если не задан, создаётся `data/token.txt` и печатается подсказка |
| `JARVIS_DB` | `data/jarvis.db` | путь к файлу SQLite |
| `JARVIS_BACKUP_KEY` | — | ключ шифрования резервных копий (если задан — архивы шифруются) |
| `JARVIS_IMAP_HOST`, `JARVIS_IMAP_PORT` (993), `JARVIS_IMAP_SSL` (true), `JARVIS_IMAP_USER`, `JARVIS_IMAP_PASSWORD`, `JARVIS_IMAP_FOLDER` (INBOX) | — | чтение почты по IMAP; без них раздел `/mail/*` отвечает 503 `not_configured` |
| `JARVIS_SMTP_HOST`, `JARVIS_SMTP_PORT` (465), `JARVIS_SMTP_SSL` (true), `JARVIS_SMTP_USER`, `JARVIS_SMTP_PASSWORD` | — | отправка почты; без них `/mail/send` и `/mail/messages/{id}/reply` отвечают 503 |
| `JARVIS_PDF_FONT` | — | путь к TTF-шрифту для PDF (иначе ищутся Arial/DejaVuSans) |

Файлы данных (`data/`) и `.venv/` в репозиторий не попадают (см. `.gitignore`).

## API

Все эндпоинты — под `/api/v1`, открытых нет: нужен заголовок
`Authorization: Bearer <токен>`. Ошибки — единый конверт
`{"error": {"code": "...", "message": "..."}}` (коды: `unauthorized` 401,
`forbidden` 403 при неверном токене, `not_found` 404, `validation_error` 422,
`not_configured` 503, `telegram_not_connected` 503, `internal_error` 500).
Полный контракт — [docs/SERVER-API.md](../docs/SERVER-API.md).

| Раздел | Эндпоинты |
| --- | --- |
| Аутентификация | `GET /auth/check` |
| Финансы | `POST /finance/import`, `GET/POST /finance/transactions`, `GET /finance/summary`, `GET /finance/compare`, `GET/POST /finance/subscriptions`, `DELETE /finance/subscriptions/{id}`, `GET /finance/until-salary`, `GET/POST /finance/budget`, `GET/POST /finance/rules`, `DELETE /finance/rules/{id}`, `GET/POST /finance/bills`, `POST /finance/bills/{id}/pay`, `GET /finance/savings`, `GET/POST /finance/profile` |
| Почта | `GET /mail/messages`, `GET /mail/messages/{id}`, `GET /mail/unread-count`, `GET /mail/summary`, `GET /mail/messages/{id}/attachments/{name}`, `POST /mail/send`, `POST /mail/messages/{id}/reply` |
| Документы | `GET/POST /documents`, `GET /documents/{id}`, `GET /documents/{id}/download`, `POST /documents/{id}/send-telegram` (всегда 503 `telegram_not_connected`) |
| Здоровье | `POST /health/import`, `GET /health/summary`, `GET /health/steps`, `/sleep`, `/weight`, `/pulse`, `/calories`, `GET/POST /health/entries`, `GET/POST /health/appointments`, `GET/POST /health/meals`, `GET /health/food-estimate` |
| Путешествия | `GET/POST /travel/flights`, `GET /travel/flights/{id}`, `POST /travel/packing` |
| Задачи | `GET/POST /tasks`, `DELETE /tasks/{id}`, `POST /tasks/{id}/run`, `GET /tasks/due` |
| Резервные копии | `POST /backup/export`, `GET /backup/export/{id}`, `POST /backup/import`, `GET /backup/verify/{id}` |
| Синхронизация | `POST/GET /sync/notes`, `GET /sync/status` |

### Формат CSV выписки (`POST /finance/import?format=csv`)

Разделитель `;`, кодировка UTF-8 (допускается cp1251), первая строка — заголовок
`Дата операции;Сумма;Валюта;Описание;Категория` (или
`date;amount;currency;description;category`). Дата — `ДД.ММ.ГГГГ` (или
`ГГГГ-ММ-ДД`), сумма — с запятой или точкой, минус — расход. Строки с ошибками
попадают в `skipped`. Повторный импорт той же строки (дата+сумма+валюта+описание)
считается дубликатом. Если категория в CSV не указана, работает категоризация:
правила из `/finance/rules` (по убыванию приоритета, подстрока описания) → словарь
ключевых слов по умолчанию → `доход` (для положительной суммы) / `прочее`.
В поле `categories` ответа — сумма модулей сумм по категориям.

### Формат импорта здоровья (`POST /health/import`)

- `format=json` (по умолчанию): список записей или `{"records": [...]}`, запись —
  `{"kind": "steps|sleep|weight|pulse|calories|water|workout", "date": "ГГГГ-ММ-ДД", "value": 123, "unit": "...", "note": "..."}`.
  Допускаются псевдонимы (`sleep_hours`, `weight_kg`, `pulse_avg`, `water_ml`, русские
  названия); `sleep` в минутах пересчитывается в часы, `water` в литрах — в мл.
- `format=csv`: заголовок `kind;date;value;unit;note` (разделитель `;` или `,`),
  дата `ГГГГ-ММ-ДД` или `ДД.ММ.ГГГГ`, сумма с запятой или точкой.

Повторный импорт той же записи (вид+дата+значение+единица+заметка) пропускается.

### Резервные копии

`POST /backup/export` собирает ZIP: файлы `<таблица>.json` (14 таблиц данных) и
`manifest.json` с перечнем файлов (`name`, `sha256`, `size`). Ответ содержит `id`,
`size`, `sha256`, `files`, `encrypted`. `GET /backup/verify/{id}` пересчитывает
хэши и сверяет с манифестом и записью в базе. `POST /backup/import` проверяет
целостность и полностью заменяет содержимое таблиц данными из архива.

Если задан `JARVIS_BACKUP_KEY`, архив — внешний ZIP с `manifest.json` и
`payload.bin`; `payload.bin` — внутренний ZIP, зашифрованный поточным XOR-ключом
(блоки keystream = SHA-256(ключ || номер блока)), в манифесте лежит
HMAC-SHA256(ключ, payload.bin). Без ключа архив не шифруется (`encrypted: false`).
Восстановление зашифрованного архива без ключа — 503 `not_configured`, с неверным
ключом — 422.

### Расписание задач

`schedule` — `daily HH:MM`, `cron M H * * *` (только минуты и часы, остальные
поля — `*`) или `at <ISO>`. Расчёт следующего запуска — модуль
`jarvis_server/schedule.py`. Время локальное. После `at` следующего запуска нет.

## Тесты

```powershell
cd server
.venv\Scripts\python.exe -m pytest
```

Тесты не требуют сети: почта — через `MockMailSource`, база — во временном каталоге.

## Развёртывание на Linux VPS (справка)

1. Установить Python 3.12 и `fonts-dejavu-core` (шрифт для PDF), создать venv и
   поставить зависимости, как выше.
2. Создать отдельного пользователя (например, `jarvis`), каталог `/opt/jarvis/server`
   и каталог данных `/var/lib/jarvis`. В `/etc/jarvis/env` (права 600) положить
   `JARVIS_TOKEN`, `JARVIS_DB=/var/lib/jarvis/jarvis.db`, при необходимости
   `JARVIS_BACKUP_KEY` и настройки IMAP/SMTP. Сервер слушает `127.0.0.1:8150`.
3. Юнит systemd `/etc/systemd/system/jarvis-server.service`:

   ```ini
   [Unit]
   Description=Jarvis server
   After=network-online.target

   [Service]
   User=jarvis
   WorkingDirectory=/opt/jarvis/server
   EnvironmentFile=/etc/jarvis/env
   ExecStart=/opt/jarvis/server/.venv/bin/python -m jarvis_server
   Restart=on-failure
   RestartSec=3

   [Install]
   WantedBy=multi-user.target
   ```

   `systemctl daemon-reload && systemctl enable --now jarvis-server`.
4. Наружу — только TLS-прокси (nginx/Caddy) на 443: проксировать на
   `http://127.0.0.1:8150`, заголовок `Authorization` пробрасывать как есть.
   Сертификат — Let's Encrypt. Порт 8150 наружу не открывать.
5. Резервные копии: `/var/lib/jarvis/backups/` и файл `jarvis.db` копировать
   штатными средствами (или через `/backup/export`).

## Ограничения честности

- Почта без настроенного IMAP/SMTP — 503 `not_configured`, данные не выдумываются.
- Telegram не подключён (ADR-036): `POST /documents/{id}/send-telegram` всегда 503
  `telegram_not_connected`.
- Расписание рейсов — только то, что добавил владелец; внешние источники не опрашиваются.
- Справочник калорий — небольшой встроенный набор типовых порций
  (`jarvis_server/health.py`, `FOOD_KCAL`); для неизвестных блюд ответ
  `{"known": false}` без оценки.
- Список вещей в `/travel/packing` — детерминированные правила, не ИИ.
