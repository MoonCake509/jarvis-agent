# Отчёт блока 17 — надёжность звонка, будильника и WhatsApp (1.0.8)

Дата: 31 декабря 2026 (проверки на эмуляторе — до и после полуночи 1 января 2027). Репозиторий `jarvis-agent`, ветка master, база `d1f352a` («Зафиксировать вывод git ls-remote в отчёте блока 15», 1.0.7, versionCode 14). Выпуск: 1.0.8 (versionCode 15), тег `v1.0.8`.

## 1. Что было и что требовалось

По отчёту внешнего аудита 1.0.7 (бриф 17) требовалось исправить восемь пунктов:

1. **Звонок уходит, хотя его отменяют (критично).** Отсчёт стартовал до окончания озвучки вопроса, окно «да» включало чтение вслух, нажатие микрофона не останавливало отсчёт, ошибка распознавания и непонятная фраза оставляли висящее подтверждение, просроченное действие исполнялось позже, а `jarvis_answer yes` без ожидания молчал (F6). Требование: считать время подтверждения с конца озвучки; микрофон, ошибка распознавания и непонятная фраза отменяют ожидание; просроченное не исполняется; проверить все уровни (звонок, «да» на уровень 3, SMS, отмена).
2. **Будильник (критично).** Повторяющийся срабатывал один раз (следующий не ставился); срабатывание было обычным уведомлением с однократным звуком, а не звонком до выключения; после перезагрузки не восстанавливался до разблокировки. Требование: переставлять повтор на следующее срабатывание; звонок (звук по каналу будильника в цикле до действия, экран/полноэкранное уведомление как у системного будильника, без сторонних библиотек); восстановление после перезагрузки без разблокировки; проверка `adb reboot` без разблокировки.
3. **WhatsApp: сообщение уходит не туда (критично).** Чат выбирался по куску имени («елен»): при группе «Подарок для Елены» выше личного чата сообщение уходило в группу с ответом об успехе. Требование: точное совпадение с названием чата; при нескольких совпадениях или частичном — вопрос-выбор; без точного совпадения — не отправлять и честно сказать.
4. **Шифрование резервных копий на сервере слабое.** Все копии шифровались одной XOR-гаммой; нужен AES-GCM со случайным nonce на копию, версия формата и чтение старых копий; тесты: две копии одного содержимого дают разные шифртексты, расшифровка работает, подмена/обрезка обнаруживается.
5. **`http://` работать не должно.** Настройки предлагали `http://192.168…`, но Android (targetSdk 35) блокирует cleartext. Требование: осознанное решение (разрешить cleartext только приватным сетям/хостам через `network_security_config` с предупреждением в UI либо честно запретить `http://` с сообщением «нужен https»), записать в ADR; то, что предлагают настройки, должно работать.
6. **«Не записывай это» не действует для фраз, уходящих в LLM.** Флаг «не записывать» должен действовать на все пути, включая LLM-вызовы и журнал запросов; тест.
7. **В строгом режиме «отмена» просит подтверждения.** Отмена/стоп не должны требовать подтверждения в strict-режиме; тест.
8. **Прочее из аудита 1.0.6.** B4 «Покажи напоминания» → «Не понял»; B7 «Громкость 50»/«Яркость 50» → «Не понял» (длинные формы работали, короткие — нет); B10 повторный таймер создаёт дубль (нет «Уже сделал»); F6 `jarvis_answer yes` без подтверждения молчит; коллизия уведомлений (два будильника → одно уведомление, «Отключить» гасит один); `jarvis_cancel voice` не работает; «Таймеры» → уточнение создать; подтверждение «Удали все заметки» в единственном числе; после force-stop слетает служба доступности.

## 2. Решение (ADR-085…092)

- **ADR-085 (п. 4).** `server/jarvis_server/backup.py`: новые копии пишутся в формате `version: 2`, `cipher: "aes-256-gcm"`; ключ AES-256 — `SHA-256("jarvis-backup:v2:aes-256-gcm:" + JARVIS_BACKUP_KEY)`; случайный 12-байтный nonce на копию в `manifest.json`; AAD `"jarvis-backup:v2:aes-256-gcm:" + nonce`; HMAC-SHA256 и `sha256(payload.bin)` по-прежнему в манифесте; ошибка тега/подмена/обрезка — «тег AES-GCM не совпадает (архив повреждён или подменён)» / HTTP 422 «Целостность архива нарушена…»; старые копии `version 1` (XOR) читаются прежним способом. Добавлена зависимость `cryptography>=42.0`. Коммит `dc1b3db`.
- **ADR-086 (п. 1, F6).** `Speech.speak(text, onDone)` (в `SystemTextToSpeech` — `UtteranceProgressListener`) сообщает конец озвучки; `AssistantController.onPromptSpoken` → `Agent.confirmationPromptFinished(utteranceId)`, окно (3 с — уровень 2, 10 с — уровень 3) отсчитывается с этого момента. Микрофон (`startListening`/`stopVoice`), ошибка распознавания, пустая фраза и `Utterance.NotUnderstood` снимают ожидание подтверждения и уточнения (`Agent.dropWaiting`, журнал «отменено: причина»/«уточнение: причина»); `Utterance.Silence` остаётся сигналом истечения окна (тишина — согласие на уровне 2 и отмена на уровне 3). `stopVoice` снимает ожидания синхронно (работает и для `jarvis_cancel voice`). `answer()` без ожидания отвечает «Не жду подтверждения.» / «Нечего отменять.» и не молчит; `isIdle()` учитывает ожидание подтверждения и уточнения.
- **ADR-087 (п. 6).** Ответ модели пишется в журнал только через `Agent.recordModelReply(utteranceId, phrase, parse, message)`: он тратит флаг «не записывай» (`consumeSilence`) и при запрете не пишет ничего, включая запись «ответ модели». `AssistantController.applyModel` переведён на этот вызов.
- **ADR-088 (п. 7).** В `ToolSpec` добавлен `exemptFromStrict: Boolean = false`; `Gate.decide` в строгом режиме не поднимает уровень для таких инструментов; `AgentCancelTool` (`agent.cancel`) и `AgentStopListeningTool` (`agent.stop_listening`) помечены `exemptFromStrict = true`.
- **ADR-089 (п. 2).** Повторяемость — чистая логика `AlarmFiring`/`AlarmAfterFire`: повторяющийся будильник после срабатывания переставляется на следующее срабатывание, разовый выключается; `JarvisAlarmReceiver.handleAlarm` вызывает `AlarmFiring.persist(recordId, store, scheduler)` в фоне (`goAsync()` + поток). Звонок — foreground-служба `AlarmRingService` типа `mediaPlayback` (`MediaPlayer` в цикле, поток `USAGE_ALARM`, `WAKE_LOCK`) и полноэкранное уведомление (`USE_FULL_SCREEN_INTENT`) с `AlarmRingActivity` (`showWhenLocked`, `turnScreenOn`) и кнопками «Отключить» и «Отложить 10 мин»; «Отложить» создаёт разовый будильник на now + 10 минут (`NotificationActions.ALARM_SNOOZE`). `NotificationHelper.notificationId(kind, recordId, title, text)` делает id уведомлений уникальными (два будильника не склеиваются). До разблокировки — `SystemAlarmScheduler` пишет копию расписания в device-protected хранилище (`DeviceProtectedAlarmCache`, чистый кодек `AlarmCacheCodec`), `BootReceiver` объявлен `directBootAware` и обрабатывает `LOCKED_BOOT_COMPLETED` (из кэша) и `BOOT_COMPLETED` (из Room-базы); при недоступной базе после срабатывания до разблокировки `JarvisAlarmReceiver` переставляет по кэшу. В манифесте: `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `USE_FULL_SCREEN_INTENT`, `WAKE_LOCK`, `directBootAware` у приёмников, службы и activity звонка. `JarvisApp.onCreate` не строит `AppContainer` сразу — контейнер ленивый (`val container: AppContainer by lazy { AppContainer(this) }`), иначе при старте процесса до разблокировки приложение падало на чтении credential-encrypted `SharedPreferences` (найдено на эмуляторе, см. §5). Ограничение: `SCHEDULE_EXACT_ALARM` по-прежнему нужно для точных будильников (при отказе — честный `exactAlarmBlock`); на Android 14+ полноэкранный intent может быть понижен системой — звонок всё равно звучит, уведомление видно.
- **ADR-090 (п. 3).** `tools-a11y/.../WhatsAppChats.kt`: `ChatNames.canonical` (та же каноническая форма, что у NLU `Names`) и `ChatNames.exact` — совпадение по канонической форме слово в слово, `partial` — вхождение; `WhatsAppChats.lookup` по подписям найденных чатов: один точный → `One`, несколько точных или только частичные → `Choose` с вариантами, ничего → `None`. `SkillRunner.openChat` вводит запрос, ждёт результаты (до 6 с, опрос 250 мс, пауза 750 мс) и проверяет, что открытый чат совпадает с выбранным названием. `SkillResult.Ambiguous(question, options, optionIds)` → `ToolResult.clarification` → `PendingClarification` → вопрос-выбор (`AskAgain`), повтор с выбранным названием; при отсутствии — `Failed` «не нашёл чат с точным названием «…» в WhatsApp» без отправки. В 4 WhatsApp-инструмента добавлен необязательный аргумент `id` (1..n), `Skills` передаёт `chosen` в `Step.OpenChat`.
- **ADR-091 (п. 5).** Политика: https всегда; `http://` допустим только для приватных сетей, localhost и домашних имён. Правило — чистая `core/NetworkAddress.kt` (`AddressVerdict`: `Empty`, `Ok`, `Reject(message)`; `check/allowed/isPrivateHost`): `localhost`, `::1`, `*.local`, `*.lan`, `*.home.arpa`, короткое имя без точки, `fe80::/10`, `fc00::/7`, `10/8`, `127/8`, `192.168/16`, `172.16/12`, `169.254/16`, `100.64/10`; иначе `Reject` «Нужен https://: по http:// можно только в домашней сети (192.168…, 10…, 172.16…31…, localhost).». Проверка при сохранении (`SettingsController.saveLlm/saveServer/saveHome` → `Boolean`, поле не сохраняется, ошибка под полем), в UI (`SettingsScreen`: подписи, предупреждение при вводе `http://`, показ ошибок) и в рантайме (`AppServerSettings`, `AppHome`, `AppLlmSettings` — публичный `http://` отклоняется, запрос никуда не уходит). В манифест добавлен `android:networkSecurityConfig="@xml/network_security_config"` с `<base-config cleartextTrafficPermitted="true">` и комментарием, что ограничение реализовано в `NetworkAddress` (`domain-config` не выражает диапазоны приватных IP, а адрес домашнего сервера/HA может меняться по DHCP).
- **ADR-092 (п. 8).** `ReminderListTool` (`reminder.list`, уровень 0, офлайн, только чтение) и `ReminderCommands` («Покажи напоминания», «Какие у меня напоминания», «Список напоминаний», «Мои/Все напоминания», «Напоминания»); `TimerListTool` (`timer.list`, уровень 0, офлайн) и `Nlu.matchTimer` («Таймеры», «Покажи таймеры», «Мои/Какие таймеры», «Список таймеров»; «Таймер» без числа по-прежнему уточняет длительность). `ListCommands` не считает «напоминаний/напоминания/таймеров/таймеры» пользовательскими списками; `knownFirstWords` пополнен «таймеры». В `Nlu.kt` у `volumePercent`/`brightnessPercent` глагол необязателен («Громкость 50», «Громкость на 50», «Громкость 50 процентов», «Громкость музыки на 30», «Яркость 50», «Яркость на 40», «Яркость до 30 процентов»). `VolumeController.quantized(stream, percent)` (в `AndroidVolumeController` повторяет шаг `setPercent`), `VolumeTool.verify` сравнивает фактический процент с `quantized(target)` с допуском 1 — «Громкость 50» (4/7) и «…музыки на 30» (5/15) подтверждаются без ложной «проверка не прошла». `TimerCreateTool` при уже идущем таймере с той же длительностью и меткой возвращает `ToolResult(ok = true, message = "Таймер на 15 минут уже идёт.", alreadyDone = true)` без второго планирования; `ToolResult.alreadyDone` → `AgentReply.Repeated("Уже сделал: …")` и журнал «повтор: действие не повторялось» без обратного действия в стеке отмены. `NoteDeleteTool.describe`: при `all = true` — «удалить все заметки», с селектором — «удалить заметку про …», иначе — «удалить заметку». Служба доступности после force-stop — ограничение платформы (Android принудительно выключает включённые `AccessibilityService`; программно включить их без `WRITE_SECURE_SETTINGS` нельзя): оставлено честное сообщение «Служба доступности не включена. Включи её в настройках приложения.», без имитации; задокументировано в USER-GUIDE. `BridgeClarificationResolver` при ожидании выбора с `allowAll` считает выбор до правила «новая команда снимает уточнение»: «Все напоминания»/«Все таймеры» остаются ответом «все», а «Покажи напоминания» — новая команда (найдено старым `ClarificationScenarioTest.aggregateAnswersDeleteAllReminders`).

## 3. Краевые случаи и выбор

| Случай | Решение |
| --- | --- |
| Окно подтверждения при длинной озвучке | Отсчёт начинается с колбэка `onDone` TTS (`onDone`/`onError`), а не с показа вопроса; длинная SMS успевает подтвердиться |
| «да»/«нет» без ожидания (F6) | `answer()` отвечает «Не жду подтверждения.» / «Нечего отменять.», ответ показывается и озвучивается (на эмуляторе: `jarvis_answer yes` → «Не жду подтверждения.») |
| Микрофон/ошибка распознавания/непонятная фраза при ожидании | Ожидание снимается (`dropWaiting`), журнал «отменено: причина»; просроченное и брошенное действие не исполняется от чужой фразы, ответа или таймера |
| Тишина в окне | `Utterance.Silence` — сигнал истечения окна: на уровне 2 — согласие, на уровне 3 — отмена (как раньше), но не подтверждение просроченного |
| «Не записывай это» + фраза в LLM | `Agent.recordModelReply` тратит флаг и не пишет ни фразу, ни «ответ модели»; сама фраза «Не записывай это» остаётся в журнале |
| Strict-режим | `agent.cancel`/`agent.stop_listening` с `exemptFromStrict` → `Act` без подтверждения; остальные лёгкие действия по-прежнему через отсчёт |
| Повторяющийся будильник | После срабатывания переставляется на следующее срабатывание (маска дней или пропуск дня); разовый выключается и снимается с расписания |
| Два будильника одновременно | Уникальные id уведомлений по записи (`NotificationHelper.notificationId`); «Отключить»/«Отложить 10 мин» адресные (extras `id`/`notificationId`) |
| Перезагрузка с PIN без разблокировки | `directBootAware` + `LOCKED_BOOT_COMPLETED` + device-protected кэш расписания; `JarvisApp` не строит `AppContainer` в `onCreate` (ленивый), поэтому процесс до разблокировки не падает на CE-`SharedPreferences` |
| Срабатывание будильника до разблокировки | `JarvisAlarmReceiver` переставляет повтор/снимает разовый по кэшу, если база недоступна (на эмуляторе повтор переставлен на 2027-01-02 00:09 до разблокировки) |
| Android 14+ не дал полноэкранный intent | Звонок всё равно звучит, уведомление с кнопками видно; имитации нет (ADR-089) |
| WhatsApp: один точный чат | Открывается он, даже если группа с похожим названием стоит выше (проверено JVM-тестами) |
| WhatsApp: несколько точных/только частичные | `SkillResult.Ambiguous` → уточнение-выбор с перечислением вариантов; выбор голосом/номером повторяет команду с выбранным названием |
| WhatsApp: нет совпадения | `Failed` «не нашёл чат с точным названием «…» в WhatsApp», отправка не выполняется |
| `http://` в настройках | Приватный адрес/localhost/домашнее имя — сохраняется (с предупреждением в UI), публичный — не сохраняется, сообщение «Нужен https://…»; уже сохранённый публичный http в рантайме не используется |
| Резервные копии | Новые — только v2 AES-256-GCM; старые v1 читаются; подмена/обрезка — ошибка тега; неверный ключ — ошибка HMAC |
| «Таймеры»/«Все напоминания» при выборе | Выбор «все» остаётся выбором; «Покажи напоминания»/«Покажи все напоминания» — новая команда списка |
| Повторный таймер (B10) | Ответ «Таймер на 15 минут уже идёт.» → «Уже сделал: …», журнал «повтор: действие не повторялось», дубль не создаётся |
| «Удали все заметки» | Подтверждение «удалить все заметки» (множественное число) |
| Служба доступности после force-stop | Ограничение платформы: автозапуск невозможен без `WRITE_SECURE_SETTINGS`; честное сообщение и инструкция в USER-GUIDE |

## 4. Тесты (JVM, без устройства)

64 новых теста (каждый в debug- и release-варианте):

- `AgentExpireTest` (6) — просроченное подтверждение не исполняется от ответа, чужой фразы, таймера и т. д.;
- `AssistantControllerTest` (+7) — `countdownStartsOnlyAfterPromptIsSpoken`, `microphonePressCancelsCountdownConfirmation`, `recognitionProblemCancelsPendingConfirmation`, `unclearPhraseCancelsPendingConfirmation`, `stopVoiceCancelsCountdownWithoutAction`, `answerWithoutPendingConfirmationIsReported`, `doNotRecordThisSkipsPhraseAnsweredByModel`;
- `AgentTest` (+1) — `silenceJournalSkipsModelAnswer`; `GateStrictModeTest` (+1) — `cancelDoesNotAskConfirmationInStrictMode`;
- `AlarmFiringTest` (6) — `dailyRepeatingAlarmReschedulesAfterFire`, `weekdayRepeatingAlarmReschedulesAfterFire`, `oneShotAlarmDisablesAfterFire`, `disabledOrMissingAlarmIsIgnored`, `bootRestoreSchedulesOnlyEnabledFutureAlarms`, `cacheCodecRoundTripKeepsAlarm`;
- `NotificationActionsTest` (+3) — `notificationIdIsUniquePerRecord`, `alarmSnoozeSchedulesOneShotTenMinutesFromNow`, `alarmSnoozeRollsBackWhenSchedulerRefuses`;
- `AlarmBootContractTest` (5) — `bootReceiverRunsBeforeUnlock`, `alarmReceiversAndRingServiceAreDirectBootAware`, `alarmRingActivityShowsOverLockScreen`, `appContainerIsLazyForDirectBoot`, `manifestDeclaresAlarmRingPermissions`;
- `SkillsTest` (+6) — точный чат выше группы, частичные → вопрос, несколько точных → вопрос, выбор варианта открывает его, нет совпадения → отказ без отправки, `ChatNames`;
- `Stage3AppTest` (+2) — `whatsappExactChatWinsWhenGroupIsAbove`, `whatsappPartialMatchAsksChoiceAndSendsToChosenChat`;
- `NetworkAddressTest` (5) — `httpsIsAlwaysAllowed`, `httpIsAllowedOnlyForPrivateHosts`, `publicHttpIsRejectedWithHttpsMessage`, `otherSchemesAndGarbageAreRejected`, `blankAddressIsEmpty`;
- `SettingsControllerTest` (+4) — https/приватный http, отказ публичного http для сервера/дома/LLM, приватный/localhost для дома, `AppServerSettings` игнорирует публичный http;
- `AppHomeTest` (+1) — `transportRefusesPublicHttp`; `AddressPolicyContractTest` (2) — `manifestDeclaresNetworkSecurityConfig`, `configAllowsCleartextForAppChecks`;
- `NluAuditFixTest` (5) — короткие и длинные фразы громкости/яркости, списки таймеров и напоминаний с сохранением «Таймер» → уточнение, «геозоны»/«Отложи»/«Отмени»;
- `LocalToolsTest` (+4) — `timerCreateDoesNotDuplicateRunningTimer`, `timerListShowsRunningAndEmpty`, `reminderListShowsActiveInOrder`, `noteDeleteDescribeMatchesPlural`;
- `SystemToolsTest` (+1) — `volumeVerifyAcceptsSystemRounding`;
- `AuditFixAppTest` (5) — списки в сквозном сценарии, повтор таймера → `Repeated` и журнал, «Удали все заметки» → «удалить все заметки», «Громкость 50»/«Яркость 50» и «…40» применяются.

Прежние наборы не ломались; полный прогон и сравнение с 1.0.7 — в §7.

## 5. Проверка на эмуляторе

Эмулятор `emulator-5554` (Android 13, SDK 33, 1080×2400), debug-сборка 1.0.8 (versionCode 15), установлена поверх `adb install -r`; выданы `POST_NOTIFICATIONS`, `FINE_LOCATION`, `RECORD_AUDIO`, `SCHEDULE_EXACT_ALARM` — allow. Журнал читался из `databases/jarvis.db` (таблицы `journal`, `alarms`), состояние — `dumpsys alarm`, `dumpsys activity services`, `dumpsys notification`, шторка и `uiautomator`.

| Сценарий | Что сделано | Результат |
| --- | --- | --- |
| F6: «да» без ожидания | `am start -n net.jarvis.agent/.MainActivity --es jarvis_answer yes` без pending-подтверждения | Журнал: `id=1`, phrase «да», parse «-», decision «ответ без подтверждения», result «Не жду подтверждения.»; повторено на новом процессе (`id=15`) — тот же результат |
| Отмена звонка во время отсчёта | `jarvis_phrase 'Позвони'` → «Кому позвонить?»; `jarvis_phrase '89995550000'` → `call.dial {number=89995550000}` уровень 2 → журнал `id=7` «ожидаю подтверждение» (вопрос «позвонить на номер 89995550000. Скажи «отмена», если передумал.»); через 1,2 с `jarvis_cancel voice` | Журнал `id=8`: «отменено: остановлен голос», «Ожидание снято.»; записей «подтверждение: отсчёт прошёл» и «выполнено call.dial» нет — звонок не набран |
| Повторяющийся будильник: постановка | `jarvis_phrase 'Поставь будильник на каждый день в 23:56'` | `alarms`: `id=1`, 23:56, `daysMask=127`, `enabled=1`; `dumpsys alarm` — точное срабатывание 23:56 |
| Повторяющийся будильник: срабатывание и звонок | Ожидание срабатывания, `dumpsys`, шторка | `AlarmRingService` running `isForeground=true` (`foregroundId=-203439832`), канал `jarvis_alarm_ring`, `category=alarm`, `actions=1`, `fullscreenIntent` присутствует; в шторке «Будильник» / «Пора вставать» / кнопка «Отключить» `[168,782][465,909]` |
| Повторяющийся будильник: перепланирование | `dumpsys alarm` после срабатывания | Перепланирован на `2027-01-01 23:56:00.000` (следующий день); `alarms.id=1` остаётся `enabled=1` — будильник не одноразовый |
| Отключение кнопкой в шторке | `input tap 316 845` по «Отключить» | Служба и уведомление исчезли; `alarms.id=1` `enabled=0`; `dumpsys alarm` — `reason=alarm_cancelled` |
| Остановка звонка из adb | `am startservice -n … AlarmRingService -a net.jarvis.agent.action.ALARM_RING_STOP` | `Error: Requires permission not exported from uid 10184` — служба не экспортирована (ожидаемо); остановка только кнопкой/голосом |
| Перезагрузка с PIN: первая попытка (до правки) | `locksettings set-pin 1234`, поставлен повторяющийся будильник, `adb reboot` | Найдено: `State: RUNNING_LOCKED`, в логе `FATAL EXCEPTION … Unable to create application net.jarvis.agent.JarvisApp: java.lang.IllegalStateException: SharedPreferences in credential encrypted storage are not available until after user is unlocked`; будильник не восстановился и не сработал. Исправлено ленивым `container` в `JarvisApp` + тест `appContainerIsLazyForDirectBoot`, debug пересобран (`BUILD SUCCESSFUL` за 55 с), установлен |
| Перезагрузка с PIN: после правки | Будильник `id=3` «на каждый день в 00:09» (`alarms`: 0:09, `daysMask=127`, `enabled=1`); в device-protected кэше `/data/user_de/0/net.jarvis.agent/shared_prefs/jarvis_schedule_cache.xml` есть `alarm_3`; `dumpsys alarm` — 2027-01-01 00:09; `adb reboot` | Boot в 00:07:17, `State: RUNNING_LOCKED` (`Started users [0=RUNNING_LOCKED]`); в 00:09:15 всё ещё `RUNNING_LOCKED`; `AlarmRingService` работает (`isForeground=true`, `foregroundId=-203439830`), уведомление `jarvis_alarm_ring` «Будильник», `category=alarm`, `actions=1`; `dumpsys alarm` до разблокировки — повтор переставлен из кэша на `2027-01-02 00:09:00.000`; FATAL-исключений нет |
| Разблокировка и отключение голосом | Снят PIN (`locksettings clear --old 1234`, `wm dismiss-keyguard`), затем `jarvis_phrase 'Отключи все будильники'` (уровень 2), дали отсчёту пройти; отдельно — `am start … --es jarvis_answer yes` без pending | После входа служба звонка исчезла (процесс перезапущен системой), в БД будильники остались `enabled=1`; журнал: `id=12` «ожидаю подтверждение» (alarm.disable {all=да}) → `id=13` «подтверждение: отсчёт прошёл» → `id=14` «выполнено … Отключил будильников: 2.», `alarms.id=2,3` `enabled=0`, `dumpsys alarm` — `reason=alarm_cancelled`; ответ «да» без ожидания — `id=15` «ответ без подтверждения» / «Не жду подтверждения.» |

## 6. Что не проверялось и почему

- Release-APK 1.0.8 на эмуляторе не устанавливался: проверялась debug-сборка того же кода (versionCode 15); release проверен `aapt2 dump badging` и `apksigner verify --print-certs`.
- Настоящее второе срабатывание через сутки не ожидалось: повторяемость подтверждена `dumpsys alarm` (после срабатывания 23:56 будильник перепланирован на `2027-01-01 23:56`, после срабатывания до разблокировки — на `2027-01-02 00:09`) и JVM-тестами `AlarmFiringTest`.
- WhatsApp на эмуляторе не проверялся (имитация чатов — JVM-тестами `SkillsTest` и сквозным `Stage3AppTest`; WhatsApp на эмуляторе не настроен).
- Живой `http://` до Home Assistant/домашнего сервера не проверялся: проверены чистые `NetworkAddress`, `SettingsController`, `AppHome`, контракт манифеста (`AddressPolicyContractTest`).
- Полный серверный pytest не прогонялся (долгий); менялся только `server/jarvis_server/backup.py`, его тесты и зависимости — `pytest tests/test_backup.py -q`: 20 passed.
- Живой голос и слышимость TTS на эмуляторе не проверялись (ввода речи нет); логика подтверждений и таймеров — JVM-тестами `AgentExpireTest`, `AssistantControllerTest`; на эмуляторе проверены журнал/состояния/`dumpsys`.
- Поведение на телефоне владельца (Honor 200 Pro, Android 14/15) не проверялось; ограничение полноэкранного intent на Android 14+ описано в ADR-089 и RELEASE-NOTES.
- Служба доступности после force-stop не «исправлена» (ограничение платформы) — задокументировано в ADR-092 и USER-GUIDE; на эмуляторе не воспроизводилось.
- Скриншоты в этом блоке не снимались: проверка велась по журналу БД, `dumpsys` и шторке.

## 7. Тесты, сборка и релиз 1.0.8

| Проверка | Результат |
| --- | --- |
| `gradle.bat test --rerun-tasks` (финальный прогон после всех правок) | BUILD SUCCESSFUL за 3 мин 47 с (227 с), 511 задач (511 выполнено); 4556 прогонов, 2278 разных тестов, 220 XML-файлов (110 наборов в debug- и release-вариантах), 0 падений, 0 ошибок, 0 пропусков |
| Повторный полный прогон после коммитов (рабочее дерево = HEAD) | BUILD SUCCESSFUL за 3 мин 15 с, 511 задач (511 выполнено); 4556 прогонов, 2278 разных тестов, 220 XML-файлов, 0 падений, 0 ошибок, 0 пропусков |
| Сравнение с 1.0.7 (блок 15) | было 4428 прогонов / 2214 разных / 208 XML / 104 набора → стало 4556 / 2278 / 220 / 110: +64 теста (каждый в debug- и release-варианте: +128 прогонов, +12 XML-файлов, +6 наборов) |
| `:app:assembleDebug` | после правки ленивого контейнера — BUILD SUCCESSFUL за 55 с; debug 1.0.8 (versionCode 15) установлен на эмулятор |
| `:app:assembleRelease --console=plain` | BUILD SUCCESSFUL за 1 мин 56 с (116 с), 473 задачи (98 выполнено, 375 актуальны), подпись из `keystore.properties` |
| APK | `releases/jarvis-1.0.8.apk`, 21 625 378 байт, SHA-256 `8EAA265066E9AD12EC5878CAB9A2C02EABCEC14E29423E7692E22EF8D7EC049D`; `releases/jarvis-1.0.8.sha256` — 83 байта, формат sha256sum (хеш в верхнем регистре, два пробела, имя файла, LF), без BOM |
| `aapt2 dump badging` (build-tools 35.0.0) | `net.jarvis.agent`, versionCode 15, versionName 1.0.8, targetSdkVersion 35, compileSdkVersion 35, метка «Джарвис», launchable-activity `net.jarvis.agent.MainActivity`; minSdk 30 — из `app/build.gradle.kts` |
| `apksigner verify --print-certs` | код 0; DN `CN=Jarvis Release, OU=Owner, O=Jarvis, C=RU`; SHA-256 сертификата `c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae` — тот же ключ, что у 1.0.0–1.0.7 |
| Серверный pytest | `python -m pytest tests/test_backup.py -q --no-header -p no:warnings` — 20 passed |
| ADR | ADR-001…092; ADR-085…092 — 8 решений блока 17 (`docs/ADR.md`) |
| Коммиты блока | `dc1b3db` (AES-GCM), `e9dfb56` (подтверждения/отмена/LLM), `69a3c06` (будильник), `1fa1881` (WhatsApp), `174a733` (http), `705bf42` (п. 8), `2b74d74` (документация и версия), `20179db` (релиз); коммит отчёта и тег — в §8 |
| Заметки к релизу | `releases/RELEASE-NOTES.md` — раздел «# Джарвис 1.0.8» в начале файла (в коммите `20179db`), 58 835 байт, LF, без BOM |
| Новые файлы | `app/src/main/res/xml/network_security_config.xml`, `core/src/main/kotlin/net/jarvis/agent/core/NetworkAddress.kt`, `tools-a11y/src/main/kotlin/net/jarvis/agent/tools/a11y/WhatsAppChats.kt`, `tools-local/src/main/kotlin/net/jarvis/agent/tools/local/AlarmFiring.kt`, `tools-local/src/main/kotlin/net/jarvis/agent/tools/local/android/AlarmRing.kt`, `tools-local/src/main/kotlin/net/jarvis/agent/tools/local/android/DeviceProtectedAlarmCache.kt`, тесты `core/…/NetworkAddressTest.kt`, `nlu/…/NluAuditFixTest.kt`, `tools-local/…/AlarmFiringTest.kt`, `app/…/AlarmBootContractTest.kt`, `app/…/AddressPolicyContractTest.kt`, `app/…/AuditFixAppTest.kt`, `releases/jarvis-1.0.8.apk`, `releases/jarvis-1.0.8.sha256`, `REPORT-17.md`; изменены `Agent.kt`, `Tool.kt`, `Gate.kt`, `AgentCancelTool.kt`, `AgentVoiceTools.kt`, `Speech.kt`, `SystemTextToSpeech.kt`, `AssistantController.kt`, `JarvisApp.kt`, `AndroidManifest.xml`, `BridgeClarificationResolver.kt`, `Assembly.kt`, `AppHome.kt`, `AppServerSettings.kt`, `AppLlmSettings.kt`, `SettingsController.kt`, `SettingsScreen.kt`, `Nlu.kt`, `ListCommands.kt`, `ReminderCommands.kt`, `Skill.kt`, `SkillRunner.kt`, `SkillTools.kt`, `Skills.kt`, `NoteTools.kt`, `NotificationActions.kt`, `ReminderTools.kt`, `TimerTools.kt`, `NotificationHelper.kt`, `Receivers.kt`, `SystemAlarmScheduler.kt`, `Ports.kt`, `SystemTools.kt`, `AndroidSystemControllers.kt`, тесты (кроме новых), `app/build.gradle.kts`, `docs/{ADR.md, CHANGELOG.md, COMMANDS.md, SECURITY.md, USER-GUIDE.md}`, `releases/RELEASE-NOTES.md`; токенов и путей сервера в репозитории нет; окончания строк LF, BOM нет |

## 8. Коммиты, тег и GitHub

| Хэш | Сообщение |
| --- | --- |
| `dc1b3db` | Перевести шифрование резервных копий на AES-256-GCM с версией формата 2 |
| `e9dfb56` | Поправить ожидание подтверждения, отмену в строгом режиме и журнал ответов модели |
| `69a3c06` | Сделать будильник повторяющимся, звонящим до отключения и восстанавливаемым до разблокировки |
| `1fa1881` | Выбирать чат WhatsApp по точному названию и спрашивать при неоднозначности |
| `174a733` | Разрешить http только приватным сетям с проверкой в настройках и при запросах |
| `705bf42` | Поправить списки, короткие фразы, дубль таймера и уточнение «все» |
| `2b74d74` | Обновить документацию и версию к 1.0.8 |
| `20179db` | Собрать релиз 1.0.8 |
| `4ff2ca3` | Добавить отчёт блока 17 |

База — `d1f352a` (main на GitHub до пуша). Тег `v1.0.8` — аннотированный, на коммите с этим отчётом. Пуш — `git push master:main --tags` (ветка `master` в `main` и тег `v1.0.8`). Токен GitHub на сервере сборки по-прежнему недействителен (401 Bad credentials), поэтому с сервера пуш не выполнялся: на сервере собран `git bundle` новых объектов (`d1f352a..master`), bundle перенесён на машину владельца, оттуда через Git Credential Manager (учётная запись `MoonCake509`, право push) объекты отправлены в `MoonCake509/jarvis-agent`. Первым пушем отправлены коммиты `dc1b3db`…`20179db` (`main d1f352a..20179db`), затем — коммит с этим отчётом и тег `v1.0.8`. Секрет не покидал машину владельца и в репозиторий не попал.

Репозиторий `MoonCake509/jarvis-agent` публичный. До пуша `main` был на `d1f352a` («Зафиксировать вывод git ls-remote в отчёте блока 15»), теги `v1.0.0`–`v1.0.7`.

Коммит с отчётом — `4ff2ca3ca75a7a4b147b2a2eed67934832bce31b` («Добавить отчёт блока 17»), аннотированный тег `v1.0.8` — объект `5a37aa03a8fd7ba9e89423510dfebd423fb33da5` на этом коммите.

Вывод `git ls-remote` сразу после пуша `4ff2ca3` и тега `v1.0.8`:

```
4ff2ca3ca75a7a4b147b2a2eed67934832bce31b	HEAD
4ff2ca3ca75a7a4b147b2a2eed67934832bce31b	refs/heads/main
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
def393eb672fc60970413c695b2479c9fb9280d9	refs/tags/v1.0.6
e455599ff8664889f6b73ba5fdfb919b21d2d93d	refs/tags/v1.0.6^{}
f526d30770f35f166ea0b9ab3e022bf4114cfd17	refs/tags/v1.0.7
5c35f0af9912423b5e347ea75c179cfb9d0c459c	refs/tags/v1.0.7^{}
5a37aa03a8fd7ba9e89423510dfebd423fb33da5	refs/tags/v1.0.8
4ff2ca3ca75a7a4b147b2a2eed67934832bce31b	refs/tags/v1.0.8^{}
```

Отдельным коммитом после `4ff2ca3` в отчёт внесены фактические хэши и этот вывод; на GitHub `main` идёт впереди тега `v1.0.8`, тег остаётся на коммите с отчётом (`4ff2ca3`).
