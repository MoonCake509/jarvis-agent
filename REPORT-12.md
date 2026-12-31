# Отчёт блока 12 — «удали все напоминания» и выбор из уточнения

Дата: 31 декабря 2026. Репозиторий `jarvis-agent`, ветка master, база `7e320c9` («Зафиксировать вывод git ls-remote в отчёте блока 11»), версия 1.0.4 (versionCode 11). Выпуск: 1.0.5 (versionCode 12), тег `v1.0.5`.

## 1. Что было и что требовалось

На телефоне владельца — два напоминания с одинаковым текстом «позвонить маме». Фраза «удали все напоминания» вела себя неверно: агент спрашивал «Какое напоминание отменить? Есть: позвонить маме; позвонить маме.», а на ответ «удали оба» говорил «Не понял. Повтори, пожалуйста.».

Причины в коде:

- `nlu/.../ReminderCommands.kt`: регулярное выражение `cancel` ловило «все», но не захватывало его в группу и не клало в слот — `reminder.cancel` уходил без признака «все»; в `ReminderCancelTool` аргумента `all` не было.
- Уточнение-выбор из инструмента (`Clarifiable`) ядро не запоминало как ожидание: `Gate.decide` возвращал `GateDecision.AskAgain` без вариантов, `Agent` просто отвечал вопросом, и на следующей фразе ожидания уже не было. `PendingClarification` тоже не нёс варианты.
- Опции вопроса были только текстами записей (у двух одинаковых напоминаний совпадали); ответа «оба/все», выбора по номеру или по тексту не было.

Требовалось (бриф 12, шаги 1–4): флаг `all` из NLU → `reminder.cancel`; запоминание уточнения-выбора из `Clarifiable`; ответы «оба/все», «первое/второе/1/2», совпадение по тексту; различимые опции (время, нумерация); честный переспрос вместо «Не понял»; релиз 1.0.5 (versionCode 12) с ADR-082, CHANGELOG, USER-GUIDE, REPORT-12, тегом `v1.0.5`, пушем и проверкой на эмуляторе.

## 2. Решение (ADR-082)

- NLU (`nlu/.../ReminderCommands.kt`): `cancel = Regex("^(?:отмени|убери|удали|сотри)\\s+(все\\s+)?напоминани(?:я|е|ю|й)$")`; при «все» — `Slot.Flag("all", true)`, без «все» слота нет (как раньше).
- `ReminderCancelTool(store, scheduler, clock = SystemClock)`: необязательный аргумент `all` (FLAG), уровень прежний (1). При `all = true` удаляются все невыполненные напоминания без уточнения, ответ «Отменил напоминаний: N.», при отсутствии — «Напоминаний нет.». Без `all` при одном — «Напоминание отменено: …», при нескольких — уточнение.
- `core/.../Tool.kt`: `Clarification(question, options = emptyList(), optionIds: List<Long> = emptyList(), allowAll: Boolean = false)`. `GateDecision.AskAgain` и `PendingClarification` несут те же поля; `Clarifiable`-уточнение их передаёт.
- `core/.../Agent.kt`: в `runSteps` при `AskAgain`, если `pending == null` и есть `optionIds` или `allowAll`, сохраняется ожидание `PendingClarification(intent, missing = listOf("выбор"), utteranceId исходной команды, question, startedAtMillis, options, optionIds, allowAll)` — окно 60 секунд. Вопросы без записей (калькулятор, «Кому позвонить?», настройки/громкость) ожиданием не становятся — поведение прежнее.
- `app/.../bridge/BridgeClarificationResolver.kt`: сначала проверяется новая полная команда (`Command` и фраза не инфинитив) — она снимает ожидание (`NewCommand`); затем для ожидания-выбора `ClarificationParser.choose(phrase, options, optionIds, allowAll)` → `ChoiceFill.All` → `args.with("all", ArgValue.Flag(true))`; `ChoiceFill.One(id)` → `args.with("id", ArgValue.Number(id))`; иначе `Rejected(pending.question)` — переспрос того же вопроса. Выбранный вариант исполняется обычным путём гейта (`Filled` → `runSteps`).
- `nlu/.../Clarification.kt`: `ChoiceFill` (`All`, `One(id)`) и `ClarificationParser.choose`: агрегаты «оба/обе/все/все они/оба/все + существительное» и то же с глаголом («удали оба») → `All` при `allowAll`; порядковые «первый…десятый», цифры, «номер N» → `One(id)`; совпадение по тексту — все значимые слова фразы (без служебных, в `choiceServiceWords` добавлены предлоги `в, во, на, за, к, с, у, по`) должны быть подстроками подписи (регистр и «ё» не важны), и подходить должен ровно один вариант. Неоднозначно или вне списка — `null`.
- Различимость опций: новый `tools-local/.../ChoiceLabels.kt` (`distinct`): если среди подписей есть повторы, нумеруются все — «1) …», «2) …». Напоминания подписываются текстом и временем (`"${text} — ${TimeFormat.dateTime(moment, now)}"`, напр. «позвонить маме — сегодня в 11:14»), заметки — текстом и временем создания (если `createdAtMillis > 0`), будильники — временем, таймеры — длительностью, задачи — текстом.
- `optionIds` и `allowAll` добавлены в вопросы `ReminderCancelTool`, `NoteDeleteTool`, `NoteAppendTool`, `AlarmDisableTool`, `AlarmRemoveTool`, `TimerCancelTool`, `TaskDoneTool`, `TaskRescheduleTool`, `TaskDeleteTool`; `allowAll = true` у `reminder.cancel`, `note.delete`, `alarm.disable`, `alarm.remove`, `timer.cancel`. Конструкторы обновлены в `Assembly.kt` и `NotificationActions.kt` (передаются `clock`).

## 3. Краевые случаи и выбор

| Случай | Решение |
| --- | --- |
| Вопрос инструмента без id вариантов и без `allowAll` | Ожиданием не становится; поведение прежнее |
| Новая полная команда во время выбора («Позвони маме», «Покажи будильники», «Удали все напоминания») | Исполняется как новая команда, ожидание сбрасывается |
| «Отмена» во время выбора | `agent.cancel`: «Отменил. Ничего не делаю.», ожидание сбрасывается |
| Окно 60 секунд истекло | Ожидание забывается (JVM-тест `timeoutForgetsReminderChoice`) |
| Ответ не найден или подходит несколько вариантов | `Rejected(question)` — агент повторяет тот же вопрос, в БД ничего не меняется |
| «Удали все напоминания» при 0 записей | «Напоминаний нет.» |
| «Удали все напоминания» при 1 записи | «Отменил напоминаний: 1.» |
| «Удали напоминание» без «все» при 1 записи | «Напоминание отменено: …» |

## 4. Тесты (JVM, без устройства)

24 новых теста:

- `nlu/.../NluStage1bTest.kt`: `reminderCancelReadsAllFlag` (все глаголы и формы с «все» и без) — 1.
- `nlu/.../ClarificationParserTest.kt`: `choosesAllOptionsOnAggregateWords`, `choosesOptionByOrdinalAndNumber`, `choosesOptionByTextMatch`, `ambiguousTextMatchIsNotGuessed`, `chooseWithoutIdsDoesNotGuess` — 5.
- `core/.../ClarificationStateTest.kt`: `toolChoiceIsRememberedForNextPhrase`, `toolChoiceWithoutIdsIsNotRemembered` — 2.
- `tools-local/.../LocalToolsTest.kt`: `reminderCancelAllMarksEverythingDone`, `reminderCancelAllWithNoneSaysNoReminders`, `reminderCancelClarifiesWithTimeAndNumbersIdentical`, `reminderCancelClarifiesDifferentTimesWithoutNumbers`, `noteDeleteNumbersIdenticalTextsAndCarriesIds` — 5.
- `app/.../ClarificationScenarioTest.kt`: `deleteAllRemindersRemovesWithoutQuestion`, `deleteAllRemindersWithNoneIsHonest`, `identicalRemindersAskWithDistinctOptionsAndAggregateDeletesBoth`, `aggregateAnswersDeleteAllReminders`, `firstChoiceDeletesFirstReminder`, `secondNumberChoiceDeletesSecondReminder`, `textMatchDeletesSingleMatchingReminder`, `unknownTextAsksAgainInsteadOfNotUnderstood`, `cancelDropsReminderChoice`, `timeoutForgetsReminderChoice`, `newCommandDropsReminderChoice` — 11.

Целевой прогон `:nlu:test :core:test :tools-local:test :app:testDebugUnitTest` — BUILD SUCCESSFUL за 1 мин 19 с.

`gradle.bat test --rerun-tasks`: BUILD SUCCESSFUL за 3 мин 27 с, 511 задач (511 выполнено); 4348 прогонов, 2174 разных теста, 198 XML-файлов, 99 наборов, 0 падений, 0 ошибок, 0 пропусков.

## 5. Проверка на эмуляторе

Эмулятор `emulator-5554` (Android 13). Установлена debug-сборка 1.0.5 (versionCode 12): `adb install -r app-debug.apk` (поверх предыдущей), 16 `pm grant` + `appops set net.jarvis.agent WRITE_SETTINGS allow` + `appops set net.jarvis.agent SCHEDULE_EXACT_ALARM allow` + `cmd notification allow_listener`, как в `tools/emulator-acceptance.ps1`; `am force-stop` и запуск `MainActivity`. Фразы подавались отладочным входом (`am start … --es jarvis_phrase '…'`, только debug). Ответы снимались из `logcat` (`Jarvis.agent` выводит «выполнено …: <ответ>») и `uiautomator dump` экрана приложения; БД — через `run-as net.jarvis.agent`, `adb pull` файлов `jarvis.db`/`-wal`/`-shm` и `sqlite3` из Python.

| Сценарий | Что сделано | Результат |
| --- | --- | --- |
| «Удали все напоминания» | В БД было 2 невыполненных старых напоминания (id 2, 3) → «Удали все напоминания» | «Отменил напоминаний: 2.»; id 2, 3 → `done=1`, вопроса нет |
| Два одинаковых → «Удали все напоминания» | «Напомни завтра в 10 позвонить маме» ×2 → id 4, 5 («Напомню завтра в 10:00: позвонить маме.») → «Удали все напоминания» | «Отменил напоминаний: 2.»; id 4, 5 → `done=1` |
| Два одинаковых → вопрос → «Удали оба» | id 6, 7 → «Удали напоминание» → «Удали оба» | «Отменил напоминаний: 2.»; id 6, 7 → `done=1` |
| Два одинаковых → вопрос → «Удали первое» | id 8, 9 → «Удали напоминание» → «Удали первое» | «Напоминание отменено: позвонить маме.»; id 8 → `done=1`, id 9 → `done=0` |
| Разные напоминания → «Удали про хлеб» | id 10 («позвонить маме», завтра 10:00) и id 11 («купить хлеб», завтра 11:00) → «Удали напоминание» → «Удали про хлеб» | «Напоминание отменено: купить хлеб.»; id 11 → `done=1`, id 10 → `done=0` |
| Текст вопроса и нумерация (UI) | id 15, 16 (одинаковые) → «Удали напоминание» → `uiautomator dump` экрана приложения | «Какое напоминание отменить? Есть: 1) позвонить маме — завтра в 10:00; 2) позвонить маме — завтра в 10:00.» |
| «Отмена» во время выбора | После вопроса из предыдущего сценария → «Отмена» → затем «Удали все напоминания» | «Отменил. Ничего не делаю.» (`agent.cancel`); затем «Отменил напоминаний: 2.», id 15, 16 → `done=1` |
| Разные напоминания: вопрос, непонятный ответ, выбор по номеру | id 17 («позвонить маме», 10:00), id 18 («купить хлеб», 11:00) → «Удали напоминание» (UI: «Какое напоминание отменить? Есть: позвонить маме — завтра в 10:00; купить хлеб — завтра в 11:00.») → «Удали слона» → «Удали второе» → «Удали все напоминания» | На «Удали слона» повторён тот же вопрос (не «Не понял»), БД не изменилась; «Удали второе» → «Напоминание отменено: купить хлеб.» (id 18 → `done=1`); «Удали все напоминания» → «Отменил напоминаний: 1.» (id 17 → `done=1`) |

Итог: в БД 18 напоминаний (id 1–18), у всех `done=1`.

## 6. Что не проверялось и почему

- Реальный телефон (Honor 200 Pro) не подключён: на эмуляторе проверены сценарии напоминаний; на устройстве владельца — по «Что проверить на устройстве» в `releases/RELEASE-NOTES.md`.
- Release-APK 1.0.5 на эмуляторе не устанавливался (проверялась debug-сборка с тем же кодом; release проверен `aapt2` и `apksigner`).
- Истечение 60-секундного окна ожидания на эмуляторе не ждали — покрыто JVM-тестом `timeoutForgetsReminderChoice`; сброс выбора новой командой проверен на эмуляторе («Отмена») и JVM-тестами `cancelDropsReminderChoice`, `newCommandDropsReminderChoice`.
- Выбор из уточнений заметок, будильников, таймеров и задач (нумерация, `optionIds`, `allowAll`) проверен JVM-тестами `LocalToolsTest` и `ClarificationScenarioTest`; на эмуляторе проверялись напоминания.

## 7. Тесты, сборка и релиз 1.0.5

| Проверка | Результат |
| --- | --- |
| `gradle.bat test --rerun-tasks` | BUILD SUCCESSFUL за 3 мин 27 с, 511 задач (511 выполнено); 4348 прогонов, 2174 разных теста, 198 файлов отчётов, 99 наборов, 0 падений, 0 ошибок, 0 пропусков |
| Сравнение с 1.0.4 (блок 11) | было 4300 прогонов / 2150 разных / 198 файлов / 99 наборов → стало 4348 / 2174 / 198 / 99: +24 разных теста (`ClarificationScenarioTest` — 11, `ClarificationParserTest` — 5, `LocalToolsTest` — 5, `ClarificationStateTest` — 2, `NluStage1bTest` — 1); каждый тест идёт в debug- и release-варианте, поэтому +48 прогонов |
| Требование брифа (0 падений, ≥ 2132 разных тестов) | выполнено: 2174 разных, 0 падений |
| `:app:assembleRelease --console=plain` | BUILD SUCCESSFUL за 2 мин 09 с; 473 задачи (80 выполнено, 393 актуальны); подпись из `keystore.properties` |
| APK | `releases/jarvis-1.0.5.apk`, 21 501 594 байт, SHA-256 `28F295144989BFA4042657A82E2BDC9C34EF8A68F2126B7DF11E42760669ECA4`; `releases/jarvis-1.0.5.sha256` — 83 байта, формат sha256sum (хеш в верхнем регистре, два пробела, имя файла, LF) |
| `aapt2 dump badging` (build-tools 35.0.0) | `net.jarvis.agent`, versionCode 12, versionName 1.0.5, minSdk 30, targetSdk 35, метка «Джарвис», launchable-activity `net.jarvis.agent.MainActivity` |
| `apksigner verify --print-certs` | код 0; CN=Jarvis Release, OU=Owner, O=Jarvis, C=RU; SHA-256 сертификата `c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae` — тот же ключ, что у 1.0.0–1.0.4 |
| ADR | ADR-082 добавлен, нумерация ADR-001…082 без дыр |
| Коммит кода | `26db943` — 21 файл, +687/−37 |
| Новые файлы | `tools-local/.../ChoiceLabels.kt`; изменены `nlu/.../ReminderCommands.kt`, `nlu/.../Clarification.kt`, `core/.../Tool.kt`, `core/.../Gate.kt`, `core/.../Clarification.kt`, `core/.../Agent.kt`, `app/.../bridge/BridgeClarificationResolver.kt`, `app/.../di/Assembly.kt`, `tools-local/.../ReminderTools.kt`, `NoteTools.kt`, `NoteExtraTools.kt`, `AlarmTools.kt`, `TimerTools.kt`, `TaskTools.kt`, `NotificationActions.kt`; тесты пяти файлов; `docs/ADR.md`, `docs/CHANGELOG.md`, `docs/USER-GUIDE.md`, `app/build.gradle.kts`, `releases/RELEASE-NOTES.md`, `releases/jarvis-1.0.5.apk`, `releases/jarvis-1.0.5.sha256`; токенов и путей сервера в репозитории нет; окончания строк LF, BOM нет |

## 8. Коммиты, тег и GitHub

| Хэш | Сообщение |
| --- | --- |
| `26db943` | Починить удаление всех напоминаний и выбор из уточнения |
| `88302be` | Обновить документацию к 1.0.5 |
| `06690a2` | Собрать релиз 1.0.5 |
| — | Добавить отчёт блока 12 (этот файл) |

Тег `v1.0.5` — аннотированный, на коммите с этим отчётом. Пуш — `git push master:main --tags` с сервера сборки; токен передан в заголовке авторизации и в коммит не попадает.

Репозиторий `MoonCake509/jarvis-agent` публичный. До пуша `main` был на `7e320c9`, теги `v1.0.0`–`v1.0.4`. Пуш: `main 7e320c9..21e8a93`, новый тег `v1.0.5`.

Вывод `git ls-remote` сразу после пуша коммита с этим отчётом и тега `v1.0.5`:

```
21e8a93a4d53708f37dbc2397edc7ed139407258	HEAD
21e8a93a4d53708f37dbc2397edc7ed139407258	refs/heads/main
c351d3d4636a95a12fbbd6d381a41133ddf09ffc	refs/tags/v1.0.0
10a792eed13d8bda55d76f2477f883567917dd1c	refs/tags/v1.0.0^{}
43e33c17bd526860b9e0cdda90d4237f9a3e20bb	refs/tags/v1.0.1
c55f5b0d2239acbf12730315e632bc6014417cf5	refs/tags/v1.0.1^{}
461a1b28b47a94ac69fbcb3a23ecf30a4bba89de	refs/tags/v1.0.2
82b0978a65d78fac046e08c552bfaa5c8f730111	refs/tags/v1.0.2^{}
fe75b9b6209819f0e8c223dcf03020f325429789	refs/tags/v1.0.3
e85eff3ece99a4c2ac1315c2421af8dbecaa77f5	refs/tags/v1.0.3^{}
96b49204fc6d6f08b82a319f39193be11605e201	refs/tags/v1.0.4
bb810c2e198b7b80aaae1b75c295045dc648cc55	refs/tags/v1.0.4^{}
6672d414e742db2a4fc9b78d73112d539817d7e6	refs/tags/v1.0.5
21e8a93a4d53708f37dbc2397edc7ed139407258	refs/tags/v1.0.5^{}
```

На момент пуша `main` и тег `v1.0.5` указывали на коммит с этим отчётом (`21e8a93`). Вывод `git ls-remote` добавлен в отчёт отдельным коммитом уже после пуша, поэтому `main` на GitHub впереди тега; тег `v1.0.5` остался на коммите с отчётом.

