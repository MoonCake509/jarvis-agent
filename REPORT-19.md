# Отчёт блока 19 — 1.1.1: стирание зашифрованной базы, отзыв 1.1.0, lint, сервер, CI, документы

Дата: 1 января 2027. Репозиторий `jarvis-agent`, база `f21f09f` (1.1.0, versionCode 16). Выпуск: 1.1.1 (versionCode 17), тег `v1.1.1`.

## 1. Что было и что требовалось

Бриф 19 требовал в первую очередь закрыть критический дефект: версия 1.1.0 стирала зашифрованную базу пользователя. В `tools-local/src/main/kotlin/net/jarvis/agent/tools/local/android/Receivers.kt` три фоновых приёмника открывали `jarvis.db` одноаргументным `JarvisDatabase.build(context)` — без ключа. Room открывал SQLCipher-файл как обычный SQLite, Android считал его повреждённым и создавал пустую базу. Аудитор воспроизвёл потерю данных на эмуляторе: срабатывание будильника, кнопка в уведомлении, `BOOT_COMPLETED`. 4696 прогонов unit-тестов при этом были зелёными.

Кроме этого требовалось: исправить четыре ошибки lint, починить упавший серверный тест `test_run_evening_and_report`, ограничить попытки входа в веб-клиент, включить флаги cookie, заменить SHA-256 ключа бэкапа на нормальный KDF, привести документы к 1.1.x, убрать APK из git в GitHub Releases, добавить LICENSE и CI, выпустить 1.1.1 и отозвать 1.1.0.

## 2. Решение (ADR-100…107)

- **ADR-100 (причина и фикс).** Одноаргументная перегрузка `JarvisDatabase.build(context)` удалена. Все три приёмника открывают базу только через `EncryptedDatabaseOpener.openExisting`. Если ключ недоступен (direct boot), база не открывается и не создаётся: повторяемость будильника решается по копии расписания в device-protected хранилище, «Отключить» снимает будильник через `disableFromCache`, уведомление гасится только если действие применено, звонок по кнопке останавливается всегда.
- **ADR-101 (запрет открытия без ключа).** `build(context, passphrase)` при `passphrase == null` и зашифрованном файле бросает `encrypted db opened without key`; `fallbackToDestructiveMigration` не используется. `KeystoreDbKey.load` только читает ключ, `loadOrCreate` удалён. Ключ проверяется пробой SQLCipher напрямую, с обработчиком повреждения, который не удаляет файл.
- **ADR-102 (тесты-стражи).** JVM-страж `EncryptedDbGuardTest` (7 тестов) и instrumented `DbWipeRegressionTest` (6 тестов).
- **ADR-103 (вход и cookie).** 10 неудачных попыток за 5 минут с одного адреса, `429` + `Retry-After`, успешный вход сбрасывает счётчик; cookie с `HttpOnly`, `SameSite=Lax`, `Secure` при https.
- **ADR-104 (KDF бэкапа).** Формат v3: PBKDF2-HMAC-SHA256, соль 16 байт, 210 000 итераций, чтение v1 и v2.
- **ADR-105 (репозиторий).** APK убраны из HEAD, публикуются ассетами GitHub Releases; `LICENSE` — MIT.
- **ADR-106 (CI).** `.github/workflows/ci.yml`: `gradle test`, `:app:lint`, серверный `pytest`; instrumented — только `workflow_dispatch`.
- **ADR-107 (lint).** Плитка на Android 11–13 запускает захват обычным `startActivity`; в манифест добавлены необязательные `uses-feature` для камеры и телефонии.

## 3. Проверка на эмуляторе

Эмулятор `emulator-5554`, Android 13 (API 33), headless.

| Сценарий | Результат |
| --- | --- |
| Обновление релизным 1.1.1 поверх 1.1.0 (`adb install -r`) | Success; база осталась зашифрованной (заголовок `0a 4a 06 5e …`, не `SQLite format 3`), падений `AndroidRuntime` нет |
| `encryptedDatabaseCannotBeOpenedWithoutKey` | OK — `JarvisDatabase.build(context, null)` бросает `encrypted db opened without key`, файл на месте и зашифрован |
| `notificationActionKeepsEncryptedDatabase` (кнопка «Выполнено») | OK |
| `timerAndReminderFiringKeepEncryptedDatabase` | OK |
| `alarmFiringKeepsEncryptedDatabase` | OK — будильник сработал, разовый выключен, данные на месте, кнопка «Отключить» остановила звонок |
| `bootScenarioMarkerIsInserted` → `am broadcast -a android.intent.action.BOOT_COMPLETED` → `bootScenarioMarkerSurvived` | OK — маркер и шифрование на месте |
| Кнопка «Отключить» отдельно, через adb | служба звонка запущена `am start-foreground-service`, кнопка отправлена `am broadcast` — служба остановлена, база зашифрована |

Всего шесть instrumented-тестов, все зелёные. Файл базы после всех сценариев: 57 344 байта, заголовок `18 69 b0 60 3a ee 2a 21 01 9f dc a3 47 74 93 57`.

Замечание по ходу работы: первый прогон теста будильника в этом блоке упал на ожидании остановки звонка, а `dumpsys` показывал запись `AlarmRingService` с `executingStart=-20s1ms`. Разбор показал, что это «зомби»-запись от более раннего прогона (процесс приложения к тому моменту уже был убит, `pidof` пуст). На чистом запуске служба звонка останавливается кнопкой, что подтверждено отдельной проверкой через adb.

## 4. Сборка и тесты

| Проверка | Результат |
| --- | --- |
| `gradle test :app:lint :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease` | BUILD SUCCESSFUL in 4m 52s, 1206 задач; 248 XML-файлов, 4710 прогонов, 0 падений / 0 ошибок / 0 пропусков; lint — 0 ошибок, 48 предупреждений |
| `:app:assembleDebugAndroidTest` после последней правки теста | BUILD SUCCESSFUL in 33s; правка затронула только `app/src/androidTest/.../DbWipeRegressionTest.kt` (добавлен `@Suppress("DEPRECATION")` с причиной в ADR-102), исходники `main` не менялись |
| APK | `releases/jarvis-1.1.1.apk`, 67 908 874 байта, SHA-256 `0061AB3C557979B9FBE5E8A1991C24FA2701CD04450DE05BA76B961658FF5CC8`; исходников `main` новее APK нет |
| `aapt2 dump badging` | `net.jarvis.agent`, versionCode 17, versionName 1.1.1, minSdk 30, targetSdk 35 |
| `apksigner verify --print-certs` | код 0, CN=Jarvis Release; SHA-256 сертификата `c09d868bd2cd92670119cc5dfd1dd1a1eba8d95babcd379c3e5c96bce97738ae` — тот же ключ |
| Серверный `pytest` (полный) | 420 тестов, 0 падений / 0 ошибок / 0 пропусков, 23 мин 11 с (1391,04 с); одно предупреждение — устаревший `httpx` в `starlette.testclient` |

Предупреждения lint (48) по существу не разбирались: они накопленные и к этому блоку не относятся. Предупреждение компилятора в androidTest устранено, причина записана в ADR-102.

## 5. Релиз и отзыв 1.1.0

- `app/build.gradle.kts`: versionCode 17, versionName 1.1.1.
- `releases/jarvis-1.1.1.apk` и `releases/jarvis-1.1.1.sha256` — APK лежит на сервере сборки и в локальной копии `releases/` (в git не хранится, игнорируется).
- Все `releases/*.apk` убраны из HEAD (`git rm --cached`), история не переписывалась; sha256 и заметки остались в репозитории.
- GitHub Releases: созданы два релиза. `v1.1.1` — https://github.com/MoonCake509/jarvis-agent/releases/tag/v1.1.1, ассет `jarvis-1.1.1.apk` (67 908 874 байта). `browser_download_url` отдаёт `200`, длина 67 908 874 байта, sha256 скачанного файла `0061AB3C557979B9FBE5E8A1991C24FA2701CD04450DE05BA76B961658FF5CC8` — совпадает с релизным. `v1.1.0` — https://github.com/MoonCake509/jarvis-agent/releases/tag/v1.1.0, без ассетов, с предупреждением об отзыве; создан раньше 1.1.1, чтобы последним релизом оставался 1.1.1.
- Отзыв 1.1.0: в `releases/RELEASE-NOTES.md` раздел 1.1.0 помечен «ОТОЗВАНА» с предупреждением, в `docs/USER-GUIDE.md` и `docs/SECURITY.md` добавлены предупреждения. APK 1.1.0 из HEAD убран и в GitHub Releases не публикуется. Удалить APK 1.1.0 из чата невозможно — его нужно игнорировать.
- Тег `v1.1.1`, пуш в `main`.

Про пуш: бриф просил `master:main --tags`. Локальная ветка `master` в этом репозитории закреплена за другим worktree (`C:/Users/lavy/jarvis-work/github-clone`) и указывает на старый коммит `10a792e`, поэтому работа велась в ветке `block19` и пуш выполнен как `block19:main --tags` — на GitHub результат тот же: `main` указывает на релизный коммит, тег `v1.1.1` на нём же.

## 6. Что не сделано и не проверено

- **Этап 0 на телефоне не выполнялся** — Honor 200 Pro не подключался. Чек-лист ниже.
- **Workflow CI в GitHub Actions не запускался.** Файл `.github/workflows/ci.yml` добавлен, но ни одного прогона на GitHub-hosted runner не было: обязательные шаги (`gradle test`, `:app:lint`, `pytest`) проверены только на сервере сборки.
- **Instrumented-тесты в CI не поднимаются** — помечены `workflow_dispatch`; обязательный прогон — на эмуляторе сервера сборки.
- **Счётчики попыток входа живут в памяти процесса** — после перезапуска сервера сбрасываются; за обратным прокси адрес берётся из `request.client`, а не из `X-Forwarded-For`.
- **48 предупреждений lint не разобраны.**
- **Полный серверный pytest шёл медленно**: на сервере сборки параллельно работали четыре чужих прогона pytest аудитора, CPU был занят на 55–75 %. Процессы аудитора не трогались.
- **Перенос APK с сервера**: `scp` на сервере сборки не поддерживается, файл перенесён по частям через SSH; sha256 совпал с серверным.
- **Старые APK остались в истории коммитов** — история не переписывалась, поэтому клон по-прежнему содержит их в прошлых коммитах.

## 7. Чек-лист этапа 0 для владельца (на 1.1.1)

1. Голос: живой микрофон, распознавание фраз и ответ.
2. TTS: озвучка ответов.
3. Будильник после перезагрузки телефона: расписание восстанавливается, звонок срабатывает.
4. Кнопка «Отключить» в уведомлении звонящего будильника: звонок останавливается.
5. Сохранность данных после срабатывания будильника: заметки, напоминания и будильники на месте, в настройках статус шифрования — «зашифрована».

## 8. Процессные решения владельца

- Заморозка этапов 3–5 — процессное решение владельца, в код не входит; в этом блоке не трогалась.
- `LICENSE` — MIT, `Copyright (c) 2027 MoonCake509`. Это решение по умолчанию (репозиторий публичный, проект личный); владелец может поменять лицензию.
- APK в Telegram не отправлялся: скрипт отправки у владельца свой, APK оставлен в `releases/`, sha256 указан выше.

## 9. Состояние удалённого репозитория

```
82c49a18ac0d5b804bcb8617ba1a30aaeb9bf231	HEAD
82c49a18ac0d5b804bcb8617ba1a30aaeb9bf231	refs/heads/main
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
d2f056f75710d99579bcb3bc7cb2fccdaa395587	refs/tags/v1.1.0
f21f09f58e1166613fa4711bae47760be757b9c6	refs/tags/v1.1.0^{}
b9a2331a09ef68af346d2526187cba1c84878c2a	refs/tags/v1.1.1
82c49a18ac0d5b804bcb8617ba1a30aaeb9bf231	refs/tags/v1.1.1^{}
```

Вывод снят сразу после пуша релизного коммита и тега `v1.1.1`. Этот отчёт добавлен отдельным коммитом после, поэтому `main` ушёл на один коммит вперёд относительно вывода выше; тег `v1.1.1` остаётся на релизном коммите `82c49a1`.