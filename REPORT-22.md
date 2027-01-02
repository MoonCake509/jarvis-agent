# Отчёт блока 22 — 1.1.4: кнопка питания (ASSIST) и миграция базы 1.0.x

Дата: 3 января 2027. Репозиторий `jarvis-agent`, база `main` = `d60d875` (тег `v1.1.3`). Выпуск: 1.1.4 (versionCode 20), тег `v1.1.4`, релизный коммит `c07683b` (код — `fa95441`).

## 1. Что было и что требовалось

В 1.1.3 нашлись две регрессии.

1. **Кнопка питания больше не открывает Джарвиса.** В 1.1.3 (H2, ADR-117) `VoiceCaptureActivity` защитили разрешением `net.jarvis.agent.permission.START_VOICE_CAPTURE` уровня `signature` и предикатом `VoiceCaptureGate`. Роль ассистента открывает активность через SystemUI (`com.android.systemui`), у которого разрешения нашей подписи нет: платформа отклоняет вызов ещё до кода приложения. Долгое нажатие кнопки питания перестало открывать ассистента. Виджет и плитка (свой пакет) не пострадали.
2. **Обновление с 1.0.x: база не шифруется с первого запуска.** `EncryptedDatabaseOpener.migrate` копировал незашифрованную базу через `sqlcipher_export` и всегда выставлял `PRAGMA user_version = 4`, хотя у базы 1.0.x схема 3 без колонки `oneShot`. Первый запуск Room открывал файл как версию 4 с неполной схемой, откатывался на прежнюю незашифрованную базу с предупреждением и шифровал её только со следующего запуска. Данные не терялись; пути с 1.1.1/1.1.2 не затронуты.

Требовалось: пускать вызов по роли ассистента от SystemUI, но не открывать микрофон чужим; разрешить свой пакет, SystemUI, вызов с `ACTION_ASSIST` при удержанной роли; проверить, есть ли `BIND_ASSISTANT` в Android 15; проверку инициатора делать до старта записи; перечислить точные условия допуска в ADR и покрыть предикат JVM-тестами. Для базы: с первого запуска после 1.0.x получить зашифрованную базу корректной схемы — сначала создать колонку/таблицы, затем выставить версию 4 и зашифровать; проверить версию, колонку, шифрование и данные тестом миграции. Выпустить 1.1.4: `versionCode 20`, та же подпись, APK и `.sha256`, тег `v1.1.4`, пуш `master:main --tags`, ассет в GitHub Releases с проверкой `browser_download_url` и sha256, документы, `REPORT-22.md`, полные тесты, lint, серверный pytest и эмулятор. Отметить, что старые будильники без даты и дней недели становятся ежедневными намеренно.

## 2. Решение (ADR-129, ADR-130)

- **ADR-129 — допуск ASSIST без signature-разрешения.** Проверка `android-35/android.jar` (`javap android.Manifest$permission`) показала: `android.permission.BIND_ASSISTANT` в Android 15 SDK отсутствует; `BIND_VOICE_INTERACTION` относится к `VoiceInteractionService`, а не к кнопке питания. Объявление разрешения `START_VOICE_CAPTURE` и атрибут `android:permission` у `VoiceCaptureActivity` удалены (строки `permission_start_voice_capture_label/description` тоже). Активность остаётся `exported="true"` с intent-filter `ACTION_ASSIST` + `DEFAULT`.
  Точные условия `VoiceCaptureGate.allow(action, callingPackage, ownPackage, roleHeld)` до старта записи (`onCreate`/`onNewIntent`):
  - `callingPackage == null` → отказ;
  - свой пакет → допуск всегда (виджет, плитка, приложение);
  - `UNDISCLOSED_CALLER` + наше действие `net.jarvis.agent.action.WIDGET_VOICE_CAPTURE` → допуск (виджет и плитка на API 30–34, где личность не раскрывается);
  - действие не `Intent.ACTION_ASSIST` → отказ чужому, даже при удержанной роли;
  - `com.android.systemui` + `ACTION_ASSIST` → допуск всегда;
  - `UNKNOWN_CALLER` → отказ;
  - любой другой раскрытый пакет + `ACTION_ASSIST` → допуск только при удержанной роли ассистента (`RoleManager.isRoleHeld(ROLE_ASSISTANT)`), иначе отказ.
  `VoiceCaptureActivity.resolveCaller()` для не системного uid ищет `com.android.systemui` в общем списке `getPackagesForUid(uid)` и возвращает его, если пакет не первый; иначе первый пакет или `UNKNOWN_CALLER`. Проверка остаётся до старта записи, звука и тоста. Пункт «в» брифа (любой раскрытый пакет с `ASSIST` при удержанной роли) отмечен как принятый риск в `SECURITY.md`: такой вызов открывает только интерфейс записи, а команда проходит обычный гейт с подтверждениями.
- **ADR-130 — сначала схема до версии 4, затем шифрование.** `openAfterMigration` сначала вызывает `upgradePlaintextSchema(context)`: `JarvisDatabase.build(context, null)` открывает незашифрованную базу, Room штатно выполняет миграции 1 → 2 → 3 → 4 (создаются недостающие таблицы и колонка `oneShot`, версия становится 4), база закрывается; при ошибке возвращается прежняя незашифрованная база с причиной (`DatabaseSecurity.Plaintext`). Только после успешного обновления схемы создаётся/читается ключ и выполняется `migrate`. В `migrate` перед закрытием старой базы читается `PRAGMA user_version` (`legacyVersion`), а после `sqlcipher_export` выставляется `PRAGMA user_version = legacyVersion` вместо жёсткой четвёрки. Старые будильники без даты и дней недели при миграции схемы намеренно становятся ежедневными (`AlarmLegacyMigration.EVERY_DAY_MASK`, ADR-124) — это отмечено в USER-GUIDE, REQUIREMENTS-TRACE и DEVICE-ACCEPTANCE.

## 3. Что изменено в коде

19 файлов блока и этот отчёт.

| Группа | Файлы |
| --- | --- |
| ADR-129 (ASSIST) | `app/src/main/AndroidManifest.xml`, `app/src/main/kotlin/net/jarvis/agent/widget/VoiceCaptureGate.kt`, `VoiceCaptureActivity.kt`, `app/src/main/res/values/strings.xml`; тесты `app/src/test/kotlin/net/jarvis/agent/VoiceCaptureGateTest.kt`, `AssistantTileContractTest.kt`, `MicWidgetContractTest.kt`; androidTest `app/src/androidTest/kotlin/net/jarvis/agent/Block21CaptureGateTest.kt` |
| ADR-130 (миграция 1.0.x) | `tools-local/src/main/kotlin/net/jarvis/agent/tools/local/db/EncryptedDatabaseOpener.kt`; новый androidTest `app/src/androidTest/kotlin/net/jarvis/agent/Block22LegacyDbMigrationTest.kt` |
| Сборка и документы | `app/build.gradle.kts` (versionCode 20, versionName 1.1.4), `docs/ADR.md` (ADR-129, ADR-130), `docs/CHANGELOG.md`, `docs/USER-GUIDE.md`, `docs/SECURITY.md`, `docs/REQUIREMENTS-TRACE.md`, `docs/DEVICE-ACCEPTANCE.md`, `releases/RELEASE-NOTES.md`, `releases/jarvis-1.1.4.sha256` |

Коммиты блока: `fa95441` — код и тесты, версия 1.1.4; `c07683b` — документы, заметки релиза и sha256, на нём тег `v1.1.4`; этот отчёт — отдельным коммитом после публикации релиза.

## 4. Проверка на эмуляторе

Эмулятор `emulator-5554` (AVD `jarvis`, Android 13, API 33, `x86_64`), headless. Роль `android.app.role.ASSISTANT` выдана `cmd role add-role-holder`, `dumpsys role` показывает `holders=net.jarvis.agent`.

| Проверка | Результат |
| --- | --- |
| ASSIST-вызов (как SystemUI) | `adb shell am start -a android.intent.action.ASSIST -n net.jarvis.agent/net.jarvis.agent.widget.VoiceCaptureActivity` — активность в `topResumedActivity`, в logcat `I Jarvis.widget: голосовой захват: старт`, запись слушает |
| Чужой вызов без action | `adb shell am start -n net.jarvis.agent/net.jarvis.agent.widget.VoiceCaptureActivity` — `W Jarvis.widget: запуск отклонён: инициатор не наш и не системный ассистент`, активности `VoiceCaptureActivity` нет, старта записи нет |
| Инструментальный прогон | **19 тестов, 0 падений, 0 ошибок, 0 пропусков, 96,8 с (96,776 с)**, `BUILD SUCCESSFUL in 2m 40s` |
| Обновление 1.0.8 → 1.1.4 вручную | 1.0.8 создала незашифрованную базу схемы 3; после обновления релизным 1.1.4 первый же запуск `MainActivity` дал зашифрованный файл (заголовок `d9 84 55 98 c7 99 81 f4 da 1b 41 da 2d b3 a5 de`, не `SQLite format 3`), временных `.bak/.plain/.new` не осталось, предупреждения в logcat нет |

Инструментальные тесты (все 19 зелёные): `Block22LegacyDbMigrationTest#legacyPlaintextDatabaseIsEncryptedAndMigratedOnFirstOpen` (2,7 с), `Block21CaptureGateTest` (2 теста: чужой вызов без action отклонён, свой виджет проходит), `Block21AlarmMigrationTest`, `Block21ApiHashTest` (2), `Block21HoldModeTest` (2), `Block21UndoDeviceTest`, `Block20DeviceTest` (4), `DbWipeRegressionTest` (6).

Новый тест миграции собирает незашифрованную базу схемы 1.0.x (версия 3, без `oneShot`) из эталонной схемы Room, кладёт заметку, напоминание, старый будильник (без даты и дней) и строку `sync_meta`, проверяет заголовок SQLite, версию 3 и отсутствие `oneShot` до открытия, затем вызывает `EncryptedDatabaseOpener.open(context)` и проверяет: `MigratedToEncrypted`, файл зашифрован, `user_version = 4`, колонка `oneShot` есть, заметка и напоминание на месте, будильник ежедневный (`daysMask = EVERY_DAY_MASK`), `oneShot = false`, `dirty = true`; повторный `open` — `Encrypted`; временные файлы удалены.

Ручная проверка 1.0.8 → 1.1.4: APK 1.0.8 взят из истории репозитория `82c49a1^:releases/jarvis-1.0.8.apk` (21 625 378 байт, SHA-256 `8EAA265066E9AD12EC5878CAB9A2C02EABCEC14E29423E7692E22EF8D7EC049D`; в GitHub Releases 1.0.8 как ассет не лежит — ассеты есть у 1.1.1–1.1.3). На эмуляторе выданы root-права adb (`adb root`, `uid=0`), установлена 1.0.8, запущена `MainActivity`: получена база `jarvis.db` схемы 3 (`PRAGMA user_version = 3`, в `alarms` нет `oneShot`). В копию базы через Python `sqlite3` добавлены заметка «заметка из 1.0.8», напоминание «напоминание из 1.0.8», будильник 07:00 с `daysMask = 0` и строка `sync_meta`, база возвращена на устройство (владелец `10178:10178`, WAL удалён). Установлен релизный `jarvis-1.1.4.apk` с `-r` (подпись та же, установка успешна), запущен `net.jarvis.agent/.MainActivity` (`Status: ok`, `LaunchState: COLD`, 3,4 с). После остановки: `jarvis.db` 61 440 байт с зашифрованным заголовком, `.bak/.plain/.new` отсутствуют, в logcat предупреждения о незашифрованной базе нет. Содержимое зашифрованного файла вручную не читалось (ключ в AndroidKeyStore не экспортируется); версия схемы, колонка и сохранность данных проверены инструментальным тестом на том же коде.

## 5. Сборка и тесты

| Проверка | Результат |
| --- | --- |
| `gradle test --rerun-tasks :app:assembleDebugAndroidTest :app:lint --continue` | BUILD SUCCESSFUL in 7m 57s; 906 задач выполнено; 266 XML-файлов, 4922 прогона, 0 падений / 0 ошибок / 0 пропусков |
| `:app:lint` | 0 ошибок, 46 предупреждений: 39 `GradleDependency`, 6 `AndroidGradlePluginVersion`, 1 `InsecureBaseConfiguration` (намеренное поведение отладочной сборки) |
| `:app:assembleDebugAndroidTest` | BUILD SUCCESSFUL (входит в прогон выше) |
| Инструментальные тесты (эмулятор) | 19 тестов, 0 падений, 0 ошибок, 0 пропусков, 96,8 с; BUILD SUCCESSFUL in 2m 40s |
| Серверный `pytest` (полный прогон, `server/.venv`) | 440 тестов, 0 падений / 0 ошибок / 0 пропусков, 25 мин 53 с (1552,6 с); одно предупреждение — `StarletteDeprecationWarning` об устаревшем `httpx` в `starlette.testclient` |
| APK | `releases/jarvis-1.1.4.apk`, 67 926 710 байт, SHA-256 `B5A8571D15158EE7D64E981B6DCE5AE27E9E5B9E5D4D62158671BE6CE2FC152B`; `releases/jarvis-1.1.4.sha256` — 83 байта, формат sha256sum (верхний регистр, два пробела, имя, LF), без BOM |
| `aapt2 dump badging` | `net.jarvis.agent`, versionCode 20, versionName 1.1.4, minSdk 30, targetSdk 35; `uses-feature-not-required`: camera, camera.flash, location, location.gps, microphone, telephony, touchscreen.faketouch, wifi |
| `aapt2 dump permissions` и `xmltree` | разрешения `net.jarvis.agent.permission.START_VOICE_CAPTURE` в APK нет; `VoiceCaptureActivity` — `exported=true`, атрибута `android:permission` нет, intent-filter `ACTION_ASSIST` + `DEFAULT` |
| `apksigner verify --print-certs` | код 0, схема v2; CN=Jarvis Release, OU=Owner, O=Jarvis, C=RU; SHA-256 сертификата `c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae` — тот же ключ, что у 1.0.0–1.1.3 |
| Код блока 22 в APK | в `classes.dex` найдена строка «запуск отклонён: инициатор не наш и не системный ассистент»; строка `START_VOICE_CAPTURE` в APK не встречается |
| CI на GitHub, `main` = `c07683b` | push-прогон `53359775315` — `success`: «Сервер — pytest» — success (36 с), «Android — тесты и lint» — success (3 мин 06 с), «Android — instrumented-тесты на эмуляторе» — skipped (job только по `workflow_dispatch`) |

## 6. Релиз

Тег `v1.1.4` — аннотированный, сообщение «Джарвис 1.1.4», указывает на `c07683b0615d41a63fe81e052518c68f12369b49`; ветка `main` на GitHub — `c07683b`. Пуш выполнен из локальной копии (`release114:main` и `v1.1.4`); коммиты перенесены из сервера сборки через `git bundle`, хэши коммитов на сервере и на GitHub совпадают. На сервере сборки remote нет, токен из `C:\Users\user\.openclaw\secrets\github_token.key` истёк (401), поэтому публикация и проверка CI шли с машины разработки с рабочими учётными данными git; значение токена нигде не печаталось.

Релиз в GitHub: `v1.1.4`, id `508089676`, https://github.com/MoonCake509/jarvis-agent/releases/tag/v1.1.4, ассет `jarvis-1.1.4.apk` (id `992093999`), 67 926 710 байт. APK в git не хранится (`.gitignore` игнорирует `releases/*.apk`); в репозитории лежит только `releases/jarvis-1.1.4.sha256`.

Проверка ассета: `browser_download_url` = `https://github.com/MoonCake509/jarvis-agent/releases/download/v1.1.4/jarvis-1.1.4.apk` — HTTP 200, скачано 67 926 710 байт; SHA-256 скачанного файла `B5A8571D15158EE7D64E981B6DCE5AE27E9E5B9E5D4D62158671BE6CE2FC152B` совпал с `releases/jarvis-1.1.4.sha256` из репозитория.

Сервер сборки и `main` на GitHub совпадают; этот отчёт добавлен отдельным коммитом после публикации релиза и отправлен в `main` тем же способом (через `git bundle`, с сохранением хэша).

## 7. Что не проверено и что найдено попутно

- **Телефон владельца не подключался** (`adb devices` — только `emulator-5554`): долгое нажатие кнопки питания на Honor 200 Pro владелец проверяет сам (пункт 16.1 в `docs/DEVICE-ACCEPTANCE.md`); живой голос и калибровка порога RMS — как и в прошлых блоках, не проверялись.
- **Ручная проверка 1.0.8 → 1.1.4 на эмуляторе:** ассета 1.0.8 в GitHub Releases нет (APK взят из истории git, `82c49a1^:releases/jarvis-1.0.8.apk`, хэш совпал с локальной копией); данные в базу 1.0.8 добавлены напрямую через `sqlite3` в копию файла, а не через интерфейс 1.0.8. Ручная проверка подтвердила шифрование с первого запуска и отсутствие временных файлов; `user_version = 4`, колонка `oneShot` и сохранность записей подтверждены инструментальным `Block22LegacyDbMigrationTest` на том же коде. В первом ручном запуске `adb shell monkey -p ...` не поднял `MainActivity` на headless-эмуляторе — использован явный `am start -W -n net.jarvis.agent/.MainActivity`; это особенность эмулятора, не приложения.
- **Найдено попутно, в блок не входило:** в `docs/DEVICE-ACCEPTANCE.md` не было пункта про кнопку питания; добавлен раздел 16 (пункты 16.1–16.3) — владелец может проверить кнопку питания, чужой вызов и обновление с 1.0.x по чек-листу.
- **Старые будильники:** будильники без даты и без дней недели, созданные до 1.1.2, при миграции схемы намеренно становятся ежедневными (`daysMask = 0b1111111`, `oneShot = false`, `dirty = true`); это отмечено в USER-GUIDE (раздел 13 и раздел 3), REQUIREMENTS-TRACE (раздел 7) и DEVICE-ACCEPTANCE (16.3).
