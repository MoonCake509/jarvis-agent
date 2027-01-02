# Отчёт блока 20 — 1.1.2: разовый будильник, TinyASR с виджета и плитки, http:// в настройках, WhatsApp, вход за прокси, отсчёт подтверждения

Дата: 2 января 2027. Репозиторий `jarvis-agent`, база `632758b` (дополнение к отчёту блока 19; бриф указывал `de43814`, но `main` на GitHub уже был на `632758b`). Выпуск: 1.1.2 (versionCode 18), тег `v1.1.2`, релизный коммит `094dec5`.

## 1. Что было и что требовалось

Бриф 20 — семь групп дефектов, найденных внешним аудитом 1.1.1.

1. **Разовый будильник звонил каждый день.** «Поставь будильник на 7 утра» создаётся без даты и без дней недели (`dateEpochDay == null`, `daysMask == 0`); `AlarmFiring.afterFire` считал такой будильник повторяющимся, `AlarmRules.nextOccurrence` давал «завтра в 7:00».
2. **TinyASR не работал с виджета, плитки и кнопки питания.** Конец фразы определялся только при отпускании кнопки внутри приложения; с остальных входов запись не останавливалась по тишине, команда пропадала по таймауту.
3. **`http://` в настройках.** Настройки принимали `http://192.168.…`, который релизная `network_security_config` (ADR-108) блокирует.
4. **WhatsApp.** Имя чата внутри нажимаемой строки списка не находилось — сообщение не уходило (безопасный отказ).
5. **Лимит входа в веб-клиент за прокси.** Все посетители видны с адреса прокси: десять неверных попыток постороннего закрывали вход владельцу на 5 минут.
6. **Озвучка при недоступном TTS.** Отсчёт подтверждения начинался без произнесённого вопроса.
7. **Мелочи.** Предупреждение про `http://` не должно врать; кнопки уведомления разового будильника должны оставаться безопасными после срабатывания.

Требовалось: `gradle test --rerun-tasks`, `:app:lint` и серверный `pytest` зелёные, проверки на эмуляторе, документы (ADR, CHANGELOG, USER-GUIDE), `REPORT-20.md`, релиз 1.1.2 с той же подписью, тег `v1.1.2`, пуш и ассет в GitHub Releases с проверкой `browser_download_url` и sha256.

## 2. Решение (ADR-109…114)

- **ADR-109 — настройки принимают ровно то, что пропускает релизная платформа.** `NetworkAddress.CLEARTEXT_DOMAINS = [localhost, 127.0.0.1, local, lan, home.arpa]`, правило совпадает с `domain-config` (`includeSubdomains`). `http://` к приватному IP и короткому имени без точки отклоняется (`PRIVATE_HTTP_BLOCKED`), к публичному — `NEED_HTTPS`. `SettingsController` считает адрес настроенным, только если он проходит политику, и показывает причину для уже сохранённого заблокированного адреса. Подсказка `httpHint(raw, what)` считается по введённому адресу и называет, что уйдёт по открытому каналу. Контрактный тест сверяет код с релизным XML.
- **ADR-110 — строка списка WhatsApp.** `WhatsAppChats.rows(tree)` привязывает каждую непустую подпись к самому маленькому нажимаемому узлу, внутри границ которого она лежит; нажимается строка целиком; неоднозначность даёт вопрос. `NodeMatch` и `A11yScreenDriver` сопоставляют живой узел по границам, затем по всем непустым полям.
- **ADR-111 — разовый будильник без даты.** Повторяющийся — только будильник с днями недели (`daysMask != 0`). Всё остальное разовое: после срабатывания `AlarmAfterFire.Disable`, планировщик снимает следующее срабатывание. «Через минуту» и «на завтра в 7» — тоже разовые. Кнопки уведомления безопасны: «Отключить» у выключенного ничего не делает, «Отложить 10 мин» создаёт новый разовый.
- **ADR-112 — TinyASR: конец фразы без кнопки.** Выбран вариант (б) брифа: остановка по тишине внутри TinyASR плюс страховка по таймаутам. `TinyAsrEndpointing`: тишина после речи 1,8 с, ожидание первого слова 5 с, максимум фразы 10 с, речь начата после 200 мс звука выше RMS 0,01. Сигнал «end-of-turn» от движка тоже заканчивает запись. Пустой текст даёт `SttEvent.NoMatch` — «Не расслышал. Повтори, пожалуйста.».
- **ADR-113 — лимит входа по реальному клиенту за прокси.** `web_auth.client_ip(request)` читает `X-Forwarded-For` только от доверенного прокси и только справа налево; доверенные прокси — `JARVIS_TRUSTED_PROXIES` (по умолчанию `127.0.0.1,::1,172.16.0.0/12`). Ключ счётчика — (адрес, username) плюс потолок 30 попыток на адрес; успешный вход сбрасывает оба счётчика.
- **ADR-114 — отсчёт подтверждения после озвучки или показа вопроса.** Если `tts.ready`, окно открывается в колбэке окончания озвучки; если синтез не готов — вопрос показывается текстом и окно открывается после паузы 250 мс. Дедлайн считается от открытия окна; `promptJob` отменяется в `startListening`, `stopVoice`, `answer` и `show`.

## 3. Что изменено в коде

39 файлов на сервере сборки (33 изменённых и 6 новых) плюс `docs/ADR.md` и `docs/USER-GUIDE.md` в локальной копии.

| Группа | Файлы |
| --- | --- |
| П.1 будильник | `tools-local/.../AlarmFiring.kt`, `AlarmFiringTest.kt`, `NotificationActionsTest.kt` |
| П.2 TinyASR | `voice/.../TinyAsrEndpointing.kt` (новый), `TinyAsrEngine.kt`, `TinyAsrRecognizer.kt`, `TinyAsrRecognizerTest.kt` (новый), `app/.../stt/TinyAsrLauncher.kt`, `app/.../widget/MicCaptureGuard.kt`, `VoiceCaptureActivity.kt`, `app/src/test/.../MicCaptureGuardTest.kt` |
| П.3 `http://` | `core/.../NetworkAddress.kt`, `NetworkAddressTest.kt`, `app/.../settings/{SettingsController,SettingsStore,AppLlmSettings}.kt`, `app/.../bridge/{AppHome,AppServerSettings}.kt`, `app/.../ui/SettingsScreen.kt`, `app/src/test/.../{AddressPolicyContractTest,SettingsControllerTest,Stage4PortsTest}.kt` |
| П.4 WhatsApp | `tools-a11y/.../WhatsAppChats.kt`, `NodeMatch.kt` (новый), `android/A11yScreenDriver.kt`, `SkillTestDoubles.kt`, `NodeMatchTest.kt` (новый), `WhatsAppNestedRowsTest.kt` (новый) |
| П.5 вход за прокси | `server/jarvis_server/{web_auth,web,config}.py`, `server/tests/test_web.py`, `server/README.md`, `deploy/README.md`, `deploy/docker-compose.yml` |
| П.6 отсчёт | `app/.../assistant/AssistantController.kt`, `app/src/test/.../AssistantControllerTest.kt` |
| Релиз и проверки | `app/build.gradle.kts` (versionCode 18, versionName 1.1.2), `app/src/androidTest/.../Block20DeviceTest.kt` (новый) |

В `server/tests/test_web.py` добавлен ASGI-обёртка `_PeerOverride`: установленный Starlette не принимает `client=` у `TestClient`, а тестам лимита входа нужно подменять адрес соединения.

Коммиты блока: `81bdc93` (код семи пунктов), `88e9510` (склейка строк в тестах веб-клиента), `094dec5` (релизные документы, sha256, instrumented-тест), затем этот отчёт.

## 4. Проверка на эмуляторе

Эмулятор `emulator-5554`, Android 13 (API 33), headless. Приложение переустановлено (была несовместимость подписей), `USE_EXACT_ALARM` и `SCHEDULE_EXACT_ALARM` выданы. Прогон: `am instrument -w -e class net.jarvis.agent.Block20DeviceTest net.jarvis.agent.test/androidx.test.runner.AndroidJUnitRunner`.

| Тест | Результат |
| --- | --- |
| `oneShotAlarmWithoutDaysIsDisabledAfterFiring` | OK — будильник «на 7 утра» (`daysMask = 0`, без даты) встал в планировщик, после срабатывания выключен, копия расписания в device-protected хранилище пуста, `AlarmRules.nextOccurrence` даёт `null` |
| `dailyAlarmIsRescheduledAfterFiring` | OK — ежедневный (`0b1111111`) остался включённым и встал на следующее срабатывание; звонок остановлен через `AlarmRingService.stop`, будильник остался в расписании |
| `cleartextToLocalhostWorksAndPrivateAddressIsRejected` | OK — `NetworkAddress.check` отклоняет `http://192.168.1.10`, `http://10.0.0.5`, `http://homeassistant` и `http://example.com`; реальный запрос к `http://127.0.0.1` вернул `200` и тело `ok` |
| `captureFromWidgetEndsByItselfWithoutCrash` | OK — захват с виджета закончился сам (`captureFinished=true`), активность закрылась, падений `AndroidRuntime` нет |

Итог: `OK (4 tests)`, 67,2 с, `instrument exit=0`. В logcat `Jarvis.block20`: `dailyId=3`, `oneShotId=4`, `captureFinished=true tinyAsrReady=false`, `dumpsysAlarm=…`. После прогона в `dumpsys alarm` остался один будильник Jarvis — ежедневный; запись разового отменена (`reason=alarm_cancelled`).

Оговорка: на эмуляторе модель TinyASR для `ru` не скачана (нет сети: `tinyAsrDownload=не удалось получить список моделей`), поэтому `tinyAsrReady=false` — проверено, что захват заканчивается сам и не падает, но не проверено распознавание живого голоса.

## 5. Сборка и тесты

| Проверка | Результат |
| --- | --- |
| `gradle test --rerun-tasks` | BUILD SUCCESSFUL; 254 XML-файла, 4790 прогонов, 0 падений / 0 ошибок / 0 пропусков |
| `:app:assembleDebugAndroidTest` | BUILD SUCCESSFUL |
| `:app:lint` | 0 ошибок, 48 предупреждений |
| `:app:assembleRelease` | BUILD SUCCESSFUL in 4m 11s |
| Серверный `pytest` (полный прогон, `server/.venv`) | 427 тестов, 0 падений / 0 ошибок / 0 пропусков, 25 мин 02 с (1502,45 с); одно предупреждение — устаревший `httpx` в `starlette.testclient` |
| Сверка деревьев | сервер сборки и локальная копия совпали по 39 файлам (нормализованные SHA-256); отличаются только `docs/ADR.md` и `docs/USER-GUIDE.md`, которые на сервер не передавались |
| APK | `releases/jarvis-1.1.2.apk`, 67 909 170 байт, SHA-256 `B6E1A3169D7371B4D298A63281ADDF177EB7BB1CA07A251A260FF1B4AA3A8E09`; `releases/jarvis-1.1.2.sha256` — 83 байта, формат sha256sum (верхний регистр, два пробела, имя, LF), без BOM |
| `aapt2 dump badging` | `net.jarvis.agent`, versionCode 18, versionName 1.1.2, minSdk 30, targetSdk 35; `uses-feature-not-required`: camera, camera.flash, location, location.gps, microphone, telephony, touchscreen.faketouch, wifi |
| `aapt2 dump xmltree` | релизный APK: `base-config cleartextTrafficPermitted=false`, `domain-config` с `localhost`, `127.0.0.1`, `local`, `lan`, `home.arpa` (все с `includeSubdomains`) |
| `apksigner verify --print-certs` | код 0, CN=Jarvis Release, OU=Owner, O=Jarvis, C=RU; SHA-256 сертификата `c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae` — тот же ключ, что у 1.0.0–1.1.1 |
| Код блока 20 в APK | в `classes.dex` найдена добавленная строка «Фраза заканчивается сама: после речи тишина » |

Про серверный `pytest`: первый полный прогон был запущен системным Python (`Python312`), где нет `fpdf2`, и дал `2 failed, 425 passed` за 1597,30 с — падали только `test_create_and_download_pdf` и `test_render_pdf_direct` (`ModuleNotFoundError: No module named 'fpdf'`); код при этом ни при чём. Прогон повторён на `server/.venv` (fpdf2 2.9.0) — результат в таблице.

## 6. Релиз

- `app/build.gradle.kts`: versionCode 18, versionName 1.1.2; подпись — тот же `keystore.properties` и `R:/jarvis-keys/jarvis-release.jks`.
- APK собран на сервере сборки, перенесён в локальную копию `releases/jarvis-1.1.2.apk` (в git не хранится, игнорируется) и загружен ассетом релиза `v1.1.2`; `releases/jarvis-1.1.2.sha256` — в репозитории.
- Тег `v1.1.2` (аннотированный, «Джарвис 1.1.2») на релизном коммите `094dec5`; пуш `main` с тегами — на момент публикации релиза `main` на GitHub указывал на `094dec5`, после добавления этого отчёта — на коммит с отчётом.
- GitHub Release: https://github.com/MoonCake509/jarvis-agent/releases/tag/v1.1.2, ассет `jarvis-1.1.2.apk` (id 988367182), `digest` от GitHub — `sha256:b6e1a3169d7371b4d298a63281addf177eb7bb1ca07a251a260ff1b4aa3a8e09`.
- Проверка после релиза: `browser_download_url` https://github.com/MoonCake509/jarvis-agent/releases/download/v1.1.2/jarvis-1.1.2.apk отдаёт `HTTP 200`, длина 67 909 170 байт, sha256 скачанного файла `b6e1a3169d7371b4d298a63281addf177eb7bb1ca07a251a260ff1b4aa3a8e09` — совпадает с релизным.
- Этот отчёт добавлен отдельным коммитом после публикации релиза; тег `v1.1.2` остался на релизном коммите `094dec5`. Отчёт обновлён после приведения серверной копии к опубликованному состоянию.
- Копия на сервере сборки `R:\jarvis-agent` приведена к опубликованному состоянию: ветка `master` на коммите отчёта, рабочее дерево чистое, тег `v1.1.2` на `094dec5`. Remote не настраивался — использован разовый `git fetch` по URL; резервная копия 39 файлов и патч — `R:\block20-server-backup-1.1.2`. `releases/jarvis-1.1.2.apk` и `keystore.properties` не затронуты, APK остаётся игнорируемым (`.gitignore:42`).

Про пуш: бриф просил `master:main --tags`. В локальной копии ветка называется `main`, поэтому сначала был выполнен пуш `main` + `--tags`, а затем создана ветка `master` на том же коммите и выполнен буквальный `git push origin master:main --tags` — GitHub ответил `Everything up-to-date` (exit 0). Итог на GitHub тот же: `main` указывает на последний коммит с отчётом, тег `v1.1.2` — на релизный коммит `094dec5`.

## 7. Что не проверено и ограничения

- **Живой голос.** На эмуляторе нет микрофона и модель TinyASR для `ru` не скачана: проверено, что захват с виджета заканчивается сам и не падает, но не проверено распознавание и остановка по тишине на реальном голосе. Это остаётся за владельцем.
- **Настоящий WhatsApp.** Вложенные строки покрыты симуляцией (`WhatsAppNestedRowsTest`, 5 тестов; `NodeMatchTest`, 6 тестов); на реальном приложении не проверялось.
- **GitHub Actions.** Workflow из блока 19 по-прежнему не запускался в GitHub Actions; проверки выполнялись на сервере сборки.
- **Диск на сервере сборки.** На `C:` свободно 0,04 ГБ, удалять файлы запрещено локальной политикой безопасности. Кэш Gradle перенесён на `R:\gradle-home`, временные каталоги — на `R:\tmp` и `D:\tmp`; сборки и тесты идут с `TEMP/TMP=D:\tmp`. Это ограничение окружения, а не кода, но следующий блок упрётся в то же место.
- **Счётчики входа.** Живут в памяти процесса и сбрасываются при перезапуске сервера (ADR-113).
