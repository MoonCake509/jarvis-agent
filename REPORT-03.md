# Отчёт блока 3 — этап 2: Telegram и LLM-шлюз

Проект: `R:\jarvis-agent`, ветка `master`. Блок 3 сделан: модули `llm` и `telegram`, команды этапа 2 (разбор, инструменты, тесты), гейт и безопасность, тесты, APK `0.3.0-block3` и документация. Шесть коммитов кода после `5d9f36c` (последний коммит блока 2) и четыре коммита документации: COMMANDS, ADR, BUILD и этот отчёт.

## Итог

| Критерий приёмки | Состояние | Чем подтверждено |
| --- | --- | --- |
| `llm`: клиент, роутер, справочные команды, тесты на мок-сервере | да | наборы `LlmClientTest`, `LlmRouterTest`, `LlmJsonTest` — 43 теста; мок-сервер на сокетах |
| Правило «чужой текст — не команда» покрыто тестом | да | `foreignTextIsRefusedWithoutCall`, `askRefusesTelegramTextWithoutCall`, `promptCarriesOnlyOwnerPhraseAndCatalog`, `telegramTextNeverReachesModel`, `fallbackRefusesForeignTextWithoutCallingModel` |
| `telegram`: интерфейс и реализация настолько, насколько позволяет тулчейн | интерфейс, десять инструментов и тесты — да; TDLib не подключён | ADR-036, `NotConnectedTelegramClient`, 27 тестов |
| Команды этапа 2 реализованы, каждая с тестом разбора и гейта | да, кроме 18 строк без механизма | `docs/COMMANDS.md`: 28 команд, 6 уточнений, 2 мета-команды и правки, 18 не распознано |
| `gradle.bat test` зелёный, ≥ 700 разных тестов | да | `EXIT=0`, `BUILD SUCCESSFUL`, 813 разных тестов, 1626 прогонов, 0 падений |
| APK `0.3.0-block3`, versionCode 3 | да | `BUILD SUCCESSFUL`, 24 709 902 байт, SHA-256 `90DAD0B5…E85C7B8` |
| `REPORT-03.md` с фактами, рабочее дерево чистое | да | этот файл; `git status --porcelain` пуст |

Не проверено: всё, что требует телефона. Телефон Honor 200 Pro не подключался, `adb devices` пуст. Раздел «Что не проверено» ниже.

## Что сделано

### llm — 43 теста, 3 набора

Клиент OpenAI-совместимого шлюза с тайм-аутом и разбором ошибок, смена провайдера и разовая смена модели, свой минимальный JSON, роутер фраз с запретом чужого текста, справочный вызов без инструментов, журнал фактов без токена.

### telegram — 27 тестов, 1 набор

Интерфейс клиента, честный клиент без сеанса, десять инструментов с уровнями и проверкой результата по данным, ограничение длины ответа вслух.

### core — 121 тест, 9 наборов

`Journal.forgetLast` и инструмент `agent.forget` (уровень 3), гейт для команды, предложенной моделью.

### nlu — 188 тестов, 5 наборов

Грамматика команд этапа 2: Telegram, SMS, часовой пояс, банкоматы, подключённые устройства, «Забудь это», справочные вопросы модели; порядок групп и запрет чужого текста.

### tools-local — 85 тестов, 3 набора

Удаление записей фразы из журнала в базе: `lastForeignJournal`, `journalByUtterance`, `deleteJournalByUtterance`.

### tools-system — 149 тестов, 4 набора

`sms.send`, `places.atm`, `time.zone`, `device.connected` и их Android-адаптеры: `SmsManager` с отчётом о доставке, Overpass API, Bluetooth через `BluetoothManager.getConnectionState`, USB.

### tools-a11y — 73 теста, 8 наборов

Число тестов не изменилось: «Включи блокировку экрана» разбирается существующим `screen.lock`.

### voice — 9 тестов, 1 набор

Число тестов не изменилось.

### app — 118 тестов, 7 наборов

`registerStage2`, мост запасного разбора, `llm.ask`, настройки шлюза и токен в Keystore, ключи Telegram в настройках, манифест и версия; сквозные тесты этапа 2.

## Команды этапа 2

Полная таблица — `docs/COMMANDS.md`. Сводка по 54 строкам каталога с «Этап = 2»:

| Что | Строк |
| --- | --- |
| Разбираются в команду | 28 |
| Разбираются, но агент уточняет | 6 |
| Мета-команда и правка | 2 |
| Не распознано | 18 |

Не распознаны строки разделов 4, 6, 7, 8 и 18 (перезагрузка телефона, режим чтения, шрифт, расход батареи приложениями, музыка и подкасты, навигация и пробки, место под фото): механизма нет, агент говорит «не понял» и не выдумывает действие. При настроенном шлюзе такие фразы уходят в запасной разбор с подтверждением.

Таблица собрана автоматически: каждая строка каталога прогоняется через разбор, гейт и схему аргументов. Временный диагностический тест, который делал выгрузку, удалён и в репозиторий не входит.

## Чем проверено

Все команды выполнялись на сервере сборки.

1. Тесты всех модулей:

```bat
R:\Android\gradle\current\bin\gradle.bat --console=plain test
```

Вывод: `BUILD SUCCESSFUL`, `EXIT=0`. Числа — по XML-отчётам `build\test-results`.

| Модуль | Разных тестов | Прогонов | Наборов |
| --- | --- | --- | --- |
| core | 121 | 242 | 9 |
| nlu | 188 | 376 | 5 |
| tools-local | 85 | 170 | 3 |
| tools-system | 149 | 298 | 4 |
| tools-a11y | 73 | 146 | 8 |
| voice | 9 | 18 | 1 |
| llm | 43 | 86 | 3 |
| telegram | 27 | 54 | 1 |
| app | 118 | 236 | 7 |
| Итого | 813 | 1626 | 41 |

Падений 0, пропущенных 0, файлов отчётов 82.

2. Сборка APK:

```bat
R:\Android\gradle\current\bin\gradle.bat --console=plain :app:assembleDebug
```

Вывод: `BUILD SUCCESSFUL`. Артефакт: `app\build\outputs\apk\debug\app-debug.apk`, 24 709 902 байт, SHA-256 `90DAD0B5C3E92A05D35EE42A4D272B27A4F331D4FD8BF3D1C3E9B2820E85C7B8`, `versionCode='3'`, `versionName='0.3.0-block3'`.

3. Классы в dex. Приложение multi-dex, 17 файлов `classes*.dex`. Найдены:

| Класс | Где |
| --- | --- |
| `net.jarvis.agent.telegram.TelegramReadTool` | classes3.dex, classes11.dex |
| `net.jarvis.agent.telegram.TelegramSendTool` | classes3.dex, classes11.dex |
| `net.jarvis.agent.telegram.NotConnectedTelegramClient` | classes3.dex, classes13.dex |
| `net.jarvis.agent.llm.HttpLlmClient` | classes2.dex, classes13.dex |
| `net.jarvis.agent.llm.LlmRouter` | classes2.dex, classes11.dex, classes13.dex, classes15.dex |
| `net.jarvis.agent.settings.KeystoreTokenStore` | classes11.dex, classes13.dex |
| `net.jarvis.agent.settings.AppLlmSettings` | classes11.dex, classes13.dex |
| `net.jarvis.agent.bridge.FallbackRouter` | classes13.dex, classes14.dex, classes15.dex |
| `net.jarvis.agent.bridge.LlmAskTool` | classes11.dex, classes15.dex |
| `net.jarvis.agent.tools.system.SmsSendTool` | classes2.dex, classes11.dex |
| `net.jarvis.agent.tools.system.AtmTool` | classes2.dex, classes11.dex |
| `net.jarvis.agent.tools.system.android.AndroidSms` | classes7.dex, classes13.dex |
| `net.jarvis.agent.tools.system.android.OverpassPlaces` | classes7.dex, classes13.dex |
| `net.jarvis.agent.tools.system.android.AndroidConnectedDevices` | classes7.dex, classes13.dex |
| `net.jarvis.agent.core.tools.AgentForgetTool` | classes5.dex, classes11.dex |

4. Разрешения в APK (`aapt2 dump badging`): к прежним добавились `android.permission.INTERNET` и `android.permission.SEND_SMS`.

5. Рабочее дерево чистое: `git status --porcelain` пуст после коммитов.

## Что не проверено

Телефон не подключался. Ниже — что именно осталось непроверенным и как это проверить.

| Что | Как проверить на устройстве |
| --- | --- |
| Установка и запуск | `adb install -r app\build\outputs\apk\debug\app-debug.apk`, затем `adb shell am start -n net.jarvis.agent/.MainActivity` |
| Разрешения этапа 2 | `adb shell pm grant net.jarvis.agent android.permission.SEND_SMS` и `adb shell pm grant net.jarvis.agent android.permission.BLUETOOTH_CONNECT`; выданные — `adb shell dumpsys package net.jarvis.agent` |
| Экран настроек: шлюз LLM | открыть настройки, ввести адрес, модель и токен; `adb logcat -v brief \| findstr /C:"Jarvis.llm"` |
| Реальный вызов шлюза | сказать «Сколько калорий в банане» при настроенном шлюзе и сети |
| Запасной разбор через модель | сказать фразу вне грамматики, например «Найди кофейню рядом»: агент должен предложить действие и ждать «да» |
| SMS | сказать «Отправь SMS маме: буду в 8»; `adb logcat -v brief \| findstr /C:"Jarvis."` |
| Банкоматы | сказать «Где ближайший банкомат» при включённой геолокации и сети |
| Подключённые устройства | сказать «Покажи подключённые устройства»; `adb shell dumpsys bluetooth_manager` |
| Часовой пояс | сказать «Покажи часовой пояс города Лондон» — сеть не нужна |
| «Забудь это» | сказать «Забудь это» после чужой фразы и посмотреть журнал в приложении |
| Telegram | проверять нечего: клиент не подключён, команды отвечают «Telegram не подключён» (ADR-036) |

## Открытые вопросы и риски

1. Весь Android-слой этапа 2 не проверен на устройстве — главный риск блока. Логика инструментов покрыта тестами на двойниках, поведение системных API не подтверждено.
2. TDLib не подключён: десять команд Telegram отвечают «не подключено». Источник найден и проверен, план подключения — ADR-036.
3. Шлюз LLM с настоящим токеном не вызывался: проверены мок-сервер, двойник транспорта и разбор ответов.
4. Ключи Telegram сохраняются в настройках, но поля ввода на экране настроек нет: оно появится вместе с экраном авторизации.
5. Восемнадцать строк этапа 2 не распознаны: механизма нет.
6. «Кто мне писал сегодня» разбирается как `notification.read` с флагом `senders`: читает уведомления, а не переписку.
7. Форма «Отметь прочитанным чат Мама» не распознаётся: чат задаётся словами «в чате Х».
8. Запасной разбор зависит от модели: при уверенности ниже 0,75 агент отказывается и просит сказать иначе. Размер запроса растёт вместе с реестром, на устройстве не измерено.
9. SMS уходит без экрана мессенджера: `SmsManager` и отчёт о доставке на устройстве не проверены.
10. Поиск по переписке сделан в этапе 2, хотя строка каталога помечена этапом 3.

## Коммиты блока 3

Код — шесть коммитов, от старых к новым:

| Хеш | Сообщение |
| --- | --- |
| `fc31aa7` | Добавь модуль llm: клиент шлюза, роутер фраз и разбор ответов |
| `95dd6de` | Добавь модуль telegram: клиент, десять инструментов и тесты |
| `e171151` | Добавь «Забудь это»: удаление последней чужой фразы из журнала |
| `aedd64d` | Добавь инструменты этапа 2: SMS, банкоматы, часовой пояс и устройства |
| `93285b4` | Добавь разбор команд этапа 2: Telegram, SMS, модель и системные |
| `d3f986b` | Собери этап 2 в приложении: шлюз LLM, токен в Keystore и версия 0.3.0-block3 |

Документация блока 3 — COMMANDS, ADR, BUILD и этот отчёт — четырьмя коммитами после перечисленных.
