# Отчёт блока 21 — 1.1.3: «отмени последнее» через гейт, личный текст журнала, инициатор голосового захвата, SMTP без открытого текста, cookie за прокси, доверенные прокси, SHA-256 модели, api_hash в Keystore, androidTest в CI, TinyASR в кнопочном режиме и миграция старых будильников

Дата: 2 января 2027. Репозиторий `jarvis-agent`, база `main` = `32a8481` (тег `v1.1.2`). Выпуск: 1.1.3 (versionCode 19), тег `v1.1.3`, релизный коммит `81e789c`.

## 1. Что было и что требовалось

Внешний аудит 1.1.2 подтвердил закрытие групп дефектов блока 20, но нашёл одиннадцать пунктов, не тронутых со времён 1.1.0.

1. **B1. «Отмени последнее» шло мимо гейта.** `Agent.undoLast` вызывал `tool.execute(entry.inverse.args, …)` сразу: ни уровня, ни подтверждения, ни проверки заблокированного экрана и офлайна. Бриф перечислял обратные действия как уровень 3 (удаление заметки, задачи, будильника, контакта, отмена встречи, удаление из списка, отмена напоминания и таймера); в коде `list.remove`, `reminder.cancel` и `timer.cancel` имеют уровень 1 — уровень берётся из инструмента, расхождение зафиксировано в ADR-115. Два теста закрепляли обход как норму.
2. **H1. Личный текст уходил в журнал, на сервер, в logcat и в память LLM.** `JournalEntry` хранил фразу, разбор и результат; журнал синхронизировался как сущность JOURNAL и подмешивался в заметки и факты памяти агента; `LogcatSink` печатал текст ответа и текст правки.
3. **H2. `VoiceCaptureActivity` экспортирована и не проверяла инициатора.** Любое приложение могло открыть микрофон.
4. **H3. SMTP: при отказе `starttls()` письмо уходило открытым текстом** (`except smtplib.SMTPException: pass`).
5. **M1. Cookie без `Secure` за TLS-терминацией Caddy** — uvicorn запускался без `proxy_headers`.
6. **M2. Доверенной считалась вся сеть Docker** (`172.16.0.0/12`): любой контейнер на мосту мог подставить `X-Forwarded-For`.
7. **M3. SHA-256 модели TinyASR не проверялся** — подменённый файл запускался.
8. **M4. `api_hash` Telegram лежал в `SharedPreferences`.**
9. **M5. `REQUIREMENTS-TRACE` не обновлён под 1.1.2/1.1.3.**
10. **M6. androidTest не собирались и не запускались в CI.**
11. **M7. TinyASR обрывал фразу по тишине и в кнопочном режиме; старые ежедневные будильники после 1.1.2 стали бы разовыми без миграции.**

Низкие пункты: размер `UndoStack`, валидация `X-Forwarded-For` как IP, замок на счётчиках входа, порог RMS в константу, разбор 48 предупреждений lint.

Требовалось: `gradle test --rerun-tasks` зелёный (включая сборку androidTest), `:app:lint` без ошибок, полностью зелёный серверный `pytest`, проверки на эмуляторе (undo с подтверждением, чужой вызов захвата без микрофона, старый ежедневный будильник после миграции, TinyASR в кнопочном режиме без обрыва), документы (ADR по B1/H1/H2/M1/M2/M3/M4/M7, CHANGELOG, USER-GUIDE, SECURITY, REQUIREMENTS-TRACE), `REPORT-21.md`, релиз 1.1.3 с той же подписью, тег `v1.1.3`, пуш, ассет в GitHub Releases с проверкой `browser_download_url` и sha256, зелёный CI.

## 2. Решение (ADR-115…ADR-127)

- **ADR-115 — «Отмени последнее» идёт через гейт.** `undoLast` собирает намерение из обратного действия и проводит его через `gate.decide()` с уровнем `max(уровень обратного инструмента, entry.level)`: уровень 1 выполняется сразу, уровни 2 и 3 спрашивают подтверждение, на заблокированном экране и без сети — отказ по правилам гейта. Запись стека снимается только при попытке выполнения: отказ гейта, «нет» и тишина её не тратят.
- **ADR-116 — личный текст журнала не уходит наружу.** На сервер уходят только метаданные: время, идентификатор фразы, инструмент, уровень, решение, уверенность и факт выполнения. Фраза, разбор с аргументами и текст результата остаются на устройстве. В память агента журнал не подмешивается вовсе (`AppAgentMemory` отдаёт только места и геозоны). Записи, отправленные прежней версией с текстом, помечаются к повторной отправке без текста. `LogcatSink` не пишет текст ответа, текст правки и текст исключения — только класс исключения.
- **ADR-117 — инициатор голосового захвата.** `VoiceCaptureActivity` остаётся экспортированной (нужна роли ассистента), но защищена двумя слоями: signature-permission в манифесте (чужое приложение без нашей подписи не запустит её вовсе) и предикат `VoiceCaptureGate.allow(action, callingPackage, ownPackage, roleHeld)` в `onCreate` до старта записи — свой пакет, виджет и плитка со своим действием проходят, системный `ACTION_ASSIST` — только при удержанной роли, чужой пакет и неизвестный инициатор получают немедленный `finish()` без микрофона и без звука. Личность инициатора даёт фреймворк (`callingPackage`, с API 35 — `launchedFromUid`); когда он её не раскрывает, активность передаёт `UNDISCLOSED_CALLER`.
- **ADR-118 — SMTP fail-closed.** При `JARVIS_SMTP_SSL=false` письмо не отправляется, если `STARTTLS` не удался; в лог уходит только класс исключения и адрес сервера. Открытая отправка — только при явном `JARVIS_SMTP_ALLOW_CLEARTEXT=true`.
- **ADR-119 — cookie `Secure` за TLS-терминацией прокси.** uvicorn запускается с `proxy_headers=True` и `forwarded_allow_ips` из `JARVIS_TRUSTED_PROXIES`; `Secure` ставится и когда `X-Forwarded-Proto: https` пришёл от доверенного прокси (`JARVIS_COOKIE_SECURE=auto|true|false`).
- **ADR-120 — доверенные прокси: только петля по умолчанию.** `127.0.0.1` и `::1`; сеть Docker задаётся явно. В `deploy/docker-compose.yml` порт uvicorn наружу не публикуется (`expose`), а доверенным прокси указан один статический адрес Caddy во внутренней сети. `client_ip` проверяет кандидата `X-Forwarded-For` как IP и мусор игнорирует; счётчики входа под `threading.RLock`.
- **ADR-121 — SHA-256 модели TinyASR.** Ожидаемый хэш архива берётся из поля `sha256` в `models.json`, а если его там нет — из LFS oid листинга HuggingFace (oid архива `.gz` и есть SHA-256 файла). При скачивании считается хэш распакованного файла и пишется в `models.properties`; при загрузке он сверяется. Без записанного хэша модель не запускается (fail-closed), причина отказа попадает в статус и в распознаватель; файл при несовпадении не удаляется.
- **ADR-122 — `api_hash` Telegram в Keystore.** Хранится как токен (`jarvis-telegram-api-hash`); при первом чтении значение переносится из настроек и оттуда удаляется. `api_id` остаётся в настройках.
- **ADR-123 — инструментальные тесты в CI.** `:app:assembleDebugAndroidTest` собирается на каждом пуше; job на эмуляторе (`reactivecircus/android-emulator-runner`, API 34, `google_apis`, `x86_64`) — по `workflow_dispatch`, `continue-on-error: false`.
- **ADR-124 — TinyASR в кнопочном режиме и миграция старых будильников.** Режимы разделены: `SpeechEngine.startHeld` → `TinyAsrRecognizer.startCapture(language, held)`; в hold-режиме тишина и сигнал EndOfTurn игнорируются, конец — по отпусканию кнопки или по `HOLD_MAX_PHRASE_MILLIS = 30 с`; с виджета, плитки, кнопки питания и ассистента — по тишине 1,8 с и максимуму 10 с. Миграция базы 3 → 4 добавляет колонку `oneShot`; будильники без даты и без дней недели, созданные до тега `v1.1.2`, получают `daysMask = 0b1111111`, новые разовые — явный `oneShot = 1`.
- **ADR-125 — низкие пункты.** `UndoStack` ограничен 32 записями (вытеснение проверяет `UndoStackTest`); порог RMS вынесен в `DEFAULT_SPEECH_RMS_THRESHOLD`; lint разобран: 5 предупреждений указывали на реальные дефекты и исправлены, осталось 46 (45 — долг по версиям зависимостей, 1 — намеренное поведение отладочной сборки).
- **ADR-126 — окно подтверждения открывается, даже если синтез не сообщил о конце озвучки.** Инструментальный тест показал третье состояние: движок подключён и `ready == true`, но сигнала «озвучка закончена» не приходит — окно не открывалось, и подтверждение висело без срока. Контроллер вооружает страховку `PROMPT_SPOKEN_FALLBACK_MILLIS = 15 с`; окно открывается один раз на фразу (`windowOpenedFor`).
- **ADR-127 — приёмники пишут причину отказа.** При сбое открытия базы в лог уходит только класс исключения (H1); ожидания инструментальных тестов увеличены под нагруженный эмулятор; разовый будильник в тесте создаётся с явным `oneShot`.

## 3. Что изменено в коде

99 файлов: 79 изменённых и 20 новых (включая этот отчёт). Все файлы совпадают на сервере сборки и в локальной копии (нормализованные SHA-256, 0 расхождений).

| Группа | Файлы |
| --- | --- |
| B1 (ADR-115) | `core/.../core/Agent.kt`, `core/.../core/Gate.kt`, `core/.../core/Confirmation.kt`, `core/.../core/Undo.kt`; тесты `core/src/test/.../AgentTest.kt`, `GateTest.kt`, `UndoStackTest.kt` (новый), `app/src/test/.../ScenariosTest.kt`; androidTest `Block21UndoDeviceTest.kt` (новый) |
| H1 (ADR-116) | `core/.../core/JournalMeta.kt` (новый), `tools-local/.../db/RoomSyncLocalPort.kt`, `SyncPayloads.kt`, `app/.../bridge/AppNoteSource.kt`, `AppAgentMemory.kt`, `app/.../log/LogcatSink.kt`, `app/.../JarvisApp.kt`; тесты `app/src/test/.../JournalPrivacyAppTest.kt` (новый), `tools-local/src/test/.../db/RoomSyncLocalPortTest.kt`, `SyncSchemaTest.kt` |
| H2 (ADR-117) | `app/src/main/AndroidManifest.xml`, `app/.../widget/VoiceCaptureGate.kt` (новый), `VoiceCaptureActivity.kt`, `app/.../assistant/AssistantRole.kt`, `app/.../bridge/IntentFactory.kt`; тесты `app/src/test/.../VoiceCaptureGateTest.kt` (новый), `AssistantTileContractTest.kt`, `MicWidgetContractTest.kt`; androidTest `Block21CaptureGateTest.kt` (новый) |
| H3 (ADR-118) | `server/jarvis_server/mail/imap_source.py`, `config.py`, `server/tests/test_mail.py`, `deploy/.env.example`, `deploy/docker-compose.yml`, `server/README.md` |
| M1 (ADR-119) | `server/jarvis_server/web.py`, `__main__.py`, `config.py`, `server/tests/test_web.py` |
| M2 (ADR-120) | `server/jarvis_server/web_auth.py`, `config.py`, `deploy/docker-compose.yml`, `deploy/README.md`, `deploy/.env.example`, `server/tests/test_web.py`, `docs/ADR.md` (ADR-113 дополнен) |
| M3 (ADR-121) | `voice/.../tinyasr/TinyAsrDigest.kt` (новый), `TinyAsrModelStore.kt`, `TinyAsrModels.kt`, `app/.../stt/TinyAsrLauncher.kt`; тесты `voice/src/test/.../TinyAsrDigestTest.kt` (новый) |
| M4 (ADR-122) | `app/.../settings/TelegramSecrets.kt` (новый), `SettingsController.kt`, `SettingsStore.kt`, `SharedPreferencesSettingsStore.kt`, `app/.../telegram/TelegramGateway.kt`, `app/.../ui/TelegramLoginScreen.kt`; тесты `app/src/test/.../TelegramSecretsTest.kt` (новый), `Stage2AppTest.kt`, `Stage4PortsTest.kt`; androidTest `Block21ApiHashTest.kt` (новый) |
| M5 | `docs/REQUIREMENTS-TRACE.md` |
| M6 (ADR-123) | `.github/workflows/ci.yml` |
| M7 (ADR-124) | `voice/.../tinyasr/TinyAsrEndpointing.kt`, `TinyAsrRecognizer.kt`, `voice/.../SpeechEngine.kt`, `Speech.kt`, `app/.../stt/TinyAsrLauncher.kt`, `tools-local/.../AlarmLegacyMigration.kt` (новый), `AlarmFiring.kt`, `AlarmTools.kt`, `db/Entities.kt`, `db/JarvisDatabase.kt`, `db/JarvisSchema.kt`, `db/RoomLocalStore.kt`, `Model.kt`, `ExportTools.kt`; тесты `tools-local/src/test/.../AlarmLegacyMigrationTest.kt` (новый), `AlarmFiringTest.kt`, `LocalToolsTest.kt`, `NotificationActionsTest.kt`, `voice/src/test/.../SpeechEngineTest.kt`, `TinyAsrRecognizerTest.kt`; androidTest `Block21AlarmMigrationTest.kt`, `Block21HoldModeTest.kt` (новые) |
| Низкие (ADR-125) | `core/.../core/Undo.kt` + `UndoStackTest.kt`, `voice/.../TinyAsrEndpointing.kt`, `app/.../assistant/AssistantRole.kt`, `app/.../MainActivity.kt`, `app/.../proactive/Proactive.kt`, `app/src/main/res/xml/backup_rules.xml` и `data_extraction_rules.xml` (новые) |
| ADR-126 | `app/.../assistant/AssistantController.kt`, `app/src/test/.../AssistantControllerTest.kt` |
| ADR-127 | `tools-local/.../android/Receivers.kt`, `tools-local/.../db/EncryptedDatabaseOpener.kt`, `app/src/androidTest/.../Block20DeviceTest.kt`, `DbWipeRegressionTest.kt`, `Block21CaptureGateTest.kt` |
| Сборка и документы | `app/build.gradle.kts` (versionCode 19, versionName 1.1.3, androidTest-зависимости Room и SQLite), `gradle/libs.versions.toml` (`androidx.sqlite:sqlite-framework` только для androidTest), `docs/ADR.md`, `docs/CHANGELOG.md`, `docs/USER-GUIDE.md`, `docs/SECURITY.md`, `docs/REQUIREMENTS-TRACE.md`, `server/README.md`, `deploy/README.md`, `deploy/.env.example` |

Коммиты блока: `6d384d2` — код и тесты блока 21, версия 1.1.3; `8fcce42` — CI, документы и `releases/jarvis-1.1.3.sha256`; `1bea342` — правка гонки в тестах TinyASR; `2bd08e9` — права на `/dev/kvm` и проверка ускорения в job `instrumented` (ADR-128); `81e789c` — уточнение ADR-128 по фактической причине, на нём тег `v1.1.3`; этот отчёт — отдельным коммитом после публикации релиза.

## 4. Проверка на эмуляторе

Эмулятор `emulator-5554` (AVD `jarvis`, Android 13, API 33, `x86_64`, WHPX), headless. Приложение и модель TinyASR (`en-ru-uk.tzf`, `silero_vad.onnx`) установлены скриптом подготовки; запуск — `gradle :app:connectedDebugAndroidTest`.

Прогон: **18 тестов, 0 падений, 0 ошибок, 0 пропусков, 101,1 с**, `BUILD SUCCESSFUL`.

| Тест | Результат |
| --- | --- |
| `Block21UndoDeviceTest#undoOfNoteNeedsExplicitYesAndSurvivesNoAndSilence` | OK, 26,6 с — «отмени последнее» после заметки спрашивает подтверждение; «нет» и тишина заметку не удаляют, запись стека остаётся |
| `Block21CaptureGateTest#launchWithoutOurActionIsRefusedWithoutMicrophone` | OK, 2,9 с — чужой вызов закрыт, `refused=true state=IDLE` |
| `Block21CaptureGateTest#ownWidgetActionPassesTheGate` | OK, 0,6 с — свой виджет проходит, `ownLaunchState=LISTENING` |
| `Block21AlarmMigrationTest#migration3To4MarksLegacyAlarmsDailyAndNewOnesOneShot` | OK, 0,5 с — запись 1.1.1 после миграции ежедневная, новая разовая помечена `oneShot` |
| `Block21HoldModeTest#heldButtonWithRealMicrophoneIsNotCutOff` | OK, 8,5 с — удержание с настоящим микрофоном и настоящей моделью не обрывается по тишине |
| `Block21HoldModeTest#heldButtonKeepsRecordingThroughSilenceAndEndOfTurn` | OK, 0,2 с — сценарий: тишина и «end-of-turn» не заканчивают запись |
| `Block21ApiHashTest#freshInstallKeepsApiHashOutOfSettings` | OK, 0,1 с |
| `Block21ApiHashTest#apiHashMovesFromSettingsToKeystore` | OK, 0,1 с |
| `Block20DeviceTest#captureFromWidgetEndsByItselfWithoutCrash` | OK, 30,2 с — захват с виджета закончился сам |
| `Block20DeviceTest#oneShotAlarmWithoutDaysIsDisabledAfterFiring` | OK, 3,1 с |
| `Block20DeviceTest#dailyAlarmIsRescheduledAfterFiring` | OK, 4,0 с |
| `Block20DeviceTest#cleartextToLocalhostWorksAndPrivateAddressIsRejected` | OK, 0,1 с |
| `DbWipeRegressionTest` (6 тестов) | OK — база остаётся зашифрованной после будильника, кнопки в уведомлении, таймера и напоминания |

Строки logcat, подтверждающие поведение:

- `Jarvis.block21: undoPrompt=Отменить «запиши заметку: …»: удалить заметку. Скажи «да», если всё верно.` — вопрос задаётся до удаления.
- `Jarvis.gate: note.delete: уровень 3` — обратное действие идёт через гейт.
- `Jarvis.assistant: синтез не сообщил о конце озвучки: окно открыто по страховке` — ADR-126 в работе.
- `Jarvis.widget: запуск отклонён: инициатор не наш и не системный ассистент` + `Jarvis.block21: refused=true state=IDLE` — чужой вызов без микрофона.
- `Jarvis.block21: tinyAsrStatus=TinyASR подключён (версия 10). Модель на месте: en-ru-uk.tzf, 36 МиБ.` — модель на устройстве.
- `Jarvis.block21: heldWithMicrophone=ok`, `heldScripted=ok pushes=23` — кнопочный режим.

Оговорки:

- Эмулятор перезапускался: после `adb reboot` он ушёл в `offline` более чем на 10 минут, прогон отменён. Новый запуск — отдельным процессом с `ANDROID_AVD_HOME=R:\Android\avd` и `-memory 4096` (в конфигурации AVD 2048 МБ и 2 ядра; при 2 ГБ приёмники и активности опаздывали на десятки секунд, четыре теста падали по таймауту). С 4 ГБ и холодной загрузкой (~3 минуты) все 18 тестов проходят.
- Живой голос с микрофона не проверялся: в эмуляторе нет ввода речи. `heldButtonWithRealMicrophoneIsNotCutOff` использует настоящий микрофон и настоящую модель, но на тишине эмулятора.
- `run-as net.jarvis.agent am start …` на эмуляторе запрещён SELinux, поэтому чужой вызов проверяется только инструментальным тестом.

## 5. Сборка и тесты

| Проверка | Результат |
| --- | --- |
| `gradle test --rerun-tasks :app:assembleDebugAndroidTest :app:lint --continue` | BUILD SUCCESSFUL in 5m 54s (повторный прогон после правки теста; первый — 6m 16s); 906 задач выполнено; 266 XML-файлов, 4918 прогонов, 0 падений / 0 ошибок / 0 пропусков |
| `:app:lint` | 0 ошибок, 46 предупреждений (45 — долг по версиям зависимостей, 1 — намеренное поведение отладочной сборки) |
| `:app:assembleDebugAndroidTest` | BUILD SUCCESSFUL (входит в прогон выше) |
| Инструментальные тесты (эмулятор) | 18 тестов, 0 падений, 0 ошибок, 0 пропусков, 101,1 с |
| Серверный `pytest` (полный прогон, `server/.venv`) | 440 тестов, 0 падений / 0 ошибок / 0 пропусков, 24 мин 03 с (1443,42 с); одно предупреждение — устаревший `httpx` в `starlette.testclient` |
| Сверка деревьев | сервер сборки приведён к `81e789c`, статус чистый; 98 файлов блока совпали с локальной копией по нормализованным SHA-256, 0 расхождений |
| APK | `releases/jarvis-1.1.3.apk`, 67 927 866 байт, SHA-256 `179DE47DF265838746BC92E3DF8E4CC7412961D098DF6D35F154C0CB8498C7F4` (после правки теста пересобран, хэш не изменился); `releases/jarvis-1.1.3.sha256` — 83 байта, формат sha256sum (верхний регистр, два пробела, имя, LF), без BOM |
| `aapt2 dump badging` | `net.jarvis.agent`, versionCode 19, versionName 1.1.3, minSdk 30, targetSdk 35; `uses-feature-not-required`: camera, camera.flash, location, location.gps, microphone, telephony, touchscreen.faketouch, wifi |
| `apksigner verify --print-certs` | код 0, CN=Jarvis Release, OU=Owner, O=Jarvis, C=RU; SHA-256 сертификата `c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae` — тот же ключ, что у 1.0.0–1.1.2 |
| CI на GitHub, `main` = `81e789c` | пуш: `Android — тесты и lint` и `Сервер — pytest` зелёные; ручной запуск (`workflow_dispatch`): те же две задачи и `Android — instrumented-тесты на эмуляторе` — 18 тестов на API 34, 0 пропусков, 0 падений |

## 6. Релиз

Тег `v1.1.3` — аннотированный, сообщение «Джарвис 1.1.3», указывает на `81e789c`; ветка `main` на GitHub — `81e789c`. Пуш выполнен из локальной копии (`git push origin main:main --tags`): на сервере сборки remote нет, поэтому публикация шла оттуда, где есть `origin` и рабочие учётные данные.

Релиз в GitHub: `v1.1.3`, id `507982738`, https://github.com/MoonCake509/jarvis-agent/releases/tag/v1.1.3, ассет `jarvis-1.1.3.apk` (id `991534325`), 67 927 866 байт. APK в git не хранится (`.gitignore` игнорирует `releases/*.apk`); в репозитории лежит только `releases/jarvis-1.1.3.sha256`.

Проверка ассета: `browser_download_url` = `https://github.com/MoonCake509/jarvis-agent/releases/download/v1.1.3/jarvis-1.1.3.apk` — HTTP 200, скачано 67 927 866 байт; SHA-256 скачанного файла `179DE47DF265838746BC92E3DF8E4CC7412961D098DF6D35F154C0CB8498C7F4` совпал с `releases/jarvis-1.1.3.sha256` из репозитория.

Сервер сборки приведён к опубликованному состоянию: `git fetch` по URL и `git reset --hard 81e789c`, статус чистый; 98 файлов блока совпали с локальной копией по нормализованным SHA-256 (0 расхождений), SHA-256 лежащего там APK совпадает с файлом контрольной суммы. Этот отчёт добавлен отдельным коммитом после публикации релиза; серверная копия доведена до него тем же способом.

## 7. Что не проверено и что найдено попутно

- **Телефон владельца не подключался** (`adb devices` пуст): живой голос, калибровка порога RMS, работа на Honor 200 Pro — как и в предыдущих блоках.
- **`docker build` и `docker compose up` не запускались** (daemon на сервере сборки не поднят); изменения `deploy/` проверены чтением и серверными тестами.
- **Вход в Telegram по реальному номеру не проверялся**; проверено только, что `api_hash` уходит в Keystore и не остаётся в настройках.
- **Модель TinyASR, скачанная прежней версией, без записанного хэша не запускается** — её нужно скачать заново (ADR-121). Владельцу это стоит знать при обновлении.
- **Найдено попутно, в блок не входило:** строка статуса TinyASR в настройках показывает «после речи тишина 1 с», хотя правило — 1,8 с (`TinyAsrLauncher` делит `DEFAULT_SILENCE_TIMEOUT_MILLIS` на 1000 целочисленно). Дефект тянется с 1.1.2, блок 21 его не вносил и не трогал; правка — одна строка, но она вне брифа, поэтому оставлена владельцу: стоит вынести в отдельный коммит следующего блока.
- **Найдено CI, в блок входило:** первый прогон CI на коммите `8fcce42` упал на Linux: `TinyAsrRecognizerTest > engineEndOfTurnEndsRecording` проверял событие сразу после `session.finished`, а событие приходит из потока асинхронно — на Windows тест проходил по везению. Исправлено в `1bea342`: четыре проверки событий теперь ждут событие, как соседние тесты; продукт не менялся, APK пересобран и побайтно совпал с прежним. Тег `v1.1.3` перенесён на `1bea342`, а затем на финальный `81e789c`.
- **Серверный `pytest` и инструментальные тесты в CI:** серверный `pytest` в CI (ubuntu, Python 3.12) зелёный и на пуше, и в ручном прогоне; полный прогон на сервере сборки — 440 тестов, 0 падений (раздел 5). Инструментальные тесты в CI: на каждом пуше собирается `:app:assembleDebugAndroidTest`, по ручному запуску job поднимает эмулятор (API 34, `google_apis`, `x86_64`) и проходит все 18 тестов — 0 пропусков, 0 падений. Первый ручной прогон упал не на тестах (ADR-128): на раннере не было прав на `/dev/kvm`, action считал ускорение недоступным и запускал эмулятор с `-accel off`, а эмулятор Android 37.3.10 программную эмуляцию CPU отвергает; после выдачи прав прогон зелёный.

Публикация: релиз опубликован из локальной копии: `git push origin main:main --tags`, затем создание релиза и загрузка ассета через API GitHub. Токен из `C:\Users\user\.openclaw\secrets\github_token.key` на сервере сборки истёк (GitHub отвечал 401), поэтому публикация и проверка CI выполнены с машины разработки с рабочими учётными данными git; значение токена нигде не печаталось. Тег `v1.1.3` переносился дважды: с `8fcce42` на `1bea342` (правка гонки в тесте) и на `81e789c` (правка CI и ADR-128); релиз создан после последнего переноса, то есть на финальном теге.