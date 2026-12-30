# Отчёт блока 0: фундамент проекта

Дата: 30 декабря 2026. Проект: R:\jarvis-agent. Телефон не подключался: `adb devices` пуст.

## Итог

Блок 0 сделан целиком. Каркас репозитория, Gradle-каркас из девяти модулей, собранный debug-APK, три принципиально разных прототипа главного экрана со скриншотами, выбранное дизайн-направление с токенами, документы и чек-лист этапа 0.

Всё, что проверяется без телефона, проверено фактами. Всё, что требует телефона, собрано в чек-лист с точными adb-командами.

| Критерий приёмки | Статус | Чем подтверждено |
| --- | --- | --- |
| APK собран, versionCode 1, debug-подпись | да | `aapt2 dump badging`, `apksigner verify` |
| Три прототипа и три PNG, различаются принципиально | да | design/proto-1..3.html и design/proto-1..3.png |
| README, AGENTS, ARCHITECTURE, DESIGN, docs/BUILD, docs/ADR, docs/STAGE0-CHECKLIST, REPORT-00 | да | список файлов ниже |
| `git log --oneline` содержит коммиты | да | 7 коммитов |
| Сборка воспроизводима командой из BUILD.md | да | холодная и повторная сборка одной командой |

## Что сделано

1. **Каркас репозитория.** README.md, AGENTS.md (правила: Kotlin, Compose, minSdk 30, пакет `net.jarvis.agent`, девять модулей spec §5, правила зависимостей, гейт, коммиты), ARCHITECTURE.md (принципы §5, путь фразы, модули, контракт инструмента, гейт §6, безопасность, решения §9), .gitignore.

2. **Gradle-каркас.** settings.gradle.kts, build.gradle.kts, gradle.properties, каталог версий gradle/libs.versions.toml и девять модулей: app, voice, nlu, core, tools-local, tools-system, tools-a11y, telegram, llm. В библиотечных модулях — пустые пакеты (только объявление пакета). В app — MainActivity на Compose с экраном-заглушкой, манифест, ресурсы, иконка.

3. **Сборка.** APK собран и проверен: путь, размер, sha256, versionCode, подпись — в docs/BUILD.md.

4. **Дизайн-направление.** Три прототипа главного экрана в кадре 390×844, тёмная тема, русский язык. Выбран вариант 1 «Ореол»; токены записаны в DESIGN.md, обоснование — в docs/ADR.md (ADR-005).

5. **Этап 0.** Проверены тулчейн, сборка и доступность зависимостей. Чек-лист на телефон — docs/STAGE0-CHECKLIST.md.

6. **Отчёт.** Этот файл.

## Чем проверено

| Команда | Вывод |
| --- | --- |
| `gradle.bat --version` | Gradle 8.11.1, Launcher JVM 21.0.12.1 |
| `gradle.bat :app:assembleDebug` (первый раз) | BUILD SUCCESSFUL, 2 мин 4 с (124,6 с) |
| `gradle.bat :app:assembleDebug` (повторно) | BUILD SUCCESSFUL, 4,3 с, 187 задач UP-TO-DATE |
| `gradle.bat test` | BUILD SUCCESSFUL, 32,3 с, тестовых наборов нет |
| `aapt2 dump badging app-debug.apk` | `net.jarvis.agent`, versionCode 1, versionName 0.1.0-block0, minSdk 30, targetSdk 35, label «Джарвис» |
| `apksigner verify --print-certs app-debug.apk` | код 0, CN=Android Debug |
| `Get-FileHash app-debug.apk -Algorithm SHA256` | B55EC2AF5226F943E8687A028E394AB932ECD298C8AF1669D16BF7FDA56C0EFA |
| размер APK | 22 330 140 байт |
| `adb devices` | список пуст |
| `GET dl.google.com/.../gradle-8.7.3.pom` | 200 |
| `GET repo1.maven.org/.../kotlin-stdlib-2.0.21.pom` | 200 |
| `GET repo1.maven.org/.../shizuku/api/maven-metadata.xml` | 200 |
| `GET repo1.maven.org/.../shizuku/provider/maven-metadata.xml` | 200 |
| `GET github.com/RikkaApps/Shizuku/releases` | 200 |
| `GET huggingface.co/TelegramMessenger/TinyASR` | 200 |
| `GET .../tree/main/models` | `models/en-ru-uk.tzf.gz` — 35 815 690 байт; `models/silero_vad.onnx.gz` — 38 749 394 байт |
| `GET .../raw/main/LICENSE` | Apache License 2.0 |
| `GET repo1.maven.org/.../org/drinkless/tdlib/maven-metadata.xml` | 404 |
| `designmd lint DESIGN.md` | 0 ошибок, 1 предупреждение (токен hairline не используется в компонентах), код 0 |

## Дизайн: три варианта и выбор

| # | Вариант | Ось | Когда он прав | Цена |
| --- | --- | --- | --- | --- |
| 1 | Ореол | радиальная композиция, удержание | сводка и голос — единственное, что нужно каждый день | пустой центр экрана |
| 2 | Сводка | типографика, лист | когда сводка важнее голоса | голос на втором плане, нужен сериф |
| 3 | Прибор | плотность, эквалайзер | когда важны числа, а не фразы | два доминирующих элемента, лишний хром |

Вариант 1 «Ореол»:

![Вариант 1 «Ореол»](design/proto-1.png)

Вариант 2 «Сводка»:

![Вариант 2 «Сводка»](design/proto-2.png)

Вариант 3 «Прибор»:

![Вариант 3 «Прибор»](design/proto-3.png)

Выбран вариант 1. Он лучше всех выполняет требование spec «короткая сводка и главная кнопка голоса, всё остальное по запросу»: один доминирующий элемент, кнопка под большим пальцем, всё остальное спрятано за «Показать ещё». Вариант 2 уводит голос на второй план, вариант 3 добавляет хром. Разбор с критериями — docs/ADR.md, ADR-005.

Скриншоты сняты Chrome headless в кадре 390×844 при DPR 2, размер PNG — 780×1688.

## Что осталось и что не проверено

1. **Телефон.** Ни один из десяти пунктов чек-листа не выполнен: устройство не подключено. Команды готовы в docs/STAGE0-CHECKLIST.md.
2. **Лицензия TinyASR.** Модели — Apache 2.0 (LICENSE и теги Hugging Face), spec §8 утверждает GPL-3.0+. Лицензия библиотеки не проверена; расхождение записано в ADR-007.
3. **Размер модели.** По API Hugging Face `en-ru-uk.tzf.gz` — 35 815 690 байт, spec указывает 31,9 МиБ. Проверить при скачивании.
4. **TDLib.** Артефакта на Maven Central нет (404). Источник не выбран — задача этапа 2 (ADR-008).
5. **Тесты.** Их пока нет: `gradle.bat test` зелёный, потому что тестовых наборов нет. Первые тесты — вместе с логикой гейта и разбора.
6. **Прототипы.** Не проверялись на реальном устройстве и не переносились в Compose: из них берутся токены и поведение (ADR-006).
7. **Сборка.** Проверена только на сервере. Gradle Wrapper не добавлен (ADR-003), APK подписан debug-ключом (ADR-004).
8. **Гит-идентичность.** Глобальной идентичности на сервере не было, поэтому в репозитории задана локальная: `Jarvis Agent <agent@jarvis.local>`.

## Файлы

Корень: .gitignore, README.md, AGENTS.md, ARCHITECTURE.md, DESIGN.md, REPORT-00.md, settings.gradle.kts, build.gradle.kts, gradle.properties, gradle/libs.versions.toml.

Модули: app (build.gradle.kts, src/main/AndroidManifest.xml, MainActivity.kt, ui/StubScreen.kt, res/drawable/ic_jarvis.xml, res/values/colors.xml, strings.xml, themes.xml); voice, nlu, core, tools-local, tools-system, tools-a11y, telegram, llm (build.gradle.kts и src/main/kotlin/.../Module.kt в каждом).

Дизайн: design/proto-1.html, design/proto-1.png, design/proto-2.html, design/proto-2.png, design/proto-3.html, design/proto-3.png.

Документы: docs/spec-analysis.md, docs/spec-commands.md, docs/BUILD.md, docs/ADR.md, docs/STAGE0-CHECKLIST.md.

Вне репозитория остаются: `local.properties` (путь к SDK), `.ops/` (служебные скрипты), `docs/brief-00-bootstrap.md` (бриф оркестратора с реквизитами подключения — добавлен в .gitignore).

## Коммиты

| Хеш | Сообщение |
| --- | --- |
| 25a51e4 | Спецификация: анализ продукта и каталог команд |
| 6c07c0d | Каркас репозитория: README, правила и архитектура |
| 3c2fa16 | Gradle-каркас: девять модулей и экран-заглушка на Compose |
| f5fc560 | Дизайн: три прототипа главного экрана и скриншоты |
| c06e7a8 | Документы: дизайн-токены, сборка, ADR и чек-лист этапа 0 |
| 293024d | Игнорировать брифы оркестратора: в них реквизиты подключения |

Этот отчёт — седьмой коммит.
