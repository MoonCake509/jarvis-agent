# Отчёт блока 11 — действия в уведомлениях: будильник, таймер, напоминание

Дата: 31 декабря 2026. Репозиторий `jarvis-agent`, ветка master, база `2770b10` («Дополнить отчёт блока 10 таблицей шагов приёмки»), версия 1.0.3 (versionCode 10). Выпуск: 1.0.4 (versionCode 11), тег `v1.0.4`.

## 1. Что было и что требовалось

На устройстве владельца сработавшее напоминание «Напоминание / позвонить маме» висело в шторке без кнопок: его нельзя было ни осмысленно закрыть, ни отметить выполненным. Причина в коде: `NotificationHelper.show` строил уведомление без `addAction`, `JarvisAlarmReceiver.onReceive` только показывал его, а `EXTRA_ID` с id записи в приёмник не доходил, хотя `SystemAlarmScheduler` его кладёт. У будильника и таймера кнопок управления в шторке тоже не было.

Требовалось: кнопки-действия через `PendingIntent` на новый приёмник для будильника («Отключить», при желании «Отложить 5 мин»), таймера («Отменить таймер») и напоминания («Выполнено», «Отложить 10 мин»); `setOngoing(false)`, свайп без изменений в БД; `goAsync()` + поток; идемпотентность; чистая логика и JVM-тесты; проверка на эмуляторе; релиз 1.0.4 (versionCode 11) с документацией и пушем.

**Находка в коде.** Инструмента `reminder.complete` в проекте нет (упомянут в брифе как существующий): `done = true` ставит `ReminderCancelTool` по `id`. Его и использует кнопка «Выполнено»; новый инструмент ради этого не заводился.

## 2. Решение (ADR-081)

- Чистый класс `tools-local/.../local/NotificationActions.kt` (без Android): `NotificationAction` — коды и подписи кнопок (`ALARM_DISABLE` «Отключить», `TIMER_CANCEL` «Отменить таймер», `REMINDER_DONE` «Выполнено», `REMINDER_SNOOZE` «Отложить 10 мин»); `NotificationKind` — тип срабатывания (`ALARM` / `TIMER` / `REMINDER`: action срабатывания, заголовок, список кнопок); `NotificationTap` — что несёт Intent кнопки; `NotificationActionResult` — `DONE` / `NOOP` / `FAILED`; `NotificationActions(store, scheduler, clock).perform(action, recordId)`.
- Кнопки: будильник — «Отключить» (`alarm.disable` через `AlarmDisableTool`); таймер — «Отменить таймер» (`timer.cancel` через `TimerCancelTool`); напоминание — «Выполнено» (`ReminderCancelTool` с `id`, ставит `done = true`) и «Отложить 10 мин».
- **У будильника только «Отключить».** В модели `Alarm` нет поля «отложить до», правка `hour`/`minute` испортила бы правило и повторы, а временный перенос одним срабатыванием без нового поля схемы и нового API планировщика не переживёт перезагрузку и не будет виден в `alarm.list`. Бриф допускал вариант «просто Отключить» — он выбран и записан в ADR-081.
- «Отложить 10 мин»: `triggerAtMillis = now + 10 мин` от момента нажатия (не сдвиг старого срока: `ReminderSnoozeTool` сдвигает от прежнего `triggerAtMillis`, и у давно висящего уведомления новый срок оказался бы в прошлом); `cancelReminder` + `scheduleReminder`; при отказе планировщика запись откатывается, итог `FAILED`.
- Intent кнопки: action — `NotificationAction.wire` (`net.jarvis.agent.action.ALARM_DISABLE` и т.п.), extras — `id` (id записи) и `notificationId` (прежний `(title + text).hashCode()`); `requestCode = action.wire.hashCode() + id`. Строки action'ов срабатываний, имя extra `id` и заголовки «Будильник» / «Таймер» / «Напоминание» общие у `SystemAlarmScheduler` и `NotificationKind` (значения прежние: `net.jarvis.agent.ALARM|TIMER|REMINDER`, `id`).
- `NotificationHelper.show(context, title, text, kind = null, recordId = -1)`: для каждого типа добавляет `Notification.Action` (`Icon.createWithResource` с встроенными `android.R.drawable.*`: `ic_lock_idle_alarm`, `ic_menu_close_clear_cancel`, `ic_menu_agenda`, `ic_menu_recent_history`) с `PendingIntent.getBroadcast(..., FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE)` на новый `NotificationActionReceiver`. `setOngoing(false)`, `setAutoCancel(true)`; `setDeleteIntent` не ставится — свайп базу не меняет.
- `Receivers.kt`: `JarvisAlarmReceiver` определяет тип по action, берёт `EXTRA_ID` и заголовок (запасной — из `NotificationKind`) и передаёт всё в `NotificationHelper.show`. Новый `NotificationActionReceiver`: `parseTap` (action + extras) → `goAsync()` + `Thread` → `JarvisDatabase.build` → `RoomLocalStore` + `SystemAlarmScheduler` → `NotificationActions.perform`; в `finally` — `NotificationManager.cancel(notificationId)` и `pending.finish()`. Неизвестный action/нет `id` — уведомление просто закрывается.
- `app/src/main/AndroidManifest.xml`: `<receiver NotificationActionReceiver android:exported="false" />`.

## 3. Идемпотентность и краевые случаи

| Кнопка / случай | Что выполняется | Повторное нажатие | Запись удалена |
| --- | --- | --- | --- |
| Будильник «Отключить» | `AlarmDisableTool`: `enabled = false`, `cancelAlarm` | `NOOP`: будильник уже выключен | `NOOP` |
| Таймер «Отменить таймер» | `TimerCancelTool`: `active = false`, `cancelTimer` | `NOOP`: таймер уже неактивен | `NOOP` |
| Напоминание «Выполнено» | `ReminderCancelTool`: `done = true`, `cancelReminder` | `NOOP`: уже выполнено | `NOOP` |
| Напоминание «Отложить 10 мин» | `triggerAtMillis = now + 10 мин`, `cancelReminder` + `scheduleReminder`, откат при отказе | `NOOP`: `triggerAtMillis` уже в будущем; выполненное не откладывается | `NOOP` |
| Неизвестный тип срабатывания / неизвестный action | кнопок нет / `parseTap` → null | — | уведомление закрывается |

Уведомление закрывается в `finally` в любом случае, в том числе когда запись уже удалена или действие уже выполнено.

## 4. Тесты (JVM, без устройства)

`tools-local/.../test/.../NotificationActionsTest.kt` — 18 тестов (JUnit 4, `InMemoryLocalStore` + записывающий планировщик с настраиваемым результатом):

- кнопки по типам: `alarmNotificationHasDisableButtonOnly`, `timerNotificationHasCancelButton`, `reminderNotificationHasDoneAndSnoozeButtons`, `triggerActionsMapToKinds` (включая неизвестный action и `null`, совпадение строк с `SystemAlarmScheduler`);
- действия: `alarmDisableTurnsAlarmOff`, `timerCancelDeactivatesTimer`, `reminderDoneMarksDone`, `reminderSnoozeMovesTriggerTenMinutesFromNow` (`triggerAtMillis == now + 600 000`, отмена и перестановка напоминания);
- идемпотентность: `alarmDisableIsIdempotent`, `timerCancelIsIdempotent`, `reminderDoneIsIdempotent`, `reminderSnoozeIsIdempotent`, `snoozeOfDoneReminderIsNoOp`;
- краевые случаи: `missingRecordIsNoOp` (все действия по несуществующему id), `unknownActionIsIgnored`, `snoozeRollsBackWhenSchedulerRefuses` (`NoExactAlarmPermission` → откат `triggerAtMillis`, `FAILED`);
- Intent кнопки: `tapCarriesRecordIdToReceiver` (`id` и `notificationId` доходят до разбора, имена extras совпадают с `SystemAlarmScheduler.EXTRA_ID`), `requestCodeDiffersByActionAndRecord` (уникальность requestCode).

`gradle.bat test --rerun-tasks`: BUILD SUCCESSFUL за 3 мин 14 с, 511 задач; 4300 прогонов, 2150 разных тестов, 198 XML-файлов, 99 наборов, 0 падений, 0 ошибок, 0 пропусков.

## 5. Проверка на эмуляторе

Эмулятор `emulator-5554` (Android 13). Установлена debug-сборка с кодом блока 11 (versionCode 10, versionName 1.0.3 — собрана до подъёма версии): `adb uninstall net.jarvis.agent` (снята release-1.0.3), `adb install -r app-debug.apk`, 16 `pm grant` + `appops set net.jarvis.agent SCHEDULE_EXACT_ALARM allow` + `cmd notification allow_listener`, как в `tools/emulator-acceptance.ps1`. Фразы подавались отладочным входом (`am start … --es jarvis_phrase '…'`, только debug).

| Сценарий | Что сделано | Результат |
| --- | --- | --- |
| Напоминание → «Выполнено» | «Напомни через минуту позвонить маме» → «Напомню сегодня в 11:57: позвонить маме.»; в 11:57 сработало: `dumpsys notification --noredact` — `pkg=net.jarvis.agent … actions=2`, `android.title=String (Напоминание)`, `android.text=String (позвонить маме)`, actions `[0] "Выполнено"`, `[1] "Отложить 10 мин"`; шторка (`cmd statusbar expand-notifications`), `uiautomator dump`: кнопка «Выполнено» `bounds="[147,841][407,967]"`, `input tap 277 904` | уведомлений jarvis: 0; БД reminders: `(1, 'позвонить маме', done=1, triggerAtMillis=1798707450943)` |
| Напоминание → «Отложить 10 мин» | то же напоминание «через минуту» (12:02:05 → сработало 12:03:05), шторка, `uiautomator dump`: кнопка «Отложить 10 мин», `input tap 599 824` | уведомлений jarvis: 0; БД reminders: `(2, 'позвонить маме', done=0, triggerAtMillis=1798708391647)` — это 12:13:12.647, т.е. нажатие (~12:03:12) + 10 минут; `dumpsys alarm`: `RTC_WAKEUP #7: Alarm{… origWhen 1798708391647 … net.jarvis.agent}`, `tag=*walarm*:net.jarvis.agent.REMINDER` |
| Таймер → «Отменить таймер» | «Таймер через минуту» → «Таймер на 1 минуту запущен.» (12:05:44), по срабатыванию: `android.title=String (Таймер)`, actions `[0] "Отменить таймер"`; шторка, `uiautomator dump`, `input tap 331 835` | уведомлений jarvis: 0; TIMER-алярма в `dumpsys alarm` нет; БД timers: `(1, active=0)` |
| Будильник → «Отключить» | «Поставь будильник через минуту» → «Поставил будильник на 12:08.» (12:07:17), по срабатыванию: `android.title=String (Будильник)`, actions `[0] "Отключить"`; шторка, `uiautomator dump`, `input tap 274 835`; затем «Покажи мои будильники» | уведомлений jarvis: 0; ALARM-алярма нет; БД alarms: `(1, enabled=0, 12:08)`; ответ `alarm.list` (уровень 0): «Будильники: 12:08 выключен.» |

Промежуточная заметка: после переустановки на эмуляторе приложение показало системный диалог разрешений и вторая фраза не дошла до агента; после выдачи всех 16 разрешений и `appops` (как в скрипте приёмки) сценарии прошли. БД читалась через `run-as net.jarvis.agent` (файлы `jarvis.db`, `-wal`, `-shm`) и `sqlite3` из Python.

## 6. Что не проверялось и почему

- Реальный телефон (Honor 200 Pro) не подключён: нажатия кнопок проверены на эмуляторе; на устройстве владельца — в «Что проверить на устройстве» RELEASE-NOTES.
- Свайп (dismiss) на эмуляторе отдельно не прокликивался: `setDeleteIntent` не ставится, `PendingIntent` при свайпе не отправляется, поэтому БД при свайпе не меняется по построению; `setOngoing(false)` разрешает свайп.
- Release-APK 1.0.4 на эмуляторе не устанавливался (проверялась debug-сборка с тем же кодом; release проверен `aapt2` и `apksigner`).
- «Отложить 5 мин» для будильника не сделано — ADR-081.

## 7. Тесты, сборка и релиз 1.0.4

| Проверка | Результат |
| --- | --- |
| `:tools-local:test` (после правок кода) | BUILD SUCCESSFUL за 42 с; `NotificationActionsTest`: 18 тестов в debug и release, 0 падений |
| `gradle.bat test --rerun-tasks` | BUILD SUCCESSFUL за 3 мин 14 с, 511 задач (511 выполнено); 4300 прогонов, 2150 разных тестов, 198 файлов отчётов, 99 наборов, 0 падений, 0 ошибок, 0 пропусков |
| Сравнение с 1.0.3 (блок 10) | было 4264 прогона / 2132 разных / 98 наборов / 196 файлов → стало 4300 / 2150 / 99 / 198: +18 разных тестов (`NotificationActionsTest` — 18); каждый тест идёт в debug- и release-варианте, поэтому +36 прогонов, +2 файла, +1 набор |
| Требование брифа (0 падений, ≥ 2132 разных тестов) | выполнено: 2150 разных, 0 падений |
| `:app:assembleRelease --console=plain` | BUILD SUCCESSFUL за 1 мин 38 с; 473 задачи (48 выполнено, 425 актуальны); подпись из `keystore.properties` |
| APK | `releases/jarvis-1.0.4.apk`, 21 485 210 байт, SHA-256 `075BC2F73CA63C87610F6E8F73829D9BD91E0D9816A0B4662CD059174A13269C`; `releases/jarvis-1.0.4.sha256` — 83 байта, формат sha256sum (хеш в верхнем регистре, два пробела, имя файла, LF) |
| `aapt2 dump badging` (build-tools 35.0.0) | `net.jarvis.agent`, versionCode 11, versionName 1.0.4, minSdk 30, targetSdk 35, метка «Джарвис», launchable-activity `net.jarvis.agent.MainActivity` |
| `apksigner verify --print-certs` | код 0; CN=Jarvis Release, OU=Owner, O=Jarvis, C=RU; SHA-256 сертификата `c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae` — тот же ключ, что у 1.0.0–1.0.3 |
| ADR | ADR-081 добавлен, нумерация ADR-001…081 без дыр |
| Новые файлы | `NotificationActions.kt`, `NotificationActionsTest.kt`; изменены `NotificationHelper.kt`, `Receivers.kt`, `SystemAlarmScheduler.kt`, `app/src/main/AndroidManifest.xml`, `docs/ADR.md`, `docs/CHANGELOG.md`, `docs/USER-GUIDE.md`, `app/build.gradle.kts`, `releases/RELEASE-NOTES.md`; токенов и путей сервера в репозитории нет; окончания строк LF, BOM нет |

## 8. Коммиты, тег и GitHub

| Хэш | Сообщение |
| --- | --- |
| `291c5c1` | Добавить кнопки действий в уведомления будильника, таймера и напоминания |
| `1f9ec3a` | Обновить документацию к 1.0.4 |
| `d42e914` | Собрать релиз 1.0.4 |
| — | Добавить отчёт блока 11 (этот файл) |

Тег `v1.0.4` — аннотированный, на коммите с этим отчётом. Пуш — `git push master:main --tags` с сервера сборки; токен передан в заголовке авторизации и в коммит не попадает.

Репозиторий `MoonCake509/jarvis-agent` публичный. До пуша `main` был на `2770b10`, теги `v1.0.0`–`v1.0.3`. Пуш: `main 2770b10..bb810c2`, новый тег `v1.0.4`.

Вывод `git ls-remote` сразу после пуша коммита с этим отчётом и тега `v1.0.4`:

```
bb810c2e198b7b80aaae1b75c295045dc648cc55	HEAD
bb810c2e198b7b80aaae1b75c295045dc648cc55	refs/heads/main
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
```

На момент пуша `main` и тег `v1.0.4` указывали на коммит с этим отчётом (`bb810c2`). Вывод `git ls-remote` добавлен в отчёт отдельным коммитом уже после пуша, поэтому `main` на GitHub впереди тега; тег `v1.0.4` остался на коммите с отчётом.
