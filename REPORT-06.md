# Отчёт блока 6 — этап 5: синхронизация, трекер, проактивность, умный дом

Проект: `R:\jarvis-agent`, ветка `master`. Блок 6 сделан: двусторонняя синхронизация на сервере и в приложении, веб-клиент и трекер-API, утренняя, вечерняя и недельная сводки, четыре сигнала аномалий, умный дом через Home Assistant, проактивные уведомления, финальная зачистка каталога, тесты, APK `0.6.0-block6` и документация. Шесть коммитов кода и документации после `7547c91` (последний коммит блока 5) и седьмой — этот отчёт.

## Итог

| Критерий приёмки | Состояние | Чем подтверждено |
| --- | --- | --- |
| Двусторонняя local-first синхронизация, не меньше трёх типов сущностей, `GET/POST /api/v1/sync/*` с версией и курсором, LWW с записью версии | да | `POST /api/v1/sync/push`, `GET /api/v1/sync/pull`, `GET /api/v1/sync/status`, `GET /api/v1/sync/conflicts`; типы `note, journal, reminder, alarm, task, list, setting, event` (клиент — первые шесть); LWW по `updated_at` с `base_version` и tombstone; тесты `test_sync_v2.py`, `SyncEngineTest`, `RoomSyncLocalPortTest`, `HttpSyncRemoteTest` |
| Веб-клиент и трекер-API | да | `/web/*` (`digest.html`, `finance.html`, `health.html`, `tasks.html`, `login.html`) и `GET /api/v1/web/summary\|finance\|health\|tasks`; `POST` и `GET /api/v1/tracker/metrics`, `GET /api/v1/tracker/latest`; тесты `test_web.py`, `test_tracker.py` |
| Утренняя, вечерняя и недельная сводки с реальным содержимым | да | `GET /api/v1/digest/morning\|evening\|week`, модуль `digest.py`, тесты `test_digest.py`; в приложении — `digest.morning`, `digest.evening`, `digest.week` |
| Не меньше четырёх сигналов аномалий | да | `spending_above_usual`, `low_activity`, `subscription_renewal`, `weekly_summary`; модуль `anomalies.py`, тесты `test_anomalies.py` |
| Честный отказ по автоответу Telegram | да | `proactive.telegram_autoreply` отвечает «Автоответ в Telegram не работает: Telegram не подключён (ADR-036)»; тест `Stage5ProactiveTrackerSyncTest` |
| Умный дом: интерфейс `SmartHomeHub`, адаптер Home Assistant, 12 фраз раздела 14, уровни, тесты на моке | да | модуль `tools-home` (`HomeAssistantHub`, `HomeTransport`, 11 инструментов `home.*`), 90 разных тестов на мок-транспорте; без настроек — «Умный дом не настроен» |
| Нераспознанных строк каталога не больше 5 | да | диагностика: 274 строки, не распознано 0, проблем со схемой аргументов 0, отсутствующих инструментов 0 |
| `pytest` зелёный, не меньше 400 тестов | да | `409 passed, 1 warning in 1066.00s` |
| `gradle.bat test` зелёный, не меньше 1650 разных тестов, 0 падений | да | `BUILD SUCCESSFUL`, 2059 разных тестов, 4118 прогонов, 91 набор, 0 падений |
| APK `0.6.0-block6`, versionCode 6 | да | `BUILD SUCCESSFUL`, 26 548 199 байт, SHA-256 `06649512646AF504859288858D9DDD397F3636630E40324C937DFFA099DCB613`, `versionCode='6'`, `versionName='0.6.0-block6'` |
| `docs/COMMANDS.md` — сводка этапа 5 и итоговая таблица по всем этапам | да | разделы «Каталог, этап 5», «Зачистка каталога (блок 6)», «Сводка» с таблицей по этапам 1–5 |
| `docs/ADR.md` — новые ADR | да | ADR-064…ADR-071 |
| `docs/SERVER-API.md`, `server/README.md`, `docs/BUILD.md` | да | контракт новых маршрутов, запуск веб-клиента, раздел «Блок 6» в `docs/BUILD.md` |
| `REPORT-06.md` с фактами, рабочее дерево чистое | да | этот файл; `git status --short` пуст |

Не проверено: телефон (Honor 200 Pro не подключался), реальный VPS, настоящий хаб Home Assistant, живой Overpass, LLM-шлюз с настоящим токеном. Подробно — в разделе «Что не проверено».

## Что сделано

### Сервер — `server/`

Синхронизация v2 (`sync.py`): приём и отдача изменений с курсором, версия записи (`base_version`), LWW по `updated_at`, tombstone `deleted: true`, журнал конфликтов, расширенный статус. Старый `POST /api/v1/sync/notes` не сломан. Валидация тела — 422.

Сводки (`digest.py`): утренняя, вечерняя и недельная — из погоды, календаря, задач, финансов и здоровья; пустая сводка не выдаётся как «всё хорошо», а отсутствует.

Сигналы (`anomalies.py`): расходы выше обычного (сравнение с медианой и средним за прошлые недели), мало двигался (шаги ниже порога), скорые списания по подпискам, итоги недели. Если данных нет — сигнал не выдаётся.

Трекер (`tracker.py`): приём и чтение показателей, последнее значение. Веб-клиент (`web.py`, `web_auth.py`, `server/web/`): вход по токену, страницы сводки, финансов, здоровья и задач, статические ассеты.

### Синхронизация в приложении

Модуль `sync`: `SyncEngine`, модели, порты, JSON, `HttpSyncRemote` и инструмент `sync.now`. Адаптер в `tools-local`: таблица `sync_meta` (первичный ключ `(type, localId)`, уникальный индекс по `remoteId`), миграция `MIGRATION_2_3`, идентификатор новой записи `<deviceId>:<type>:<localId>`.

Фоновая работа — WorkManager (`androidx.work:work-runtime-ktx` 2.10.0): уникальная периодическая работа `jarvis-sync-periodic`, интервал из настроек (15–360 минут, по умолчанию 30), `UPDATE` только при смене интервала, иначе `KEEP`; отключение — `cancel`. Повтор только при `Timeout`, `Network` и `Http >= 500`.

### Умный дом

Интерфейс `SmartHomeHub` и адаптер Home Assistant (REST, сущности `light.*`, `climate.*`, `cover.*`, `lock.*`, `switch.*`, `media_player.*`, `sensor.*`). 11 инструментов: свет, климат, шторы, замок, гараж, сценарий, сигнализация, камера, музыка, чайник, потребление. Уровни: свет, климат, шторы, музыка, камера — 1; потребление — 0; замок, гараж, сигнализация, чайник — 3; сценарий — 3, если в доме есть замки или сигнализация либо состав неизвестен.

### Проактивность

`ProactivePlanner` (чистая функция: окна утра, вечера, недели и сигналов, тихие часы) и `ProactiveRunner`, который берёт текст из тех же инструментов, что и голос: `digest.morning`, `digest.evening`, `digest.week`, `anomalies.list`. Пустая сводка и отсутствие сигналов уведомлением не считаются. «Давно не звонил маме» отвечает по запросу, уведомлением не показывается. Периодичность `ProactiveWorker` — 60 минут, `KEEP`.

### Зачистка каталога

18 строк этапов 2–4, которые не распознавались: 11 теперь выполняются инструментом (`system.reboot`, `system.kill_background`, `usage.app_time`, `media.play_search`, `camera.record`, `route.place`, `places.nearby`), 6 разбираются в инструмент с честным отказом (`media.identify`, `media.playlist_add`, `traffic.show`, `photos.search_content`, `learning.train`, `learning.dictionary`), одна уточняет место. Нераспознанных строк в каталоге не осталось.

### Приложение

`AppSyncState` (настройки синхронизации, курсор, `deviceId`), `AppHome` (адрес и токен Home Assistant), `Stage5.kt` (21 инструмент этапа 5), `Cleanup.kt` (13 инструментов зачистки), `SyncWork.kt`, `Proactive.kt`, `ProactiveWorker.kt`, разрешение `READ_MEDIA_AUDIO`.

## Чем проверено

Сервер:

```bat
cd /d R:\jarvis-agent\server
.venv\Scripts\python.exe -m pytest -v --tb=short
```

Вывод: `409 passed, 1 warning in 1066.00s`, код возврата 0.

Android:

```bat
set JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot
set ANDROID_HOME=R:\Android\sdk
cd /d R:\jarvis-agent
R:\Android\gradle\current\bin\gradle.bat test
```

Вывод: `BUILD SUCCESSFUL`, `TESTS_TOTAL runs=4118 failures=0 distinct=2059`, `EXIT=0`. Разбивка по модулям — в `docs/BUILD.md`.

APK:

```bat
R:\Android\gradle\current\bin\gradle.bat :app:assembleDebug
```

Вывод: `BUILD SUCCESSFUL`; `aapt2 dump badging` показал `package: name='net.jarvis.agent' versionCode='6' versionName='0.6.0-block6'`, `minSdkVersion:'30'`, `targetSdkVersion:'35'`; размер 26 548 199 байт, SHA-256 `06649512646AF504859288858D9DDD397F3636630E40324C937DFFA099DCB613`.

Каталог: временный диагностический тест (в репозиторий не попал, удалён после выгрузки) прогнал все строки `docs/spec-commands.md` через разбор, реестр и схему аргументов. Вывод: `ROWS=274`, `UNRECOGNIZED 0`, `ARG PROBLEMS 0`, `MISSING TOOL 0`, реестр `size=208 announced=205 notAnnounced=3`. По этапам: 105/54/42/51/22 строки, в команду 85/44/36/49/22, уточнений 17/8/6/2/0.

## Что не проверено

Телефон не подключался: на устройстве не проверены фоновая синхронизация (WorkManager, `SyncWorker`), проактивные уведомления (`ProactiveWorker`, канал `jarvis-proactive`), веб-клиент в браузере телефона, адаптер Home Assistant с настоящим хабом, `ShizukuSystemPower`, `AndroidUsageStats`, `AndroidMusicLibrary`, запись видео камерой и `OverpassPlaces`. Уровни, подтверждения и состав реестра проверены на JVM.

Сервер запускался только на Windows-сервере сборки (порт 8150). На VPS не разворачивался, TLS-прокси не настраивался. LLM-шлюз с настоящим токеном не вызывался: проверены двойники клиента и разбор ответов.

Установка на Honor 200 Pro:

```bat
R:\Android\sdk\platform-tools\adb.exe install -r R:\jarvis-agent\app\build\outputs\apk\debug\app-debug.apk
R:\Android\sdk\platform-tools\adb.exe logcat -v brief | findstr /C:"Jarvis."
```

## Открытые вопросы и риски

- Фоновые ограничения оболочки Honor могут задерживать периодическую работу WorkManager; на устройстве не проверено.
- Перезагрузка телефона и закрытие фоновых приложений требуют Shizuku; без доступа инструмент отвечает отказом и ничего не делает.
- `places.nearby` работает только с сетью (Overpass); остальные инструменты зачистки работают офлайн.
- Перенос встречи из-за пробок и автоответ в Telegram не реализованы: отвечают честным отказом (ADR-069).
- `tracker.report` не имеет голосовой команды: его вызывает только фоновый исполнитель.
- Клиент синхронизирует шесть типов сущностей из восьми: `setting` и `event` есть только на сервере.
- Адрес и токен Home Assistant вводятся вручную, автообнаружения хаба нет.

## Коммиты блока 6

| Коммит | Сообщение |
| --- | --- |
| `2fdc36e` | Добавить на сервере синхронизацию v2, сводки, сигналы, трекер и веб-клиент |
| `579564e` | Подключить модули синхронизации и умного дома |
| `4155e15` | Добавить инструменты этапа 5 и зачистки каталога |
| `af74d33` | Научить разбор понимать команды этапа 5 и строки зачистки |
| `1170b9d` | Подключить в приложении синхронизацию, проактивность, умный дом и зачистку |
| `c2211e5` | Обновить документацию блока 6 |
| — | этот отчёт |