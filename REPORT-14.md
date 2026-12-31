# Отчёт блока 14 — виджет «Джарвис — микрофон» на домашнем экране

Дата: 31 декабря 2026. Репозиторий `jarvis-agent`, ветка master, база `bdfa445` («Зафиксировать вывод git ls-remote в отчёте блока 12»), версия 1.0.5 (versionCode 12). Выпуск: 1.0.6 (versionCode 13), тег `v1.0.6`.

## 1. Что было и что требовалось

До блока 14 голосовой ввод был только на главном экране приложения: кнопка «Удерживай и говори», системный `SpeechRecognizer` и TTS; ответы — голосом и текстом в `MainActivity`. Владелец попросил виджет на домашнем экране с одной кнопкой микрофона, чтобы обращаться к агенту без запуска приложения.

Ограничения Android (targetSdk 35, телефон владельца и эмулятор — Android 13): `RECORD_AUDIO` работает только у приложения на переднем плане (или у foreground-сервиса типа `microphone` с разрешением while-in-use); запуск записи из `BroadcastReceiver`/`AppWidgetProvider` напрямую невозможен. Требовалось (бриф 14):

- виджет 1x1 на домашнем экране с одной кнопкой-микрофоном, только `home_screen`, `updatePeriodMillis=0`, `targetCellWidth/Height=1`, `previewImage`, `previewLayout`;
- клик — `PendingIntent` (`FLAG_IMMUTABLE`, свой requestCode) на голосовой ввод «как в приложении» (NLU → гейт → инструменты → TTS), без выхода `MainActivity` на передний план;
- ответ текстом (тост/уведомление) и озвучкой; без разрешения, при запрете микрофона ОС или недоступном распознавании — честный тост, кнопка не молчит;
- тесты JVM; проверка на эмуляторе; ADR, USER-GUIDE, CHANGELOG, релиз 1.0.6 (versionCode 13), `releases/jarvis-1.0.6.apk` + `.sha256`, RELEASE-NOTES, тег `v1.0.6`, пуш `master:main --tags`, `git ls-remote` в отчёте, `REPORT-14.md` + скриншот виджета.

## 2. Решение (ADR-083)

- Виджет: `app/.../widget/MicWidget.kt` (`MicWidgetContract`, `MicWidgetIntents`, `MicWidgetViews`) и `MicWidgetProvider` (`AppWidgetProvider`). `res/xml/mic_widget_info.xml`: `minWidth`/`minHeight` 40dp, `targetCellWidth`/`targetCellHeight` 1, `updatePeriodMillis` 0, `widgetCategory` `home_screen`, `resizeMode` `none`, `initialLayout`/`previewLayout` `@layout/mic_widget`, `previewImage` `@drawable/ic_widget_mic`, `description` `@string/widget_description`. Размер 40dp выбран после проверки на эмуляторе: Pixel Launcher с 56dp округлял высоту до двух клеток и показывал «1 × 2», с 40dp — «1 × 1».
- Разметка `res/layout/mic_widget.xml`: `FrameLayout` `widget_root` с тёмным скруглённым фоном (`@drawable/widget_background`) и одна `ImageView` `widget_mic` (векторный микрофон `@drawable/ic_widget_mic`, овальная подложка `@drawable/widget_mic_button`, `contentDescription` «Джарвис: голосовая команда»). Клик — `PendingIntent.getActivity` (`FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE`, requestCode 4201) на явный `Intent` с action `net.jarvis.agent.action.WIDGET_VOICE_CAPTURE` и классом `VoiceCaptureActivity`, флаги `FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_SINGLE_TOP`. Спецификация клика вынесена в чистые `MicWidgetIntents`/`MicWidgetContract`.
- `VoiceCaptureActivity` — прозрачная activity (`Theme.Jarvis.Capture`: `android:Theme.Translucent.NoTitleBar`, прозрачный `windowBackground`, `windowNoTitle`, `backgroundDimEnabled=false`), `exported=false`, `excludeFromRecents=true`, `noHistory=true`, `launchMode=singleTop`, `taskAffinity="net.jarvis.agent.voicecapture"`. UI не показывает (`setContentView(FrameLayout)`).
- До записи `MicCaptureGuard.decide(hasRecordAudioPermission, microphoneAllowedByOs, recognitionAvailable)`: `NO_PERMISSION` → `MIC_BLOCKED_BY_OS` (AppOps `OPSTR_RECORD_AUDIO`: запрещают только `MODE_IGNORED` (1) и `MODE_ERRORED` (2); `ALLOWED`/`FOREGROUND`/`DEFAULT` пропускают) → `STT_UNAVAILABLE`. При отказе — лог `Jarvis.widget` «захват остановлен: причина», честный тост `widget_mic_unavailable` («Микрофон недоступен. Открой «Джарвис» и разреши микрофон.») или `widget_stt_unavailable` («Нет распознавания речи. Открой «Джарвис» и проверь настройки.»), `finish()` без запуска голоса.
- Запуск: `AssistantController.startListening()` — тот же пайплайн NLU → гейт → инструменты → TTS, `SpeechRecognizer` сам определяет конец фразы. `WidgetCaptureSession` по `controller.state` (`listening`, `partial`, `result`, `confirmationPrompt`): ответ принимается только после выхода из `listening`; старые `result` и старый вопрос до старта игнорируются; `partial` захват не завершает; ответ отдаётся один раз. Ответ показывается `Toast.LENGTH_LONG` и озвучивается; затем `finish()`.
- Таймаут 20 с (`CAPTURE_TIMEOUT_MILLIS`): `stopVoice()`, `container.tts.speak(ListeningSession.NO_SPEECH)`, тост «Не расслышал. Повтори, пожалуйста.», `finish()`. `onNewIntent` (повторный клик при живой `singleTop`-activity) отменяет текущие подписку и таймер, останавливает голос и запускает захват заново; `onDestroy` останавливает голос, если захват не завершён.
- Подтверждения: если ответ — вопрос подтверждения (`confirmationPrompt`), виджет озвучивает и показывает его тостом; интерактивные кнопки «Да»/«Отмена» остаются в приложении.
- Альтернативы — FGS типа `microphone` (ограничения запуска FGS из фона на Android 13/14, лишний сервис и уведомление), `VoiceInteractionService`/Assist API (выбор системного ассистента, не гарантируется), запись из `BroadcastReceiver` (запрещено политикой микрофона), запуск `MainActivity` с extra (нарушает требование), уведомление с ответом вместо тоста (тост не требует `POST_NOTIFICATIONS` и дублируется озвучкой) — отклонены, обоснование в ADR-083.

## 3. Краевые случаи и выбор

| Случай | Решение |
| --- | --- |
| Старый `result` или старый вопрос подтверждения от прошлой сессии | Игнорируются, пока не было состояния `listening` |
| Частичная фраза (`partial`) | Захват не завершается |
| Повторный клик при живой activity (`singleTop`) | `onNewIntent`: отмена подписки и таймера, `stopVoice()`, захват заново |
| Нет разрешения `RECORD_AUDIO` | `NO_PERMISSION`: тост с просьбой открыть «Джарвис», запись не начинается |
| Микрофон запрещён ОС (AppOps `IGNORED`/`ERRORED`) | `MIC_BLOCKED_BY_OS`: тост, запись не начинается |
| Нет системного распознавания речи | `STT_UNAVAILABLE`: свой тост |
| 20 с без ответа | `stopVoice()`, озвучка «Не расслышал. Повтори, пожалуйста.», тост, `finish()` |
| Ответ — вопрос подтверждения | Озвучен и показан тостом; «да»/«отмена» — в приложении |
| Размер клетки | `minWidth`/`minHeight` 40dp + `targetCellWidth`/`targetCellHeight` 1 → лаунчер показывает «1 × 1» |
| Повторный клик после завершения | Новый запуск activity и новый захват; старый ответ не всплывает благодаря `WidgetCaptureSession` |

## 4. Тесты (JVM, без устройства)

19 новых тестов:

- `app/.../MicWidgetContractTest.kt` — 7: `widgetClickSpecTargetsCaptureActivity`, `widgetUsesMicLayoutAndButton`, `manifestDeclaresWidgetProviderAndCaptureActivity`, `widgetInfoIsOneByOneHomeScreenWidget`, `widgetLayoutHasSingleMicButton`, `captureThemeIsTranslucent`, `widgetStringsAreHonest`.
- `app/.../MicCaptureGuardTest.kt` — 5: `startsOnlyWhenPermissionOsModeAndRecognizerAreReady`, `missingPermissionBlocksWithHonestReason`, `osMicrophoneBlockBlocksEvenWithPermission`, `unavailableRecognizerBlocksWithHonestReason`, `opModeAllowsRecordingUnlessIgnoredOrErrored`.
- `app/.../WidgetCaptureSessionTest.kt` — 7: `staleResultBeforeListeningIsIgnored`, `answerAfterListeningIsReturnedOnce`, `partialDoesNotFinishCapture`, `confirmationPromptAfterListeningIsReturned`, `oldConfirmationIsIgnoredUntilNewListening`, `immediateErrorWithoutObservedListeningIsReturned`, `widgetSessionReceivesFlashlightReplyFromSameController` (сквозной через `AssistantController` и фейковые STT/TTS: «Включи фонарик» → «Фонарик включён.»).

Целевой прогон `:app:testDebugUnitTest --rerun-tasks` — BUILD SUCCESSFUL за 1 мин 44 с (194 задачи, 194 выполнено).

`gradle.bat test --rerun-tasks`: BUILD SUCCESSFUL за 3 мин 46 с (227 с), 511 задач (511 выполнено); 4386 прогонов, 2193 разных теста, 102 набора, 204 XML-файла, 0 падений, 0 ошибок, 0 пропусков.

## 5. Проверка на эмуляторе

Эмулятор `emulator-5554` (Android 13, 1080×2400), debug-сборка 1.0.6 (versionCode 13). Установка `adb install` после удаления старой debug-сборки, 16 `pm grant`, `appops set net.jarvis.agent WRITE_SETTINGS allow`, `appops set net.jarvis.agent SCHEDULE_EXACT_ALARM allow`, `cmd notification allow_listener`, как в `tools/emulator-acceptance.ps1`. `cmd appwidget` на этом образе отвечает «No shell command implementation.», поэтому виджет добавлялся через UI лаунчера Pixel: долгое нажатие на домашнем экране → «Виджеты» → прокрутка до «Джарвис» → выбор → перетаскивание превью на домашний экран → фиксация нажатием вне виджета.

| Сценарий | Что сделано | Результат |
| --- | --- | --- |
| Провайдер в системе | `dumpsys appwidget` | `[25] provider ProviderId{user:0, app:10183, cmp:ComponentInfo{net.jarvis.agent/net.jarvis.agent.widget.MicWidgetProvider}}`, host `com.google.android.apps.nexuslauncher` (hostId 1024), widget id=3 |
| Список виджетов | Лаунчер → «Виджеты» → «Джарвис» | «Джарвис — микрофон», `widget_dims` = «1 × 1», описание «Голосовая команда агенту без запуска приложения»; в превью узлы `widget_root`, `widget_mic` с `contentDescription` «Джарвис: голосовая команда» |
| Домашний экран | Виджет перетащен на домашний экран | Клетка 1 × 1, bounds [556,532][776,814]; скриншот `docs/emulator/24-mic-widget.png` |
| Клик с разрешением `RECORD_AUDIO` | `input tap` по центру кнопки (666,673) | `START u0 {act=net.jarvis.agent.action.WIDGET_VOICE_CAPTURE flg=0x30000000 cmp=net.jarvis.agent/.widget.VoiceCaptureActivity} from uid 10183`; `topResumedActivity` = `net.jarvis.agent/.widget.VoiceCaptureActivity` (замеры на 0,5–4 с), не `MainActivity`; лог `Jarvis.widget: голосовой захват: старт` |
| Таймаут 20 с без речи | Ждём завершения | Через 20,006 с (15:47:44.460 → 15:48:04.466) лог `голосовой захват: ответ`, `topResumedActivity` снова `NexusLauncherActivity`; озвучка `ListeningSession.NO_SPEECH` и тост — по коду `complete(...)` |
| Нет разрешения `RECORD_AUDIO` | `pm revoke net.jarvis.agent android.permission.RECORD_AUDIO`, клик | Лог `захват остановлен: NO_PERMISSION` и `голосовой захват: ответ`; `голосовой захват: старт` не появлялся — запись не начиналась; `topResumedActivity` остаётся лаунчером; на экране тост «Микрофон недоступен. Открой «Джарвис» и разреши микрофон.» — `docs/emulator/25-mic-widget-noperm.png` |
| Запрет микрофона ОС | `appops set --uid net.jarvis.agent RECORD_AUDIO ignore` при выданном разрешении, клик | Лог `захват остановлен: MIC_BLOCKED_BY_OS`, `голосовой захват: старт` не появлялся; top — лаунчер; UID-режим восстановлен `foreground` (до теста `appops get` показывал `foreground`) |
| Перезагрузка эмулятора | `adb reboot`, после `sys.boot_completed=1` — домашний экран и клик | Виджет на домашнем экране (`widget_mic` с bounds [577,553][755,793]); клик: `START … WIDGET_VOICE_CAPTURE … VoiceCaptureActivity`, `topResumedActivity` = `VoiceCaptureActivity`, лог `голосовой захват: старт` |
| Команда тем же пайплайном | Debug-вход `am start -n net.jarvis.agent/.MainActivity --es jarvis_phrase 'Включи фонарик'` при уже открытом приложении | UI: «Фонарик включён.» и кнопка «Отменить»; лог `Jarvis.agent: выполнено flashlight.set (уровень 1): Фонарик включён.`; «Выключи фонарик» → «Фонарик выключен.» |

Наблюдение: при обновлении debug-сборки через `adb install -r` поверх уже добавленного на домашний экран виджета лаунчер на этом образе открывал по клику `MainActivity` (fallback лаунчера) вместо `VoiceCaptureActivity`; после удаления приложения, установки заново и повторного добавления виджета клик стабильно запускает `VoiceCaptureActivity`. В 1.0.6 владелец обновляется с 1.0.5, где виджета ещё нет, и добавляет виджет впервые; обновление поверх существующего виджета стоит проверить на телефоне владельца.

## 6. Что не проверялось и почему

- Живой голосовой ввод с микрофона на эмуляторе: ввода речи у эмулятора нет, `SpeechRecognizer` не вернул фразу — сработал таймаут 20 с. На реальном телефоне владельца — по разделу «Что проверить на устройстве» в `releases/RELEASE-NOTES.md`.
- Слышимость TTS на эмуляторе не проверялась (звук не прослушивался); проверено, что ответ приходит тем же путём (JVM-тест `widgetSessionReceivesFlashlightReplyFromSameController`, debug-вход «Включи фонарик») и что при таймауте вызывается `tts.speak(ListeningSession.NO_SPEECH)`.
- Путь `STT_UNAVAILABLE` на эмуляторе не воспроизведён (системное распознавание речи доступно); покрыт JVM-тестами `unavailableRecognizerBlocksWithHonestReason` и `widgetStringsAreHonest`.
- Release-APK 1.0.6 на эмуляторе не устанавливался (проверялась debug-сборка с тем же кодом; release проверен `aapt2` и `apksigner`).
- Подтверждение команды из виджета («да»/«отмена» голосом или кнопками) на эмуляторе не проверялось: виджет озвучивает и показывает вопрос подтверждения и закрывается; интерактивные кнопки остаются в приложении.

## 7. Тесты, сборка и релиз 1.0.6

| Проверка | Результат |
| --- | --- |
| `gradle.bat test --rerun-tasks` | BUILD SUCCESSFUL за 3 мин 46 с (227 с), 511 задач (511 выполнено); 4386 прогонов, 2193 разных теста, 204 XML-файла, 102 набора, 0 падений, 0 ошибок, 0 пропусков |
| Сравнение с 1.0.5 (блок 12) | в CHANGELOG 1.0.5 — 4348 прогонов / 2174 разных / 198 файлов / 99 наборов → стало 4386 / 2193 / 204 / 102: +19 разных тестов (`MicWidgetContractTest` — 7, `MicCaptureGuardTest` — 5, `WidgetCaptureSessionTest` — 7); каждый тест идёт в debug- и release-варианте, поэтому +38 прогонов, +3 набора и +6 XML-файлов. Первичная статистика после отката блока 13 показывала 4384 / 2192 / 101 / 202 из-за устаревших XML блока 13 в `build/test-results`; полный прогон `--rerun-tasks` их очистил |
| `:app:assembleRelease --console=plain` | BUILD SUCCESSFUL за 51 с; 473 задачи (13 выполнено, 1 из кэша, 459 актуальны); подпись из `keystore.properties` |
| APK | `releases/jarvis-1.0.6.apk`, 21 523 298 байт, SHA-256 `ED9B7E88309CEDAB518F469721ED0D9DEE6A2F6240FF82F26F81AE924400AE4C`; `releases/jarvis-1.0.6.sha256` — 83 байта, формат sha256sum (хеш в верхнем регистре, два пробела, имя файла, LF), без BOM |
| `aapt2 dump badging` (build-tools 35.0.0) | `net.jarvis.agent`, versionCode 13, versionName 1.0.6, minSdk 30, targetSdk 35, метка «Джарвис», launchable-activity `net.jarvis.agent.MainActivity` |
| `apksigner verify --print-certs` | код 0; CN=Jarvis Release, OU=Owner, O=Jarvis, C=RU; SHA-256 сертификата `c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae` — тот же ключ, что у 1.0.0–1.0.5 |
| ADR | ADR-001…083 (добавлен ADR-083) |
| Коммит кода | `ba49fe9` — 16 файлов, +766 строк |
| Коммит документации | `d9c3ff8` — 4 файла (`docs/ADR.md`, `docs/CHANGELOG.md`, `docs/USER-GUIDE.md`, `app/build.gradle.kts`) |
| Коммиты уточнений | `d32da6f` — строки тостов и USER-GUIDE; `1bc7b2d` — `minWidth/minHeight` 40dp, тест и ADR |
| Новые файлы | `app/src/main/kotlin/net/jarvis/agent/widget/{MicWidget.kt, MicWidgetProvider.kt, MicCaptureGuard.kt, WidgetCaptureSession.kt, VoiceCaptureActivity.kt}`, `app/src/main/res/drawable/{ic_widget_mic.xml, widget_background.xml, widget_mic_button.xml}`, `app/src/main/res/layout/mic_widget.xml`, `app/src/main/res/xml/mic_widget_info.xml`, тесты `MicWidgetContractTest.kt`, `MicCaptureGuardTest.kt`, `WidgetCaptureSessionTest.kt`; изменены `AndroidManifest.xml`, `app/src/main/res/values/{strings.xml, themes.xml}`; добавлены `releases/jarvis-1.0.6.apk`, `releases/jarvis-1.0.6.sha256`, `docs/emulator/24-mic-widget.png`, `docs/emulator/25-mic-widget-noperm.png`, `REPORT-14.md`; токенов и путей сервера в репозитории нет; окончания строк LF, BOM нет |

## 8. Коммиты, тег и GitHub

| Хэш | Сообщение |
| --- | --- |
| `ba49fe9` | Добавить виджет микрофона на домашний экран |
| `d9c3ff8` | Обновить документацию к 1.0.6 |
| `d32da6f` | Сократить тост виджета, чтобы текст помещался целиком |
| `1bc7b2d` | Ужать виджет микрофона до клетки 1x1 |
| `e977c86` | Собрать релиз 1.0.6 |
| `e455599` | Добавить отчёт блока 14 |

Тег `v1.0.6` — аннотированный, на коммите с этим отчётом. Пуш — `git push master:main --tags` с сервера сборки; токен передан в заголовке авторизации и в коммит не попадает.

Репозиторий `MoonCake509/jarvis-agent` публичный. До пуша `main` был на `bdfa445`, теги `v1.0.0`–`v1.0.5`. Пуш: `main bdfa445..e455599`, новый тег `v1.0.6`.

Вывод `git ls-remote` сразу после пуша коммита с этим отчётом и тега `v1.0.6`:

```
e455599ff8664889f6b73ba5fdfb919b21d2d93d	HEAD
e455599ff8664889f6b73ba5fdfb919b21d2d93d	refs/heads/main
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
```

После пуша в отчёт отдельным коммитом добавятся фактические хэши и вывод `git ls-remote`; `main` на GitHub будет впереди тега `v1.0.6`, тег останется на коммите с этим отчётом.
