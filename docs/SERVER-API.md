# Контракт API сервера Jarvis (этап 4)

Версия API — `/api/v1`. Все эндпоинты требуют заголовок `Authorization: Bearer <токен>`,
кроме страниц веб-клиента `/web/login` и статики `/web/assets/*` и JSON-эндпоинтов
`/api/v1/web/*`, которые дополнительно принимают сессионную cookie веб-клиента.
Без авторизации — `401` и тело
`{"error": {"code": "unauthorized", "message": "..."}}` (страницы `/web/*` без сессии —
редирект `302` на `/web/login`).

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

`schedule` — либо `daily HH:MM`, либо `cron M H * * *` (каждый день), либо
`cron M H * * DOW` (раз в неделю; DOW 0–7, 0 и 7 — воскресенье, 1 — понедельник),
либо `at <ISO>`. Расчёт следующего запуска — отдельный модуль с тестами.

Результат запуска:
- `morning_digest` / `evening_digest` — сводка из общего билдера: `{"kind": "morning_digest"|"evening_digest",
  "digest_kind": "morning"|"evening", "date", "generated_at", "sections": {...}, "text": "...",`
  плюс прежние поля `finance`, `health`, `mail_unread`, `unpaid_bills`;
- `report` — `{"kind": "report", "period": "month"|"week"|"today"|"yesterday", "finance": {...}, "subscriptions": [...], "text": "..."}`;
  период по умолчанию `month`, для `cron M H * * DOW` — `week`; можно задать `payload.period`.
  Для `period = "month"` добавляется поле `month: "YYYY-MM"`.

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

## Синхронизация v2 (двусторонняя, курсор + версия)

Разрешённые типы сущностей: `note`, `journal`, `reminder`, `alarm`, `task`, `list`,
`setting`, `event`. Неизвестный тип — `422`.

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| POST | `/sync/push` | `{"device": "phone-1", "changes": [{"type", "id", "updated_at", "deleted": false, "base_version": 2, "payload": {...}}]}` | `{"cursor": 42, "applied": 1, "unchanged": 0, "stale": 0, "results": [{"type", "id", "status": "applied\|unchanged\|stale", "version": 3, "updated_at": "..."}]}` |
| GET | `/sync/pull` | `cursor=0`, `limit=200` (1..1000), `types=note,journal` | `{"cursor": 42, "has_more": false, "server_time": "...", "changes": [{"type", "id", "updated_at", "deleted", "version", "payload"}]}` |
| GET | `/sync/conflicts` | `limit=50` (1..1000) | `{"items": [{"id", "type", "entity_id", "incoming_updated_at", "stored_updated_at", "incoming_version", "stored_version", "resolution", "at"}], "total": N}` |
| GET | `/sync/status` | — | `{"notes", "journal", "last_sync", "server_time", "cursor", "entities": {"note": 3, ...}, "conflicts": N, "last_push", "last_pull"}` |

Правила разрешения конфликтов (last-write-wins с версией):
- `incoming.updated_at > stored.updated_at` — применить, `version = stored.version + 1`;
- `incoming.updated_at < stored.updated_at` — статус `stale`, хранимое значение не меняется,
  конфликт с `resolution = "kept_server"`;
- время совпадает и `payload`/`deleted` совпадают — `unchanged`, версия не меняется;
- время совпадает, но содержимое отличается — применить (клиент выигрывает), `version + 1`,
  конфликт `resolution = "same_time_client_wins"`;
- если `base_version` не совпал с текущей версией и клиент выигрывает по времени —
  применить, конфликт `resolution = "lww_over_base_version"`.

`deleted: true` — tombstone (`payload` может быть `null`), запись участвует в pull.
`cursor` — глобальная монотонная последовательность `seq`: pull отдаёт изменения с
`seq > cursor` строго по возрастанию `seq`; `cursor` в ответе — максимальный `seq`
выдачи (или текущий `seq` сервера, если изменений нет). Валидация: `type` из списка,
`id` непустой (≤ 200 символов), `updated_at` — ISO-8601, `payload` — объект или `null`
(≤ 64 КБ), `limit` 1..1000; иначе `422`.

Старый протокол `/sync/notes` сохранён без изменений.

## Сводки

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| GET | `/digest/morning` | `date=YYYY-MM-DD` (по умолчанию сегодня) | `{"kind": "morning", "date", "generated_at", "sections": {"weather", "calendar", "tasks", "finance", "health"}, "text": "..."}` |
| GET | `/digest/evening` | `date` | то же, `kind: "evening"` |
| GET | `/digest/week` | `date` | то же, `kind: "week"` (неделя пн–вс, содержащая дату) |

Состав секций:
- `weather` — последний отчёт `/weather/report` либо `null` (в `text` — «погода не обновлялась»);
- `calendar` — синхронизированные `event` на дату/неделю (пусто — «в календаре пусто»);
- `tasks` — синхронизированные `task`/`reminder`/`alarm` на дату/неделю (`source: "sync"`) и
  включённые серверные фоновые задачи, чей `next_run` попадает на дату/неделю (`source: "server"`);
- `finance` — `{"period": "yesterday"|"today"|"week", "summary": {...как /finance/summary}, "subscriptions": [...]}`
  (для morning дополнительно `"today": {...}`); подписки — активные, с ближайшим `next_charge`;
- `health` — для дня `{...как /health/summary}` с подмешанными показателями трекера
  (шаги — максимум за день, остальное — последнее значение); для недели —
  `{"from", "to", "steps_total", "steps_avg", "sleep_hours_avg", "weight_kg", "pulse_avg", "calories_total", "days": [...]}`.

## Сигналы об аномалиях

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| GET | `/anomalies` | `now` (ISO), `weeks=4` (1..52), `steps_threshold=6000`, `subscription_days=7` (0..365) | `{"generated_at": "...", "items": [{"kind", "severity": "info\|warning", "title", "detail", "data": {...}}]}` |

Сигналы: `spending_above_usual` (расходы текущей недели выше медианы за `weeks` недель
более чем на 30% и ≥ 1000 ₽; `data`: `current`, `median`, `mean`, `weeks`),
`low_activity` (шаги за сегодня ниже `steps_threshold`; из здоровья или трекера),
`subscription_renewal` (подписки со списанием в ближайшие `subscription_days` дней),
`weekly_summary` (только по воскресеньям: расходы, шаги, задачи за неделю).
Если данных нет — сигнал не выдаётся; пустой список — честное «сигналов нет».

## Трекер и погода

| Метод | Путь | Запрос | Ответ |
| --- | --- | --- | --- |
| POST | `/tracker/metrics` | `{"device", "kind": "steps\|sleep\|weight\|pulse\|calories", "value", "unit", "at", "source"}` | сохранённая запись `{"id", "device", "kind", "value", "unit", "at", "source", "created_at"}` |
| GET | `/tracker/metrics` | `kind`, `from`, `to`, `limit=100` (1..1000) | `{"items": [...], "total": N}` (свежие первыми) |
| GET | `/tracker/latest` | — | `{"items": [последняя запись по каждому виду], "latest": {"steps": 8421, ...}}` |
| POST | `/weather/report` | `{"temp_c", "feels_like_c", "condition", "wind_ms", "at"}` | сохранённый отчёт |
| GET | `/weather/latest` | — | последний отчёт с `"available": true` либо `{"available": false}` |

Трекер — только интерфейс приёма показателей для будущего носимого устройства:
само железо не делается. Погоду сервер не опрашивает: отчёты присылает клиент/интеграция.

## Веб-клиент

Статические файлы — `server/web/` (HTML + JS + CSS без фреймворков и внешних CDN).

| Метод | Путь | Назначение |
| --- | --- | --- |
| GET | `/web/login` | страница входа (без авторизации) |
| POST | `/web/login` | `token` (форма `application/x-www-form-urlencoded` или JSON `{"token"}`) → сессионная cookie `jarvis_session` (HttpOnly, SameSite=Lax); успех — `303` на `/web/`, неверный токен — `401` |
| GET | `/web/` | страница «Сводка» (день/неделя) |
| GET | `/web/finance`, `/web/health`, `/web/tasks` | страницы финансов, здоровья, задач |
| POST/GET | `/web/logout` | выход, сброс cookie → `/web/login` |
| GET | `/web/assets/{app.css,app.js}` | статика (без авторизации) |

Без сессии страницы `/web/*` отвечают `302` на `/web/login`. JSON для страниц
(принимают Bearer-токен или сессионную cookie):

| Метод | Путь | Ответ |
| --- | --- | --- |
| GET | `/api/v1/web/summary?period=day|week&date=` | `{"period", "kind", "date", "generated_at", "sections", "text"}` (day — вечерняя сводка на дату, week — недельная) |
| GET | `/api/v1/web/finance?period=week|month|today|yesterday&date=` | `{"period", "date", "summary", "total", "count", "by_category", "subscriptions": [...]}` |
| GET | `/api/v1/web/health?date=` | `{...как /health/summary, "tracker": [последние значения трекера]}` |
| GET | `/api/v1/web/tasks` | `{"items": [серверные задачи], "sync_items": [синхронизированные task/reminder/alarm], "total": N}` |

## Порт и запуск

Порт по умолчанию — 8150. Запуск одной командой:
`python -m jarvis_server` (значения из переменных окружения `JARVIS_HOST`,
`JARVIS_PORT`, `JARVIS_TOKEN`, `JARVIS_DB`).