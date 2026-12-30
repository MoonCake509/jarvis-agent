# Контракт API сервера Jarvis (этап 4)

Версия API — `/api/v1`. Все эндпоинты требуют заголовок `Authorization: Bearer <токен>`.
Открытых эндпоинтов нет: без токена — `401` и тело
`{"error": {"code": "unauthorized", "message": "..."}}`.

Формат ошибок единый:

```json
{"error": {"code": "not_found", "message": "Понятное сообщение на русском"}}
```

Коды: `unauthorized` (401), `forbidden` (403), `not_found` (404),
`validation_error` (422), `not_configured` (503 — возможность не настроена),
`internal_error` (500).

Даты — ISO-8601 (`2026-12-30`, `2026-12-30T10:00:00`). Суммы — числа в рублях
(округление до 2 знаков). Неизвестные поля в ответах клиент игнорирует.

## Аутентификация

| Метод | Путь | Ответ |
| --- | --- | --- |
| GET | `/api/v1/auth/check` | `{"ok": true, "version": "1"}` |

## Финансы

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| POST | `/finance/import` | тело — CSV выписки (`text/csv`), query `format=csv` | `{"imported": 12, "duplicates": 2, "skipped": 1, "from": "2026-11-01", "to": "2026-11-30", "categories": {"еда": 1000.0}}` |
| GET | `/finance/transactions` | `from`, `to`, `category`, `limit`, `offset` | `{"items": [Tx], "total": 120}` |
| POST | `/finance/transactions` | `{"amount": 500, "currency": "RUB", "category": "такси", "description": "...", "date": "2026-12-30", "merchant": "..."}` | Tx |
| GET | `/finance/summary` | `period=month\|week\|yesterday\|today\|all`, `date` | `{"period": {"from": "...", "to": "...", "label": "декабрь 2026"}, "total": 0.0, "count": 0, "by_category": [{"category": "еда", "amount": 0.0, "share": 0.0}], "previous": {"total": 0.0, "delta": 0.0, "delta_pct": 0.0}}` |
| GET | `/finance/compare` | `period`, `date` | `{"current": {...как summary}, "previous": {...}, "delta": {"total": 0.0, "delta_pct": 0.0}, "by_category": [{"category": "еда", "current": 0.0, "previous": 0.0, "delta": 0.0}]}` |
| GET | `/finance/subscriptions` | — | `{"items": [{"id": 1, "name": "...", "amount": 0.0, "period": "month", "next_charge": "2027-01-15", "active": true}]}` |
| POST | `/finance/subscriptions` | `{"name", "amount", "period", "next_charge"}` | элемент |
| DELETE | `/finance/subscriptions/{id}` | — | `{"deleted": true}` |
| GET | `/finance/until-salary` | — | `{"next_salary_date": "2027-01-10", "days_left": 11, "balance": 0.0, "left": 0.0, "daily_budget": 0.0, "currency": "RUB"}` |
| GET | `/finance/budget` | `month=YYYY-MM` | `{"month": "2026-12", "items": [{"category": "еда", "limit": 0.0, "spent": 0.0, "remaining": 0.0, "exceeded": false}]}` |
| POST | `/finance/budget` | `{"category": "еда", "limit": 15000}` | элемент |
| GET | `/finance/rules` | — | `{"items": [{"id": 1, "pattern": "такси", "category": "транспорт", "priority": 10}]}` |
| POST | `/finance/rules` | `{"pattern", "category", "priority"}` | элемент |
| DELETE | `/finance/rules/{id}` | — | `{"deleted": true}` |
| GET | `/finance/bills` | — | `{"items": [{"id": 1, "name": "интернет", "amount": 0.0, "due_date": "2027-01-05", "days_left": 6, "paid": false}]}` |
| POST | `/finance/bills` | `{"name", "amount", "due_date"}` | элемент |
| POST | `/finance/bills/{id}/pay` | — | элемент с `paid: true` |
| GET | `/finance/savings` | `year=YYYY` | `{"year": 2026, "total": 0.0, "by_month": [{"month": "2026-01", "amount": 0.0}]}` |
| GET | `/finance/profile` | — | `{"salary_day": 10, "monthly_income": 0.0, "balance": 0.0, "currency": "RUB", "savings_category": "сбережения"}` |
| POST | `/finance/profile` | те же поля (частично) | обновлённый профиль |

`Tx` = `{"id": 1, "date": "2026-12-30", "amount": -500.0, "currency": "RUB",
"category": "такси", "description": "...", "merchant": "...", "source": "csv|manual"}`.
Расход — отрицательная сумма, доход — положительная.

Формат CSV выписки (документируется и покрывается тестом): разделитель `;`,
кодировка UTF-8, первая строка — заголовок
`Дата операции;Сумма;Валюта;Описание;Категория` (допускаются и латинские
заголовки `date;amount;currency;description;category`), дата `ДД.ММ.ГГГГ`,
сумма с запятой или точкой, минус — расход.

## Почта

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| GET | `/mail/messages` | `limit`, `unread_only`, `query`, `from`, `since` | `{"items": [Msg], "total": 0}` |
| GET | `/mail/messages/{id}` | — | `{"id", "from", "to", "subject", "date", "unread", "body_text", "attachments": [{"name", "size", "content_type"}]}` |
| GET | `/mail/unread-count` | — | `{"count": 0}` |
| GET | `/mail/summary` | `period=week\|month` | `{"period": {...}, "total": 0, "unread": 0, "senders": [{"from": "...", "count": 0}], "subjects": ["..."], "attachments": 0, "text": "..."}` |
| GET | `/mail/messages/{id}/attachments/{name}` | — | бинарные данные вложения |
| POST | `/mail/send` | `{"to", "subject", "text"}` | `{"sent": true}` либо 503 `not_configured` |
| POST | `/mail/messages/{id}/reply` | `{"text"}` | `{"sent": true}` либо 503 |

`Msg` = `{"id", "from", "to", "subject", "date", "unread", "has_attachments", "snippet"}`.

Источник писем — интерфейс `MailSource` с реализацией на IMAP (`imaplib`) и
мок-реализацией для тестов. Если IMAP не настроен — 503 `not_configured`.

## Документы

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| GET | `/documents` | `query` | `{"items": [{"id", "title", "format", "size", "created_at", "updated_at"}]}` |
| GET | `/documents/{id}` | — | `{"id", "title", "format", "text", "created_at", "updated_at"}` |
| POST | `/documents` | `{"title", "text", "format": "txt\|pdf"}` | элемент |
| GET | `/documents/{id}/download` | — | файл (`text/plain` или `application/pdf`) |
| POST | `/documents/{id}/send-telegram` | — | **всегда** 503 `{"error": {"code": "telegram_not_connected", "message": "Telegram не подключён: TDLib отложен (ADR-036)"}}` |

## Здоровье

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| POST | `/health/import` | тело — JSON или CSV экспорта Health Connect, query `format=json\|csv` | `{"imported": 30, "kinds": {"steps": 10}, "from": "...", "to": "..."}` |
| GET | `/health/summary` | `date` | `{"date", "steps", "sleep_hours", "weight_kg", "pulse_avg", "calories", "water_ml", "workouts": [{"kind", "value", "unit", "note"}]}` |
| GET | `/health/steps` | `period=today\|week\|month`, `date` | `{"period": {...}, "total": 0, "average": 0.0, "days": [{"date", "steps"}]}` |
| GET | `/health/sleep` | `period`, `date` | `{"period": {...}, "total_hours": 0.0, "average_hours": 0.0, "days": [{"date", "hours"}]}` |
| GET | `/health/weight` | `period=month\|year`, `date` | `{"period": {...}, "current": 0.0, "start": 0.0, "delta": 0.0, "points": [{"date", "kg"}]}` |
| GET | `/health/pulse` | `period`, `date` | `{"period": {...}, "average": 0.0, "min": 0, "max": 0, "points": [{"date", "bpm"}]}` |
| GET | `/health/calories` | `period`, `date` | `{"period": {...}, "total": 0.0, "average": 0.0, "days": [{"date", "kcal"}]}` |
| POST | `/health/entries` | `{"kind": "water\|workout\|weight\|calories", "value", "unit", "note", "date"}` | элемент |
| GET | `/health/entries` | `kind`, `date` | `{"items": [...]}` |
| GET | `/health/appointments` | `upcoming=true` | `{"items": [{"id", "doctor", "specialty", "at", "place", "note"}]}` |
| POST | `/health/appointments` | те же поля | элемент |
| GET | `/health/meals` | `date`, `meal_type` | `{"items": [{"id", "name", "kcal", "date", "meal_type"}], "total_kcal": 0.0}` |
| POST | `/health/meals` | `{"name", "kcal", "meal_type", "date"}` | элемент |
| GET | `/health/food-estimate` | `name` | `{"name", "known": true, "kcal": 0.0, "note": "оценка по справочнику"}` либо `{"name", "known": false}` |

## Путешествия

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| GET | `/travel/flights` | `from`, `to` | `{"items": [{"id", "flight", "from", "to", "departure", "arrival", "terminal", "status"}]}` |
| POST | `/travel/flights` | те же поля | элемент |
| GET | `/travel/flights/{id}` | — | элемент |
| POST | `/travel/packing` | `{"destination", "days", "season", "activities": [...]}` | `{"destination", "days", "items": [{"name", "qty", "note"}]}` |

Расписание рейсов сервер не берёт из внешних источников: только то, что владелец
добавил сам. Пустой список — честный ответ «расписание не загружено».

## Фоновые задачи

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| GET | `/tasks` | — | `{"items": [{"id", "kind", "title", "schedule", "next_run", "enabled", "last_run"}]}` |
| POST | `/tasks` | `{"kind": "morning_digest\|evening_digest\|reminder\|report", "title", "schedule", "payload"}` | элемент |
| DELETE | `/tasks/{id}` | — | `{"deleted": true}` |
| POST | `/tasks/{id}/run` | — | `{"ran": true, "result": {...}}` |
| GET | `/tasks/due` | `now` (ISO) | `{"items": [...]}` |

`schedule` — либо `daily HH:MM`, либо `cron M H * * *` (минуты и часы, без
секунд), либо `at <ISO>`. Расчёт следующего запуска — отдельный модуль с тестами.

## Резервные копии

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| POST | `/backup/export` | — | `{"id": 1, "created_at", "size": 0, "sha256": "...", "files": 0}` |
| GET | `/backup/export/{id}` | — | ZIP-архив |
| POST | `/backup/import` | тело — ZIP | `{"restored": 0, "verified": true, "files": 0}` |
| GET | `/backup/verify/{id}` | — | `{"ok": true, "files": 0, "mismatches": []}` |

Архив — ZIP с `manifest.json` (список файлов и их sha256). Проверка целостности —
пересчёт хэшей. Шифрование: при заданном `JARVIS_BACKUP_KEY` архив шифруется
(поточным XOR-ключом с HMAC-подписью манифеста — простое и проверяемое);
без ключа архив не шифруется, и это пишется в ответе полем `encrypted`.

## Синхронизация заметок и журнала

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| POST | `/sync/notes` | `{"items": [{"client_id", "kind": "note\|journal", "text", "created_at", "updated_at"}]}` | `{"accepted": 0, "updated": 0, "ids": [...]}` |
| GET | `/sync/notes` | `since` | `{"items": [...], "total": 0}` |
| GET | `/sync/status` | — | `{"notes": 0, "journal": 0, "last_sync": "...", "server_time": "..."}` |

## Порт и запуск

Порт по умолчанию — 8150. Запуск одной командой:
`python -m jarvis_server` (значения из переменных окружения `JARVIS_HOST`,
`JARVIS_PORT`, `JARVIS_TOKEN`, `JARVIS_DB`).