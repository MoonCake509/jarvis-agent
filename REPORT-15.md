# Отчёт блока 15 — видимая обратная связь нажатия на виджете «Джарвис — микрофон»

Дата: 31 декабря 2026. Репозиторий `jarvis-agent`, ветка master, база `1c91496` («Зафиксировать вывод git ls-remote в отчёте блока 14», 1.0.6, versionCode 13). Выпуск: 1.0.7 (versionCode 14), тег `v1.0.7`.

## 1. Что было и что требовалось

До блока 15 на домашнем экране был виджет «Джарвис — микрофон» 1 × 1 (ADR-083): клик — `PendingIntent.getActivity` на прозрачную `VoiceCaptureActivity`, которая запускала голосовой захват и закрывалась после ответа. Пока шёл захват, на домашнем экране ничего не менялось — по плитке нельзя было понять, сработало ли нажатие. Владелец попросил: «Виджет работает, теперь сделай, чтобы он менял цвет, когда я нажимаю на него, а то я не понимаю, сработало нажатие или нет».

Требовалось (бриф 15):

- видимая реакция на нажатие через `RemoteViews`/`AppWidgetManager.updateAppWidget` (другой цвет плитки и иконка), возврат обычного вида после завершения захвата и по страховочному таймауту;
- 2–3 состояния с явными именами в коде; без анимаций/сторонних библиотек;
- повторное нажатие во время прослушивания — не запускать второй захват (или корректно начать заново), цвет не «залипает»;
- восстановление: после перезагрузки/обновления/`onUpdate` виджет всегда обычный;
- не менять функциональность 1.0.6: клик запускает `VoiceCaptureActivity`, главный экран приложения не открывается, тост и голос работают;
- JVM-тесты; проверка на эмуляторе со скриншотами «до / нажато / после»; релиз 1.0.7 (versionCode 14, та же подпись), `releases/jarvis-1.0.7.apk` + `.sha256`, RELEASE-NOTES, ADR, CHANGELOG, USER-GUIDE, REPORT-15, тег `v1.0.7`, пуш `master:main --tags`, `git ls-remote` в отчёте.

## 2. Решение (ADR-084)

- Состояния — `MicWidgetState` (`app/src/main/kotlin/net/jarvis/agent/widget/MicWidgetState.kt`): `IDLE` (тёмная плитка `#0B0D10`, кнопка `#14171C`, микрофон `#E8EAED`), `LISTENING` (синяя плитка `#1F6FEB` со штрихом `#7AB0FF`, кнопка `#3B82F6` со штрихом `#9CC3FF`, белая иконка-волна `ic_widget_mic_listening`), `ERROR` (красная плитка `#B3261E` со штрихом `#F2B8B5`, кнопка `#D93025` со штрихом `#F2B8B5`, микрофон). Меняются фон плитки, фон кнопки, иконка и `contentDescription`: «Джарвис: голосовая команда» → «Джарвис: слушаю» → «Джарвис: микрофон недоступен». Анимации нет — в RemoteViews её нет без сторонних средств.
- Переходы — чистая `MicWidgetLogic` (без Android-классов, время параметром; снимок `MicWidgetSnapshot(state, deadlineMillis)` по `SystemClock.elapsedRealtime()`): `onTap(now)` → `LISTENING`, дедлайн `now + LISTENING_TIMEOUT_MILLIS` (25 000 мс); `onCaptureBlocked(now)` → `ERROR`, дедлайн `now + ERROR_FLASH_MILLIS` (1 500 мс); `onCaptureFinished()` → `IDLE`; `onSafetyTimeout(snapshot, now)` → `IDLE`, если дедлайн прошёл, иначе снимок не меняется; `onUpdate()` → `IDLE`. Страховочный таймаут 25 с чуть больше 20-секундного таймаута захвата (`MicWidgetContract.CAPTURE_TIMEOUT_MILLIS`).
- Перенос на экран — `MicWidgetVisuals` (ресурсы каждого состояния) и `MicWidgetViews.calls(visual)` (список вызовов: `widget_root` ← `setBackgroundResource`, `widget_mic` ← `setBackgroundResource`, `widget_mic` ← `setImageViewResource`); `MicWidgetViews.build(context, state)` выполняет этот список, ставит `contentDescription` и click-`PendingIntent`. В `MicWidget.kt` добавлены `MicWidgetContract.ROOT_ID`, `MicWidgetViewMethod`, `MicWidgetViewCall`, `MicWidgetVisual`, `MicWidgetVisuals`, `MicWidgetViews`.
- Новые drawable: `widget_background_listening.xml`, `widget_mic_button_listening.xml`, `widget_background_error.xml`, `widget_mic_button_error.xml`, `ic_widget_mic_listening.xml` (белая волна 28dp); строки `widget_mic_content_description_listening` и `widget_mic_content_description_error`.
- Связка с Android — `MicWidgetController`: снимок в `SharedPreferences` (`mic_widget_state`: `state`, `deadline_millis`), перерисовка всех id провайдера через `AppWidgetManager.updateAppWidget` и таймер возврата в `IDLE` по дедлайну. Таймер двойной: в живом процессе дедлайн срабатывает точно через `Handler(Looper.getMainLooper()).postDelayed` (`timeoutRunnable` → `onSafetyTimeout`), а страховкой служит `AlarmManager.setExactAndAllowWhileIdle` (`ELAPSED_REALTIME_WAKEUP`; если точные будильники недоступны — `setAndAllowWhileIdle`, при `SecurityException` — тоже `setAndAllowWhileIdle`) на explicit-broadcast `MicWidgetProvider` с action `net.jarvis.agent.action.WIDGET_MIC_SAFETY_TIMEOUT` (requestCode 4203, `FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE`). Будильник переживает смерть процесса: система поднимет процесс на таймаут, `onSafetyTimeout` прочитает снимок и вернёт `IDLE`, если дедлайн прошёл (иначе переставит таймер на остаток дедлайна). У `IDLE` оба таймера снимаются.
- Почему понадобился `Handler` (коммит `f2f52d8`). На первой проверке на эмуляторе (Android 13) после показа `ERROR` красная плитка держалась ~5 с вместо 1,5 с. `dumpsys alarm` показал точный будильник с `window=0`, `exactAllowReason=policy_permission`, `origWhen` = дедлайн, но `whenElapsed = origWhen + 3 513 мс` (`policyWhenElapsed: requester=+4s619ms app_standby=-380ms battery_saver=-380ms tare=-380ms`): система отложила доставку. `Handler` в живом процессе гасит плитку точно по дедлайну и снимает будильник; будильник остаётся страховкой на случай смерти процесса.
- `MicWidgetProvider`: `onUpdate`/`onEnabled` → `resetOnUpdate` (`IDLE`), `onDisabled` → снятие таймеров и сброс снимка, `onReceive` обрабатывает только `WIDGET_MIC_SAFETY_TIMEOUT`, остальное — `super.onReceive`.
- Момент переключения. Клик по-прежнему — `PendingIntent.getActivity` на прозрачную `VoiceCaptureActivity` (ADR-083, `MicWidgetIntents.clickSpec()` не менялся): отказ от схемы «клик через `PendingIntent.getBroadcast` → `onReceive` провайдера → `startActivity`» обоснован в ADR (BAL Android 10+, опт-ины Android 14/15, риск регресса запуска захвата на телефоне владельца). Цвет ставит сама `VoiceCaptureActivity`: в `startCapture()` при `MicCaptureDecision.Blocked` — `MicWidgetController.showError(this)`, прежний тост, `finish()` (без возврата в `IDLE`); иначе — `MicWidgetController.showListening(this)` до `controller.startListening()`; в `complete()` — `showIdle(this)` до тоста и `finish()`; в `onDestroy`, если захват не завершён, — `stopVoice()` и `showIdle(this)`. `onNewIntent` из 1.0.6 сохранён.
- Повторное нажатие. Выбор — не запускать второй захват, цвет не залипает. На эмуляторе тап по виджету во время прослушивания до виджета не доходит: прозрачная полноэкранная `VoiceCaptureActivity` перехватывает касание (второго `START`/`голосовой захват: старт` в логе нет, плитка остаётся синей до завершения/таймаута). Ветка `onNewIntent` (activity `singleTop`) сохранена на случай перезапуска activity с тем же intent: отменяет подписку и таймер, `stopVoice()`, `startCapture()` заново, `showListening` продлевает дедлайн.

## 3. Краевые случаи и выбор

| Случай | Решение |
| --- | --- |
| Тёплый запуск (процесс жив) | `START` → `VoiceCaptureActivity`; лог `голосовой захват: старт` через +143 мс после `START`, `Displayed` +718 мс; синяя плитка видна сразу после тапа (скриншот s4) |
| Холодный запуск (процесс убит) | На эмуляторе старт приложения ~2 с: `START` 17:56:11.453 → `старт` 17:56:12.326 (+873 мс) → `Displayed` +2,0 с; синяя плитка — на скриншоте через ~2 с после тапа (s2b); задержка — холодный старт приложения, не клика; путь клика 1.0.6 не менялся |
| Нет разрешения `RECORD_AUDIO` | `MicCaptureGuard` → `Blocked` (`NO_PERMISSION`): `showError` (красная вспышка 1,5 с), прежний тост, запись не начинается |
| Микрофон запрещён ОС / нет распознавания | Та же ветка `Blocked` (`MIC_BLOCKED_BY_OS`/`STT_UNAVAILABLE`): красная вспышка + свой тост; `MicCaptureGuard` не менялся |
| Повторный тап во время прослушивания | Поглощается прозрачной activity: второго захвата нет, цвет остаётся `LISTENING`, гаснет по ответу/таймауту 20 с; `onNewIntent`-ветка сохранена |
| Закрытие activity посреди прослушивания («Назад») | `onDestroy`: `stopVoice()` + `showIdle`; проверено на эмуляторе (pref `IDLE`, top — лаунчер) |
| 20 с без речи | `complete()`: `showIdle` до тоста/озвучки, `finish()` |
| `onUpdate` / `onEnabled` / перезагрузка / обновление приложения | `resetOnUpdate` → `IDLE`; проверено перезагрузкой эмулятора с подложенным `LISTENING` |
| `onDisabled` (виджет удалили) | Таймеры снимаются, снимок сбрасывается в `IDLE` |
| Процесс убили в «нажатом» состоянии | `AlarmManager` поднимет процесс на дедлайн; на эмуляторе до `Handler` система сдвигала будильник на ~3,5 с, после `Handler` в живом процессе плитка гаснет точно по дедлайну |
| Обновление APK поверх существующего виджета | На эмуляторе один раз (после `adb install -r` и `pm revoke`) до перезагрузки тап открывал `MainActivity` (fallback лаунчера: `START MAIN/LAUNCHER … from uid 10152`); после перезагрузки и после повторного `install -r` поверх рабочего виджета тап снова запускает `VoiceCaptureActivity`. То же наблюдалось в блоке 14; в RELEASE-NOTES добавлен пункт: если после обновления первый тап открыл приложение — пересоздать виджет или перезагрузить телефон. См. «Наблюдение» в §5 |

## 4. Тесты (JVM, без устройства)

21 новый тест (коммит `b9241b0`):

- `app/src/test/kotlin/net/jarvis/agent/MicWidgetStateTest.kt` — 11: `updateAlwaysReturnsIdle`, `tapMovesToListeningWithSafetyDeadline`, `safetyTimeoutIsLongerThanCaptureTimeout`, `captureFinishedReturnsToIdle`, `safetyTimeoutBeforeDeadlineKeepsListening`, `safetyTimeoutAtDeadlineReturnsToIdle`, `safetyTimeoutKeepsIdleAsIs`, `repeatTapWhileListeningStaysListeningAndRefreshesDeadline`, `blockedCaptureFlashesErrorThenReturnsToIdleByTimeout`, `tapAfterErrorStartsListeningAgain`, `errorFlashIsShorterThanListeningTimeout`.
- `app/src/test/kotlin/net/jarvis/agent/MicWidgetVisualsTest.kt` — 10: `idleVisualIsDarkTileWithMic`, `listeningVisualIsAccentTileWithWaveIcon`, `errorVisualIsRedTileWithMic`, `everyStateHasItsOwnTileBackground`, `remoteViewsCallsDescribeListeningState`, `everyStateCallsRemoteViewsOnContractViewsOnly`, `stateDrawablesExistAndUseStateColors`, `listeningIconIsWaveAndIdleIconIsMic`, `stringsDescribeListeningAndError`, `layoutRootAndButtonMatchContractIds`.

Прежние наборы виджета (`MicWidgetContractTest` — 7, `MicCaptureGuardTest` — 5, `WidgetCaptureSessionTest` — 7) не менялись. После правки `MicWidgetController` (Handler) полный прогон выполнен заново (см. §7): 4428 прогонов, 2214 разных теста, 208 XML-файлов (104 набора в debug- и release-вариантах), 0 падений, 0 ошибок, 0 пропусков; по сравнению с 1.0.6 (4386 / 2193 / 204 / 102) +42 прогона, +21 разный тест, +4 XML-файла, +2 набора.

## 5. Проверка на эмуляторе

Эмулятор `emulator-5554` (Android 13, SDK 33, 1080×2400, sdk_gphone64_x86_64), debug-сборка 1.0.7 (versionCode 14), установка после удаления старой сборки, 16 `pm grant`, `appops` `WRITE_SETTINGS`/`SCHEDULE_EXACT_ALARM` allow, `cmd notification allow_listener`, служба доступности, `svc power stayon true`. Виджет добавлен через UI Pixel Launcher: долгое нажатие → «Виджеты» → «Джарвис» → выбор → перетаскивание на домашний экран → фиксация нажатием вне виджета. `dumpsys appwidget`: widget id=7, host `com.google.android.apps.nexuslauncher` (hostId 1024); `uiautomator`: `widget_root` [561,851][771,1123], `widget_mic` [577,867][755,1107], центр кнопки (666,987). Скриншоты пикселей: (567,980) — фон плитки, (600,980) — кнопка, (666,987) — иконка.

| Сценарий | Что сделано | Результат |
| --- | --- | --- |
| До нажатия | `screencap` | Тёмная плитка: `#0B0D10` / `#14171C` / `#E8EAED` — `docs/emulator/26-widget-idle.png` |
| Клик с разрешением (холодный запуск) | `input tap 666 987`, logcat, `dumpsys activity activities` | `START u0 {act=net.jarvis.agent.action.WIDGET_VOICE_CAPTURE flg=0x30000000 cmp=net.jarvis.agent/.widget.VoiceCaptureActivity}` 17:56:11.453; `Jarvis.widget: голосовой захват: старт` 17:56:12.326 (+873 мс); `Displayed` +2s2ms; `topResumedActivity` — `net.jarvis.agent/.widget.VoiceCaptureActivity` (не `MainActivity`); через ~2 с после тапа плитка синяя: `#1F6FEB` / `#3B82F6` / `#FFFFFF` (s2b). Через 20 с — `голосовой захват: ответ` 17:56:32.328, плитка снова тёмная (s3, `28-widget-after.png`) |
| Клик с разрешением (тёплый процесс) | `input tap`, `screencap` сразу после тапа | `START` 17:58:56.039, `старт` 17:58:56.182 (+143 мс), `Displayed` +718 мс, `ответ` 17:59:16.191 (+20,009 с); на скриншоте s4 — синяя плитка `#1F6FEB` / `#3B82F6` / `#FFFFFF` — `docs/emulator/27-widget-listening.png` |
| Возврат после завершения и таймаута | Скриншоты s3, s5; prefs | После ответа (s3) и после 20-секундного таймаута (s5) плитка тёмная: `#0B0D10` / `#14171C` / `#E8EAED`; `topResumedActivity` — `NexusLauncherActivity` (главный экран приложения не открывался) |
| Повторный тап во время прослушивания | Второй `input tap` через ~1,2 с после первого, `screencap` s4b; ожидание таймаута, s5 | Второго `START` и второго `голосовой захват: старт` нет; s4b — плитка всё ещё синяя; после таймаута s5 — тёмная; один ответ/тост; цвет не залипает |
| Нет разрешения `RECORD_AUDIO` | `pm revoke net.jarvis.agent android.permission.RECORD_AUDIO`, тап, замер по `shared_prefs/mic_widget_state.xml` | `захват остановлен: NO_PERMISSION` (лог 18:19:27.722, +380 мс после `START` 27.342), `голосовой захват: ответ` 27.854; prefs: `ERROR` увиден на 762-й мс после тапа (`deadline = now + 1254 мс`), `IDLE` — на 2155-й мс (через 139 мс после дедлайна, с учётом шага опроса); вспышка ≈1,5 с; на экране красная плитка `#B3261E` / `#D93025` / `#E8EAED` (s20) — `docs/emulator/29-widget-error.png`; следующая плитка (s21) снова тёмная |
| Тот же сценарий до правки (без `Handler`) | `pm revoke`, тап, `dumpsys alarm` | `ELAPSED_WAKEUP`, `exactAllowReason=policy_permission`, `window=0`, `origWhen=2254332`, `whenElapsed=2257845` (+3513 мс); `IDLE` зафиксирован на 2257940 (через ~3,6 с после дедлайна), красная плитка держалась ~5 с (скриншоты s6b, s7, s7b — красные, s8 — тёмная) |
| Закрытие «Назад» во время прослушивания | `input keyevent 4`, prefs, top | `prefs`: `IDLE` (0); `topResumedActivity` — лаунчер; лог без второго захвата |
| `onUpdate` после перезагрузки | В debug-приложение через `run-as` подложен `LISTENING` (`deadline_millis=2600000`), затем `adb reboot` (ожидание `sys.boot_completed=1`, 63 с) | После загрузки `onUpdate` сбросил снимок в `IDLE`; плитка тёмная — `docs/emulator/30-widget-reboot.png` (s15) |
| Клик после перезагрузки | `input tap` | `START u0 {act=net.jarvis.agent.action.WIDGET_VOICE_CAPTURE flg=0x30000000 cmp=net.jarvis.agent/.widget.VoiceCaptureActivity} from uid 10184` 18:16:41.006; prefs `LISTENING`, `deadline = now + 25 000 мс`; после «Назад» — `IDLE`, top — лаунчер |
| Повторное обновление поверх виджета | `adb install -r app-debug.apk` (18:18:06) | `Force stopping … installPackageLI`, `LauncherAppWidgetHostView: App widget created with id: 7`, `Start proc … for broadcast {net.jarvis.agent/net.jarvis.agent.widget.MicWidgetProvider}`; тап 18:18:11 → `topResumedActivity` — `VoiceCaptureActivity` (клик работает); через 20 с — ответ |

Наблюдение (обновление APK поверх виджета). После `adb install -r` новой debug-сборки 1.0.7 и `pm revoke RECORD_AUDIO` (18:06) три тапа подряд (18:06:34, 18:09:42, 18:10:48) вместо `VoiceCaptureActivity` открыли `MainActivity`: в логе `START u0 {act=android.intent.action.MAIN cat=[android.intent.category.LAUNCHER] flg=0x10200000 cmp=net.jarvis.agent/.MainActivity bnds=[561,851][771,1123]} from uid 10152` (uid лаунчера, fallback лаунчера; `MainActivity` при старте запросила разрешение на микрофон — `GrantPermissionsActivity`). В это время `uiautomator` показывал `widget_root clickable=true`, `widget_mic clickable=false`. После перезагрузки эмулятора (18:12–18:14) `uiautomator`: `widget_root clickable=false`, `widget_mic clickable=true`, и клик снова запускает `VoiceCaptureActivity` (`from uid 10184`). Повторный `adb install -r` поверх рабочего виджета (18:18) клик не сломал. В REPORT-14 тот же эффект лаунчера эмулятора уже описан; причина — поведение лаунчера при обновлении приложения поверх виджета, а не код виджета; на реальном телефоне владельца (обновление 1.0.6 → 1.0.7 поверх существующего виджета) это не проверялось, поэтому в RELEASE-NOTES добавлен пункт 3: если первый тап после обновления открыл приложение — удалить и добавить виджет заново или перезагрузить телефон.

## 6. Что не проверялось и почему

- Живой голосовой ввод и слышимость TTS на эмуляторе: ввода речи нет, сработал таймаут 20 с; ответ и озвучка — тем же путём, что в 1.0.6 (JVM-тесты `WidgetCaptureSessionTest` не менялись).
- `MIC_BLOCKED_BY_OS` и `STT_UNAVAILABLE` на эмуляторе в этом блоке не воспроизводились: `MicCaptureGuard` не менялся, путь покрыт прежними JVM-тестами (`MicCaptureGuardTest` — 5) и ведёт в ту же ветку `Blocked` → красная вспышка + тост; на эмуляторе проверена ветка `NO_PERMISSION`. Попытка `appops set net.jarvis.agent RECORD_AUDIO ignore` без `--uid` на этом образе не заблокировала микрофон (захват пошёл), поэтому такой тест в зачёт не берётся.
- Смерть процесса в состоянии `LISTENING`/`ERROR` и срабатывание будильника-страховки после `Handler` отдельно не воспроизводились: до правки будильник наблюдался в `dumpsys alarm` и сбросил состояние с задержкой +3,5 с; после правки в живом процессе его снимает `Handler`.
- Release-APK 1.0.7 на эмуляторе не устанавливался (проверялась debug-сборка того же кода; release проверен `aapt2` и `apksigner`).
- Поведение на телефоне владельца (Honor, Android 14/15) не проверялось — пункты в RELEASE-NOTES.

## 7. Тесты, сборка и релиз 1.0.7

| Проверка | Результат |
| --- | --- |
| `gradle.bat test --rerun-tasks` (после `f2f52d8`) | BUILD SUCCESSFUL за 3 мин 20 с (201 с), 511 задач (511 выполнено); 4428 прогонов, 2214 разных теста, 208 XML-файлов (104 набора в debug- и release-вариантах), 0 падений, 0 ошибок, 0 пропусков |
| Сравнение с 1.0.6 (блок 14) | было 4386 прогонов / 2193 разных / 204 XML / 102 набора → стало 4428 / 2214 / 208 / 104: +21 тест (`MicWidgetStateTest` — 11, `MicWidgetVisualsTest` — 10), каждый в debug- и release-варианте: +42 прогона, +4 XML, +2 набора |
| `:app:assembleDebug` | 17:51 — BUILD SUCCESSFUL 42 с; после `f2f52d8` — 18:06:18, BUILD SUCCESSFUL 31 с (267 задач: 4 выполнено, 263 актуальны), `app-debug.apk` 26 778 261 байт |
| `:app:assembleRelease --console=plain` (после `f2f52d8`) | BUILD SUCCESSFUL за 55 с (56 с), 473 задачи (31 выполнено, 442 актуальны), подпись из `keystore.properties` |
| APK | `releases/jarvis-1.0.7.apk`, 21 542 866 байт, SHA-256 `CCA28E216E3DDC73440BFFAF07798350C41F968E42C2E48AF7D26C941A9EB40C`; `releases/jarvis-1.0.7.sha256` — 83 байта, формат sha256sum (хеш в верхнем регистре, два пробела, имя файла, LF), без BOM. Первая сборка (`40df7cb`) имела SHA-256 `4DC9DEB3432956561B234A71ADA4347411F5E96B048534A6AA3A2CD35E62D189` и заменена пересборкой `23a17b1` после правки таймаута |
| `aapt2 dump badging` (build-tools 35.0.0) | `net.jarvis.agent`, versionCode 14, versionName 1.0.7, minSdk 30, targetSdk 35, метка «Джарвис», launchable-activity `net.jarvis.agent.MainActivity`; в APK ресурсы состояний: `drawable/widget_background_listening`, `widget_mic_button_listening`, `widget_background_error`, `widget_mic_button_error`, `ic_widget_mic_listening`, `string/widget_mic_content_description_listening` |
| `apksigner verify --print-certs` | код 0; CN=Jarvis Release, OU=Owner, O=Jarvis, C=RU; SHA-256 сертификата `c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae` — тот же ключ, что у 1.0.0–1.0.6 |
| ADR | ADR-001…084 (ADR-084 добавлен в `e6077c5`, уточнён в `5b0d43c`) |
| Коммит кода и ресурсов | `4cefe42` — 11 файлов, +349 / −16 |
| Коммит тестов | `b9241b0` — 2 файла, +303 |
| Коммит документации | `e6077c5` — 4 файла, +36 / −6 |
| Правка таймаута | `f2f52d8` — 1 файл (`MicWidgetController.kt`), +16 |
| Уточнение документации | `5b0d43c` — 3 файла (`docs/ADR.md`, `docs/CHANGELOG.md`, `docs/USER-GUIDE.md`), +9 / −9 |
| Пересборка релиза | `23a17b1` — 2 файла (`releases/jarvis-1.0.7.apk`, `releases/jarvis-1.0.7.sha256`) |
| Скриншоты | `56234d0` — `docs/emulator/26-widget-idle.png`, `27-widget-listening.png`, `28-widget-after.png`, `29-widget-error.png`, `30-widget-reboot.png` |
| Заметки к релизу | `f1d19d8` — `releases/RELEASE-NOTES.md` (раздел «# Джарвис 1.0.7» в начале файла) |
| Новые файлы | `app/src/main/kotlin/net/jarvis/agent/widget/MicWidgetState.kt`, `app/src/main/res/drawable/{widget_background_listening.xml, widget_mic_button_listening.xml, widget_background_error.xml, widget_mic_button_error.xml, ic_widget_mic_listening.xml}`, `app/src/test/kotlin/net/jarvis/agent/{MicWidgetStateTest.kt, MicWidgetVisualsTest.kt}`, `releases/jarvis-1.0.7.apk`, `releases/jarvis-1.0.7.sha256`, `docs/emulator/26…30-*.png`, `REPORT-15.md`; изменены `MicWidget.kt`, `MicWidgetController.kt`, `MicWidgetProvider.kt`, `VoiceCaptureActivity.kt`, `app/src/main/res/values/strings.xml`, `app/build.gradle.kts`, `docs/{ADR.md, CHANGELOG.md, USER-GUIDE.md}`, `releases/RELEASE-NOTES.md`; токенов и путей сервера в репозитории нет; окончания строк LF, BOM нет |

## 8. Коммиты, тег и GitHub

| Хэш | Сообщение |
| --- | --- |
| `4cefe42` | Показывать состояние нажатия на виджете микрофона |
| `b9241b0` | Покрыть тестами цвета и состояния виджета |
| `e6077c5` | Обновить документацию и версию к 1.0.7 |
| `40df7cb` | Собрать релиз 1.0.7 |
| `f2f52d8` | Сбрасывать цвет виджета по Handler в живом процессе |
| `5b0d43c` | Уточнить ADR-084 и документацию к 1.0.7 |
| `23a17b1` | Пересобрать релиз 1.0.7 после правки таймаута |
| `56234d0` | Добавить скриншоты виджета к релизу 1.0.7 |
| `f1d19d8` | Добавить заметки к релизу 1.0.7 |
| `5c35f0a` | Добавить отчёт блока 15 |

Тег `v1.0.7` — аннотированный, на коммите с этим отчётом (`5c35f0a`). Пуш — `git push master:main --tags` (ветка `master` в `main` и тег `v1.0.7`). Токен GitHub на сервере сборки оказался недействительным (GitHub ответил 401 Bad credentials), поэтому с сервера пуш не выполнялся: на сервере собран `git bundle` новых объектов (коммит `5c35f0a` и тег `v1.0.7` поверх `1c91496`), bundle перенесён на машину владельца, оттуда через Git Credential Manager (учётная запись `MoonCake509`, право push) объекты отправлены в `MoonCake509/jarvis-agent`. Секрет не покидал машину владельца и в репозиторий не попал.

Репозиторий `MoonCake509/jarvis-agent` публичный. До пуша `main` был на `1c9149689ee6fcdf9df46c79f1121cc43e9dd83a`, теги `v1.0.0`–`v1.0.6`. Пуш: `main 1c91496..5c35f0a`, новый тег `v1.0.7` (на `5c35f0a`).

Вывод `git ls-remote` сразу после пуша коммита с отчётом и тега `v1.0.7`:

```
5c35f0af9912423b5e347ea75c179cfb9d0c459c	HEAD
5c35f0af9912423b5e347ea75c179cfb9d0c459c	refs/heads/main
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
```

Вывод снят с машины владельца сразу после пуша `5c35f0a` и тега `v1.0.7`. Отдельным коммитом после `5c35f0a` в отчёт внесены фактические хэши и этот вывод; на GitHub `main` идёт впереди тега `v1.0.7`, тег остаётся на коммите с отчётом (`5c35f0a`).
