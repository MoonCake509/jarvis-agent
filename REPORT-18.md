# Отчёт блока 18 — закрыть отложенные пробелы (1.1.0)

Дата: 1 января 2027. Репозиторий `jarvis-agent`, ветка master, база `814beef` (1.0.8, versionCode 15). Выпуск: 1.1.0 (versionCode 16), тег `v1.1.0`.

## 1. Что было и что требовалось

Бриф 18 требовал закрыть семь отложенных пунктов в порядке приоритета 1 → 4 → 5 → 2 → 3 → 6 → 7:

1. **Роль ассистента и плитка быстрых настроек.** В 1.0.8 голос запускался только из приложения и с виджета «Джарвис — микрофон» (ADR-074, ADR-083). Требовалось: intent-filter `android.intent.action.ASSIST`, запрос роли из настроек, `TileService`, проверка на Android 13.
2. **TinyASR (офлайн-распознавание).** Распознавание было только системным (ADR-017). Требовалось: Rust/NDK/JNI-мост, модели по `models.json` (не в APK), выбор движка, проверка инициализации на эмуляторе x86_64, честный отказ.
3. **TDLib.** Модуль `telegram` отвечал «Telegram не подключён» (ADR-036, ADR-039). Требовалось: AAR `io.github.tdlib-android:core:0.1.7`, экран входа (номер → код → 2FA), `api_id`/`api_hash` в настройках, реальные `telegram.*`, отзыв сеанса.
4. **Шифрование локальной БД и экспорта.** Room без шифрования, экспорт — открытый ZIP. Требовалось: SQLCipher + AndroidKeyStore, миграция, экспорт AES-256-GCM, тесты.
5. **R8.** `minifyRelease` был выключен, keep-правил не было (ADR-072). Требовалось: включить по умолчанию, написать keep-правила, собрать релиз и проверить на эмуляторе.
6. **Health Connect.** Зависимости не было. Требовалось: `androidx.health.connect:connect-client`, разрешения, инструменты чтения, честный отказ.
7. **Прочее.** `deploy/` для VPS без заявлений о проверке (daemon не запущен) и запись, что десктоп-клиент не делаем.

## 2. Решение (ADR-093…099)

- **ADR-093 (п. 1).** К `net.jarvis.agent.widget.VoiceCaptureActivity` добавлен intent-filter `android.intent.action.ASSIST` с категорией `DEFAULT`, активность стала `exported="true"` (иначе система не откроет её по долгому нажатию кнопки питания); отдельная `AssistActivity` не заводилась — один путь захвата. Роль — `assistant/AssistantRole.kt` (`RoleManager`: `isRoleAvailable`, `isRoleHeld`, `createRequestRoleIntent("android.app.role.ASSISTANT")`, чтение `Settings.Secure "assistant"`); на устройствах без роли — честный текст `AssistantRoleText.UNAVAILABLE`. Плитка — `widget/JarvisTileService.kt` (`BIND_QUICK_SETTINGS_TILE`, `QS_TILE`): `onClick()` запускает тот же `MicWidgetIntents.captureIntent` (на Android 14+ через `startActivityAndCollapse(PendingIntent)`), состояние — чистая функция `JarvisTileState` (`LISTENING → STATE_ACTIVE`, `IDLE`/`ERROR → STATE_INACTIVE`). В настройках — секция «Ассистент и плитка» со статусом и кнопкой «Назначить ассистентом». Один старый контракт-тест обновлён под намеренное изменение: `MicWidgetContractTest` ждал `exported="false"`.
- **ADR-094 (п. 4).** База открывается через SQLCipher (`SupportOpenHelperFactory`), ключ 32 байта лежит в AndroidKeyStore (алиас `jarvis-db-key`, AES/GCM) — `EncryptedDatabaseOpener.open()` выбирает план чистой функцией `DbFilePlan.plan`: файла нет → `CREATE_ENCRYPTED`, первые 16 байт совпадают с `SQLite format 3\0` → `MIGRATE_PLAINTEXT`, иначе → `OPEN_ENCRYPTED`. Миграция: `PRAGMA wal_checkpoint(FULL)` → копия `.plain` → новая зашифрованная `.new` → `ATTACH … KEY ''` + `sqlcipher_export` → проверка заголовка и `PRAGMA integrity_check` → подмена с сохранением `.bak`; при неудаче прежняя база возвращается, приложение открывает её незашифрованной и сообщает причину (`DatabaseSecurity.Plaintext`). Экспорт — только зашифрованный контейнер `.jrvx` («JRVX» + версия 2 + 12-байтный nonce + шифротекст с тегом 128 бит, AES-256-GCM); `EncryptingExportSink` не пишет открытый ZIP, если шифрование не удалось; старые ZIP по сигнатуре `PK` не читаются. В настройках — статус шифрования базы и экспорта.
- **ADR-095 (п. 5).** `minifyRelease` по умолчанию `true` (отключается только явным `-Pjarvis.minify=false`), вместе со сжатием ресурсов; `app/proguard-rules.pro` — keep для `TinyAsrNative` (регистрация в `JNI_OnLoad` по именам), `org.drinkless.tdlib.**`, `net.zetetic.database.**`, Room, `androidx.health.connect.client.**`, `-keepattributes SourceFile,LineNumberTable`. ABI: `abiFilters += listOf("arm64-v8a", "x86_64")` — 32-битные из APK убраны. Размер вырос с 21 625 378 байт (1.0.8) до 67 892 430 байт: основная причина — нативный код TDLib (около 20,9 МБ на `arm64-v8a` и 25,1 МБ на `x86_64`), оценка брифа «+1–2 МБ на ABI» относится только к TinyASR и к TDLib неприменима. Отладочная сборка не минифицируется, тесты от минификации не зависят.
- **ADR-096 (п. 2).** Модуль `voice`: нативная библиотека `libjarvis_asr.so` (prebuilt `libtinyasr.a` под `arm64-v8a` и `x86_64`, подключение через CMake/NDK, сценарий пересборки `scripts/build-tinyasr.ps1`), JNI-мост `TinyAsrNative`, обёртки `TinyAsrEngine`/`TinyAsrSession`, разбор событий `TinyAsrEvents`, распознаватель `TinyAsrRecognizer` с `MicrophoneAudio` — всё за существующим интерфейсом `SpeechToText`. Модели в APK не кладутся: `TinyAsrModelStore` читает `models.json` с HuggingFace, выбирает запись с максимальной `version` ≤ версии библиотеки, скачивает `.gz` с распаковкой в `filesDir/tinyasr` и рядом пишет `models.properties`. Выбор движка — в настройках («Системное распознавание» / «TinyASR: офлайн, без сети»), кнопка «Скачать модель» и прогресс текстом; без библиотеки или модели — `UnavailableSpeechToText` с причиной. Самопроверка `jarvis_tinyasr` работает только в debug-сборке (`BuildConfig.DEBUG`).
- **ADR-097 (п. 3).** Зависимость `api(libs.tdlib.core)` в модуле `telegram`, клиент — `org.drinkless.tdlib.Client`. Сеанс — `TdLibSession` (база в `filesDir/tdlib`, файлы в `filesDir/tdlib-files`), шаги `TelegramAuthStep` (`NONE`, `PHONE`, `CODE`, `PASSWORD`, `READY`, `CLOSED`, `LOGGING_OUT`), `submit(value)` отправляет то, что ждёт текущий шаг, `revoke()` — `logOut`. `api_id`/`api_hash` — только в настройках телефона (в APK их нет), `TelegramKeys` проверяет формат; без валидных ключей сеанс не создаётся. Экран «Telegram: вход»: поля ключей с кнопкой «Сохранить ключи», поле шага с кнопкой «Отправить», кнопка «Отозвать сеанс» после входа. Инструменты `telegram.*` регистрируются один раз через `TelegramClientRouter`; пока сеанса нет — честное «Telegram не подключён». Прокси и обходы блокировок не добавлялись.
- **ADR-098 (п. 6).** Модуль `:health` с `api(libs.androidx.health.connect.client)` версии `1.1.0-beta01` — последняя совместимая с проектом (стабильная `1.1.0` требует AGP ≥ 8.9.1 и `compileSdk` ≥ 36, в проекте AGP 8.7.3 и `compileSdk` 35; обновление ради стабильной версии не делалось). Источник — `HealthConnectSource` за интерфейсом `HealthSource` (статусы `READY`, `NO_PERMISSIONS`, `UPDATE_REQUIRED`, `NOT_INSTALLED`), чтение через `readRecords`; имена разрешений берутся через `HealthPermission.getReadPermission(Record::class)` (строковые константы `READ_*` в этой версии внутренние). Инструменты `health.steps_today`, `health.calories_today`, `health.sleep_last`, `health.heart_rate_today` — уровень 0, офлайн; отказ источника — честный ответ. В настройках — секция «Health Connect» со статусом и кнопкой «Разрешить Health Connect». Ограничение: голосовые правила NLU («Сколько шагов», «Как я спал», «Какой пульс») по-прежнему ведут в серверные `health.steps`/`health.sleep`/`health.pulse`; новые инструменты телефона доступны в реестре и в каталоге инструментов модели.
- **ADR-099 (п. 7).** Каталог `deploy/`: `Dockerfile` (python:3.12-slim, зависимости из `server/requirements.txt`, `JARVIS_HOST=0.0.0.0`, `JARVIS_PORT=8150`, `JARVIS_DB=/data/jarvis.db`), `docker-compose.yml` (сервисы `jarvis` и `caddy`, тома, секреты из `deploy/.env`), `Caddyfile` (TLS Let's Encrypt, `reverse_proxy jarvis:8150`, HSTS), `jarvis-server.service` (вариант без Docker), `.env.example`, `.gitignore`, `README.md`. Десктоп-клиент не делаем: для компьютера есть веб-клиент `/web/*`.

## 3. Краевые случаи и выбор

| Случай | Решение |
| --- | --- |
| Роль ассистента недоступна на устройстве | `AssistantRole.available()` возвращает `false`, настройки показывают честный текст «На этом устройстве роль ассистента недоступна: выбери «Ассистент» в настройках системы вручную.» |
| Активность захвата экспортирована ради ASSIST | Старый контракт-тест `MicWidgetContractTest` обновлён (ожидал `exported="false"`) — изменение намеренное, зафиксировано в ADR-093 и коммите `e9d8806` |
| Плитка на Android 14+ | `startActivityAndCollapse(PendingIntent)` вместо `Intent` (требование платформы) |
| База: файла нет / plaintext / зашифрована | `DbFilePlan`: `CREATE_ENCRYPTED` / `MIGRATE_PLAINTEXT` / `OPEN_ENCRYPTED` — решение по первым 16 байтам файла |
| Миграция не удалась | Прежняя база возвращается на место, приложение открывает её незашифрованной и сообщает причину; тихой потери данных нет |
| Экспорт без шифра | `EncryptingExportSink` не пишет открытый ZIP; старые незашифрованные ZIP не читаются |
| Модель TinyASR новее библиотеки | Файл с `version` выше `tinyasr_version()` не используется — после отката библиотеки старая модель не загрузится |
| Нет библиотеки или модели | `UnavailableSpeechToText` с причиной, работает системное распознавание; в настройках честный статус |
| `models.properties` без переводов строк | Найдено на эмуляторе при ручной заливке модели: `Properties.load` видит одно свойство, `readyFiles()` возвращает `null`, самопроверка пишет «модель не скачана». В приложении файл пишет `Properties.store`; исправлено перезаписью файла с LF — самопроверка прошла |
| Ключи Telegram невалидны или их нет | Сеанс TDLib не создаётся, `files/tdlib` не появляется, инструменты отвечают «Telegram не подключён» |
| Health Connect не установлен / не обновлён / без разрешений | Честный отказ (`not_available` / `not_permitted`), запрос разрешений не отправляется, в лог пишется причина |
| Health Connect 1.1.0 несовместим с проектом | Взята `1.1.0-beta01` (minCompileSdk 35, minAndroidGradlePluginVersion 8.6.0) вместо обновления AGP и `compileSdk` |
| R8 и нативный код | Keep-правила для `TinyAsrNative`, `org.drinkless.tdlib.**`, `net.zetetic.database.**`; в релизе библиотека TinyASR загружается (проверено на эмуляторе) |
| Docker daemon не запущен | Только файлы и инструкция; `deploy/README.md` прямо говорит, что это не отчёт о проверке |

## 4. Тесты (JVM, без устройства)

13 новых наборов блока — 70 тестов (140 прогонов в debug- и release-вариантах):

- `AssistantTileContractTest` (5) — intent-filter ASSIST и категория DEFAULT, служба плитки с `BIND_QUICK_SETTINGS_TILE` и `QS_TILE`, плитка запускает тот же захват, `JarvisTileState` по состояниям, тексты `AssistantRoleText`;
- `DbCryptoTest` (4) — заголовок plaintext распознаётся, план по состоянию файла, обёртка ключа round-trip, чужой ключ и подмена обёртки отклоняются;
- `ExportEnvelopeTest` (6) — контейнер round-trip, два экспорта одного содержимого различаются, подмена/обрезка/чужой ключ/старый ZIP отклоняются, `EncryptingExportSink` пишет `.jrvx`;
- `SpeechEngineTest` (3), `TinyAsrEventsTest` (5), `TinyAsrModelsTest` (7) — выбор движка, разбор событий, разбор `models.json` и правило версий;
- `TdLibRequestsTest` (8), `TdLibTelegramClientTest` (8), `TelegramAuthTest` (4), `TelegramClientRouterTest` (3), `TelegramKeysTest` (6) — запросы TDLib, шаги авторизации, маршрутизация клиента, формат ключей;
- `HealthSummaryTest` (5), `HealthToolsTest` (6) — сводка и честные отказы инструментов здоровья.

Изменён `MicWidgetContractTest` (7 тестов) под экспортированную активность захвата. Прежние наборы не ломались; полный прогон — в §7.

## 5. Проверка на эмуляторе

Эмулятор `emulator-5554` (Android 13, SDK 33, 1080×2400). Проверялись debug-сборка 1.1.0 и релизный APK `releases/jarvis-1.1.0.apk`. Навигация по UI — `uiautomator dump` + `input tap`; состояние — `dumpsys role`, `dumpsys package`, `dumpsys window`, `logcat -b crash`.

| Сценарий | Что сделано | Результат |
| --- | --- | --- |
| Debug-сборка 1.1.0 | `adb install -r app-debug.apk`, `am start -n net.jarvis.agent/.MainActivity` | `Displayed net.jarvis.agent/.MainActivity`, FATAL-исключений нет; главный экран: «Ничего не запланировано», «Заряд 100%, заряжается», «Удерживай и говори» |
| Роль ассистента | `cmd role add-role-holder android.app.role.ASSISTANT net.jarvis.agent`; `dumpsys role`; настройки приложения | `name=android.app.role.ASSISTANT`, `holders=net.jarvis.agent`; в настройках «Джарвис назначен ассистентом: долгое нажатие кнопки питания открывает голосовой ввод»; `settings get secure assistant` до переустановки — `net.jarvis.agent/.widget.VoiceCaptureActivity` |
| Системный вызов ассистента | `am start -a android.intent.action.ASSIST` | Открылся системный выбор (`ResolverActivity`) со списком, в котором есть `net.jarvis.agent/.widget.VoiceCaptureActivity`; `dumpsys package` подтверждает фильтр `android.intent.action.ASSIST` на активности захвата и `QS_TILE` на `JarvisTileService` |
| TinyASR: библиотека и модель | Модель `en-ru-uk.tzf` (38 257 705 байт) и `silero_vad.onnx` (2 204 103 байта) скачаны на сервере и положены в `files/tinyasr`; самопроверка `--es jarvis_tinyasr 1` | `Jarvis.tinyasr: версия 10, языки: en,ru,uk, порция 320 мс, тишина: событий 1`; в настройках «TinyASR подключён (версия 10). Модель на месте: en-ru-uk.tzf, 36 МиБ.» |
| TinyASR: файл метаданных | Первый запуск самопроверки показал «модель не скачана»: `models.properties` был записан одной строкой через пробелы | Файл перезаписан с переводами строк (LF), самопроверка прошла — причина найдена и устранена |
| Экран «Telegram: вход» | Настройки → «Telegram: вход» (тап по кнопке) | Открылся экран: «Укажи api_id и api_hash: их выдаёт my.telegram.org.», поля `api_id` и `api_hash`, кнопка «Сохранить ключи», «Назад»; падений нет; `files/tdlib` не создаётся, инструменты отвечают «Telegram не подключён» |
| Шифрование базы (debug) | `run-as … toybox od -An -tx1 -N 16 databases/jarvis.db`; настройки | Первые 16 байт `b1 b6 bf 3c 9b 22 42 4b 73 38 29 aa eb 05 56 3d` — не `SQLite format 3`; в настройках «База данных зашифрована (SQLCipher, ключ в AndroidKeyStore)» и «Экспорт данных тоже шифруется (AES-256-GCM, файл .jrvx)» |
| Health Connect | Настройки → секция «Health Connect» | «Health Connect нужно обновить: без обновления данные не читаются.» — честный статус, падений нет (Health Connect на эмуляторе не установлен) |
| Release APK (R8) | `adb uninstall net.jarvis.agent`, `adb install releases/jarvis-1.1.0.apk`, запуск | Установлен: `versionCode=16`, `versionName=1.1.0`; главный экран и настройки работают; «TinyASR подключён (версия 10). Модель для ru не скачана» — нативная библиотека пережила R8; `dumpsys role` → `holders=net.jarvis.agent`; `logcat -b crash` пуст |
| Release APK: шифрование базы | `adb root`, `toybox od -An -tx1 -N 16 /data/data/net.jarvis.agent/databases/jarvis.db` | Первые 16 байт `0a 4a 06 5e 67 1a 05 98 71 fd 11 ff c6 4d a4 e1` — не `SQLite format 3`, база зашифрована и в релизе |
| Release APK: самопроверка TinyASR | `am start … --es jarvis_tinyasr 1` | Строки `Jarvis.tinyasr` нет — отладочный вход в релизе отключён (`BuildConfig.DEBUG`), как и задумано |
| Плитка Quick Settings | Не добавлялась в шторку | Плитка объявлена в манифесте и покрыта тестами; добавление в шторку — через UI на телефоне владельца |

## 6. Что не проверялось и почему

- **Живой голос с микрофона** на эмуляторе не проверялся (ввода речи нет): проверены загрузка библиотеки, модели, сессия и секунда тишины; живое распознавание — на телефоне владельца.
- **Скачивание модели из приложения** на эмуляторе не проверялось (в эмуляторе нет DNS): модель и VAD скачаны на сервере сборки и залиты вручную; разбор `models.json`, правило версий и чтение `models.properties` покрыты тестами.
- **Вход в Telegram по реальному номеру** не выполнялся: нужны `api_id`/`api_hash` и номер владельца. Реальные вызовы `telegram.*` не проверялись — только JVM-тесты на моках (`TdLibRequestsTest`, `TdLibTelegramClientTest`, `TelegramAuthTest`, `TelegramClientRouterTest`, `TelegramKeysTest`).
- **Health Connect**: на эмуляторе приложение не установлено, реальное чтение шагов, калорий, сна и пульса не подтверждено.
- **Миграция незашифрованной базы** на устройстве не выполнялась: на эмуляторе база уже была зашифрована до обновления; миграция покрыта тестами `DbCryptoTest`.
- **Плитка Quick Settings** в шторку не добавлялась (это делается через UI шторки).
- **`docker build` и `docker compose up`** не выполнялись: на сервере сборки Docker CLI есть, но daemon не запущен.
- **Телефон владельца (Honor 200 Pro, Android 14/15)** не подключался: все проверки — на эмуляторе Android 13.
- **Полный серверный pytest** не прогонялся: серверный код в блоке не менялся, добавлялся только `deploy/`.

## 7. Тесты, сборка и релиз 1.1.0

| Проверка | Результат |
| --- | --- |
| `gradle.bat test --rerun-tasks` | BUILD SUCCESSFUL за 3 мин 29 с, 536 задач; 4696 прогонов, 246 XML-файлов (123 набора), 0 падений, 0 ошибок, 0 пропусков |
| Сравнение с 1.0.8 | было 4556 прогонов / 220 XML / 110 наборов → стало 4696 / 246 / 123: +140 прогонов, +26 XML-файлов, +13 наборов блока |
| `:app:assembleRelease --console=plain` | BUILD SUCCESSFUL за 3 мин 50 с, 502 задачи (301 выполнена): `minifyReleaseWithR8`, `shrinkReleaseRes`, `packageRelease`; `mapping.txt` 36 629 784 байта; подпись из `keystore.properties` |
| APK | `releases/jarvis-1.1.0.apk`, 67 892 430 байт, SHA-256 `026272BF2AD5D3F1894BC5F2CBB621025D36ACEE72C768FBA1BCF1BC7395CE25`; `releases/jarvis-1.1.0.sha256` — 83 байта, формат sha256sum (верхний регистр, два пробела, имя, LF), без BOM; хеш файла совпал с пересчитанным перед коммитом |
| `aapt2 dump badging` | `net.jarvis.agent`, versionCode 16, versionName 1.1.0, minSdk 30, targetSdk 35, launchable-activity `net.jarvis.agent.MainActivity` |
| `apksigner verify --print-certs` | код 0, DN `CN=Jarvis Release, OU=Owner, O=Jarvis, C=RU`; SHA-256 сертификата `c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae` — тот же ключ, что у 1.0.0–1.0.8 |
| ADR | ADR-093…099 — 7 решений блока 18 (`docs/ADR.md`) |
| Документация | `docs/CHANGELOG.md` (раздел 1.1.0), `docs/USER-GUIDE.md` (версия 1.1.0, ассистент и плитка, распознавание, экспорт `.jrvx`, Telegram, Health Connect, раздел «Что нового в 1.1.0»), `docs/SECURITY.md` (шифрование базы и экспорта, тексты Telegram, отзыв сеанса, известные ограничения), `releases/RELEASE-NOTES.md` (раздел «# Джарвис 1.1.0» в начале файла) |
| Коммиты блока | `1c54ad1`, `c6379b8`, `62c5986`, `88b42eb`, `24c6011`, `813b9af`, `85ab906`, `11156b2`, `8f7be00`, `e9d8806`, `7f94ba8`, `bc1137f`, `d663c38` и коммит с этим отчётом — в §8 |
| Секреты и окончания строк | токенов, ключей и путей сервера в репозитории нет; правленые файлы — LF, без BOM |

## 8. Коммиты, тег и GitHub

| Хэш | Сообщение |
| --- | --- |
| `1c54ad1` | Зашифровать локальную базу и экспорт: SQLCipher, ключ в AndroidKeyStore, AES-256-GCM |
| `c6379b8` | Добавить роль ассистента, плитку быстрого запуска и статус шифрования в настройках |
| `62c5986` | Подключить офлайн-распознавание TinyASR: JNI-мост, модели и выбор движка |
| `88b42eb` | Дать выбрать движок распознавания и скачать модель TinyASR из настроек |
| `24c6011` | Подключить TDLib: вход по номеру, коду и паролю, реальные инструменты telegram.* |
| `813b9af` | Включить R8 в релизной сборке и оставить только 64-битные ABI |
| `85ab906` | Подключить Health Connect: инструменты здоровья, статус в настройках и запрос разрешений |
| `11156b2` | Подготовить deploy для VPS: Docker Compose, systemd-юнит и Caddy с TLS |
| `8f7be00` | Поднять версию до 1.1.0 (versionCode 16) |
| `e9d8806` | Обновить контракт виджета: активность захвата экспортирована ради роли ассистента |
| `7f94ba8` | Обновить документацию под 1.1.0: ADR 093–099, CHANGELOG, USER-GUIDE и SECURITY |
| `bc1137f` | Уточнить ADR-093…098 по результатам проверок на эмуляторе |
| `d663c38` | Собрать релиз 1.1.0: APK, sha256 и заметки к выпуску |
| — | Добавить отчёт блока 18 (этот файл) |

База — `814beef` (1.0.8, versionCode 15). Тег `v1.1.0` — аннотированный, на коммите с этим отчётом. Пуш — `git push master:main --tags`. Токен GitHub на сервере сборки по-прежнему недействителен (401 Bad credentials), поэтому с сервера пуш не выполнялся: на сервере собран `git bundle` новых объектов (`814beef..master`), bundle перенесён на машину владельца, оттуда через Git Credential Manager (учётная запись `MoonCake509`, право push) объекты отправлены в `MoonCake509/jarvis-agent`.

Репозиторий `MoonCake509/jarvis-agent` публичный. До пуша `main` был на `814beef`, теги `v1.0.0`–`v1.0.8`.
