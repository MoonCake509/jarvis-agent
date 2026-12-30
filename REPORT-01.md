# Отчёт блока 1 — ядро агента и 15 сценариев (этап 1а)

Проект: `R:\jarvis-agent`, ветка `master`. Блок 1 сделан целиком: ядро, разбор фраз, инструменты, голос, приложение, тесты и документация.

## Итог

| Критерий приёмки | Состояние | Чем подтверждено |
| --- | --- | --- |
| `:app:assembleDebug` собирается | да | BUILD SUCCESSFUL, APK 23 430 676 байт |
| APK содержит новые классы | да | 15 файлов `classes*.dex`, классы найдены поиском по dex |
| `gradle.bat test` зелёный | да | GRADLE_EXIT=0, 518 прогонов, 0 падений |
| Тестов ≥ 40 | да | 259 разных тестов (518 прогонов: debug + release) |
| 15 сценариев покрыты разбором и гейтом | да | `NluTest.allFifteenScenariosParseToExpectedTools`, `GateTest` |
| 15 сценариев проходят путь целиком | да | `ScenariosTest.scenario01…15` |
| Главный экран по DESIGN.md | да | Compose, токены из `ui/Tokens.kt`, «сырых» hex в экранах нет |
| Отчёт с фактами | да | этот файл |

Не проверено: всё, что требует телефона. Телефон Honor 200 Pro не подключался, `adb devices` пуст. Раздел «Что не проверено» ниже.

## Что сделано

### core — 53 теста, 5 наборов

Контракт инструмента (`Tool`, `ToolSpec`, `ToolResult`, `InverseAction`, `Clarifiable`), аргументы и схема, состояние телефона, гейт уровней 0–3, подтверждения, журнал, идемпотентность, отмена, агент с цепочками шагов, инструменты `journal.show` и `agent.cancel`, контракт нормализатора имён.

### nlu — 50 тестов, 2 набора

Грамматика 15 сценариев без модели: нормализация, числа словами, время и даты, имена контактов, заметки, омофоны, уверенность. Отдельно: ответы «да»/«нет», «не записывай это», отмена последнего действия, громкость, яркость, автоповорот, входящий звонок.

### tools-local — 34 теста, 1 набор

Модель данных, хранилище (интерфейс и Room-реализация), правила срабатывания будильника, планировщик, инструменты будильников, таймеров, напоминаний и заметок, `setAlarmClock`, приёмники будильника и перезагрузки, уведомления.

### tools-system — 52 теста, 2 набора

Фонарик, заряд батареи, громкость, Wi-Fi через Shizuku с запасным путём, яркость, автоповорот, звонок, ответ и сброс входящего. Android-реализации: камера, батарея, аудио, системные настройки, телефония и контакты.

### tools-a11y — 10 тестов, 1 набор

Снимок экрана через службу доступности, проверка на пустой кадр (защищённое окно), сохранение PNG, проверка результата по файлу.

### voice — 9 тестов, 1 набор

Интерфейсы распознавания и синтеза, мост между событиями распознавателя и агентом, обёртки `SpeechRecognizer` и системного TTS.

### app — 51 тест, 3 набора

Сборка реестра и агента, мост разбора в намерения ядра, сводка главного экрана, голосовая петля, контейнер приложения, главный экран «Ореол», экран журнала, экран подтверждения, манифест с разрешениями и приёмниками.

## Чем проверено

Все команды выполнялись на сервере сборки.

1. Тесты всех модулей:

```bat
R:\Android\gradle\current\bin\gradle.bat --console=plain test
```

Вывод: `BUILD SUCCESSFUL in 1m 14s`, `GRADLE_EXIT=0`, `TESTS total=518 failed=0 suites=30`.

| Модуль | Прогонов | Наборов |
| --- | --- | --- |
| core | 106 | 10 |
| nlu | 100 | 4 |
| tools-local | 68 | 2 |
| tools-system | 104 | 4 |
| tools-a11y | 20 | 2 |
| voice | 18 | 2 |
| app | 102 | 6 |

2. Сборка APK:

```bat
R:\Android\gradle\current\bin\gradle.bat --console=plain :app:assembleDebug
```

Вывод: `BUILD SUCCESSFUL in 1m 11s`, `GRADLE_EXIT=0`. Артефакт: `app\build\outputs\apk\debug\app-debug.apk`, 23 430 676 байт, SHA-256 `26C5B960EF67051F30B62E38235F614E9009F3771969567CA2572BAB5AF4FFFF`, `versionName='0.1.0-block1'`, `targetSdkVersion:'35'`.

3. Классы в dex. Приложение multi-dex, 15 файлов `classes*.dex`. Найдены:

| Класс | Где |
| --- | --- |
| `net.jarvis.agent.assistant.AssistantController` | classes12.dex, classes13.dex |
| `net.jarvis.agent.core.Agent` | classes7.dex, classes11.dex, classes12.dex, classes13.dex |
| `net.jarvis.agent.nlu.Nlu` | classes7.dex, classes12.dex, classes13.dex |
| `net.jarvis.agent.tools.system.FlashlightTool` | classes2.dex, classes11.dex |
| `net.jarvis.agent.tools.local.NoteCreateTool` | classes8.dex, classes11.dex |
| `net.jarvis.agent.tools.a11y.ScreenshotTool` | classes6.dex, classes11.dex |
| `net.jarvis.agent.voice.android.AndroidSpeechRecognizer` | classes3.dex, classes12.dex |
| `net.jarvis.agent.ui.MainScreenKt` | classes10.dex, classes12.dex |
| `net.jarvis.agent.tools.local.db.JarvisDatabase_Impl` | classes4.dex |

4. Манифест в APK (`aapt2 dump xmltree`): `JarvisApp`, `JarvisAccessibilityService` с `BIND_ACCESSIBILITY_SERVICE`, `JarvisAlarmReceiver`, `BootReceiver`. Разрешения (`aapt2 dump permissions`): RECORD_AUDIO, POST_NOTIFICATIONS, CAMERA, CALL_PHONE, READ_CONTACTS, READ_PHONE_STATE, ANSWER_PHONE_CALLS, READ_CALL_LOG, ACCESS_WIFI_STATE, ACCESS_NETWORK_STATE, WRITE_SETTINGS, RECEIVE_BOOT_COMPLETED, `moe.shizuku.manager.permission.API_V23`.

5. Рабочее дерево чистое: `git status --short` пуст после коммитов.

## 15 сценариев

Путь «фраза → разбор → гейт → исполнитель → проверка → журнал → ответ» проверяется в `app/src/test/kotlin/net/jarvis/agent/ScenariosTest.kt` на настоящих ядре, разборе и локальных инструментах; системные инструменты и снимок экрана — на двойниках.

| № | Фраза | Уровень | Разбор (nlu) | Сквозной тест (app) |
| --- | --- | --- | --- | --- |
| 1 | Поставь будильник на 8:25 | 1 | allFifteenScenarios…, alarmCreateReadsTime, alarmCreateReadsTimeFromWords | scenario01AlarmAt825 |
| 2 | Покажи мои будильники | 0 | allFifteenScenarios… | scenario02ShowAlarms |
| 3 | Отключи будильник на завтра | 1 | allFifteenScenarios…, alarmDisableTomorrowUsesDate | scenario03DisableAlarmForTomorrow |
| 4 | Таймер на 15 минут | 1 | allFifteenScenarios…, timerCreateReadsDuration, timerCreateReadsDurationFromWords | scenario04TimerFor15Minutes |
| 5 | Отмени таймер | 1 | allFifteenScenarios… | scenario05CancelTimer |
| 6 | Напомни завтра в 10 позвонить маме | 1 | allFifteenScenarios…, reminderReadsDateTimeAndText | scenario06ReminderTomorrowAt10 |
| 7 | Запиши заметку | 1 | allFifteenScenarios…, noteCreateReadsText, noteCreateWithoutTextAsksAgain | scenario07CreateNote, scenario07BareNoteAsksWhatToWrite |
| 8 | Удали заметку | 3 | allFifteenScenarios…, noteDeleteWithoutSelectorHasNoSlots | scenario08DeleteNoteNeedsYes |
| 9 | Позвони маме | 2 | allFifteenScenarios…, callReadsNameAndCanonicalKey | scenario09CallMomCountsDownThenDials, scenario09CallCancelledByWord |
| 10 | Включи / выключи фонарик | 1 | allFifteenScenarios…, flashlightOnAndOff | scenario10FlashlightOnAndOff |
| 11 | Сколько заряда осталось | 0 | allFifteenScenarios…, batteryPhrasesAreRecognised | scenario11BatteryLevel |
| 12 | Включи или выключи Wi-Fi | 1 | allFifteenScenarios…, wifiOnAndOff, homophoneWifiIsRecognised | scenario12WifiOn, scenario12WifiWithoutShizukuSaysSoHonestly |
| 13 | Сделай скриншот того, что на экране | 0 | allFifteenScenarios… | scenario13Screenshot, scenario13ProtectedWindowIsNotInvented |
| 14 | Отмена | 1 | allFifteenScenarios…, cancelWordsBecomeCancelCommand | scenario14CancelStopsPendingConfirmation |
| 15 | Покажи журнал действий агента | 0 | allFifteenScenarios… | scenario15ShowJournal |

Гейт покрыт `GateTest` (17 тестов): уровни по аргументам, подтверждения 3 с и 10 с, отмена, заблокированный экран, низкая уверенность, неизвестный инструмент, нехватка аргументов.

Обязательные по spec §7 проверки: неверное распознавание — `lowConfidenceAsksAgain`, `unknownPhraseAsksAgain`, `distortedPhraseStillWorks`; повтор команды — `repeatedPhraseDoesNotRepeatAction`; сбой проверки результата — `scenario12WifiWithoutShizukuSaysSoHonestly`, `scenario13ProtectedWindowIsNotInvented`, `verifyFailureStopsChain` в ядре.

## Что не проверено

Телефон не подключался. Ниже — что именно осталось непроверенным и как это проверить.

| Что | Как проверить на устройстве |
| --- | --- |
| Установка и запуск | `adb install -r app\build\outputs\apk\debug\app-debug.apk`, затем `adb shell am start -n net.jarvis.agent/.MainActivity` |
| Запрос разрешений при первом запуске | `adb shell dumpsys package net.jarvis.agent` |
| Голос: распознавание и синтез | сказать фразу, удерживая кнопку; `adb logcat -v brief AndroidRuntime:E` |
| Служба доступности | `adb shell settings put secure enabled_accessibility_services net.jarvis.agent/net.jarvis.agent.tools.a11y.android.JarvisAccessibilityService` и `adb shell settings put secure accessibility_enabled 1` |
| Скриншот и пустой кадр | сказать «Сделай скриншот того, что на экране»; `adb shell run-as net.jarvis.agent ls -l files/screenshots` |
| Яркость и автоповорот | `adb shell appops set net.jarvis.agent WRITE_SETTINGS allow` |
| Wi-Fi через Shizuku | запустить Shizuku, запросить права кнопкой «Права Shizuku» на экране; `adb shell cmd wifi status` |
| Срабатывание будильника, таймера, напоминания | `adb shell dumpsys alarm` — и дождаться срабатывания |
| Восстановление после перезагрузки | `adb reboot`, затем `adb shell dumpsys alarm` |
| Фонарик, громкость, заряд | сказать соответствующие фразы |
| Звонок, ответ и сброс | `adb shell dumpsys telecom` |

## Открытые вопросы и риски

1. Весь Android-слой не проверен на устройстве — это главный риск блока. Код собран и покрыт тестами на двойниках, но реальное поведение API не подтверждено.
2. TinyASR не подключён: на сервере сборки нет cmake и Rust, модели около 74 МБ. Распознавание идёт системным движком (ADR-017).
3. Правило «скриншот переписки при непрочитанных → уровень 3» отложено: нужен NotificationListenerService (ADR-019).
4. Удаление заметки не отменяется: у инструмента уровня 3 нет обратного действия, агент честно говорит «Не получилось отменить: …» (ADR-015).
5. Тишина на уровне 2 означает согласие, на уровне 3 — отмену. Расхождение формулировки брифа с диаграммой spec §7 решено в пользу диаграммы (ADR-011).
6. Если распознаватель не отдаёт оценку уверенности, берётся 1.0 (ADR-016). На устройстве не проверено.
7. `acceptRingingCall()` и `endCall()` помечены устаревшими в Android 15 — предупреждения компиляции, поведение на API 30–35 не проверено.
8. Визуальная проверка главного экрана не делалась: телефона нет, рендера нет. Соответствие DESIGN.md подтверждено по коду.
9. Логирования в коде блока 1 нет — при сбое на устройстве диагностика ограничена `logcat`.

## Коммиты блока 1

| Хеш | Сообщение |
| --- | --- |
| `eb7c8aa` | Ядро агента: контракт инструмента, гейт уровней, подтверждения, журнал, идемпотентность и отмена |
| `4e4cab7` | NLU: грамматика 15 сценариев, числа словами, время и даты, омофоны |
| `5f681ca` | Локальные инструменты: Room-хранилище, будильники, таймеры, напоминания, заметки и планировщик |
| `1f43993` | Ядро и разбор: нормализатор имён и команды входящего звонка |
| `314be64` | Системные инструменты: фонарик, заряд, громкость, Wi-Fi, яркость, автоповорот и звонки |
| `93fbe7d` | Скриншот через службу доступности: пустой кадр не выдумываем |
| `cb34a21` | Голос: интерфейсы распознавания и синтеза, обёртки SpeechRecognizer и системного TTS |
| `ddfab7e` | Ядро: окно подтверждения закрывает таймер контроллера, отмена называет причину |
| `5e30beb` | Локальные инструменты: Room доступен потребителю модуля |
| `2dfbc23` | Приложение: сборка ядра, голосовая петля и экраны Ореол |
| `e71bcfa` | Приложение: сквозные тесты 15 сценариев и голосовой петли |
