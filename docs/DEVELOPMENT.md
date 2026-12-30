# Разработка и выпуск DP Tasker

[О проекте](../README.md) · [Ручная проверка](../PREVIEW.md) · [Данные и копии](DATA.md) · [Происхождение и зависимости](PROVENANCE.md)

Инструкции относятся к [v0.14.43](https://github.com/dpsmpx/DP_Tasker/tree/v0.14.43). Команды выполняйте из корня репозитория в Bash. Для работы с тестовыми данными используйте **DP Tasker Debug**. Он устанавливается рядом с обычным приложением.

## Первая сборка

Понадобятся JDK 21, Android SDK и доступ к сети для первой загрузки инструментов и зависимостей. Оба модуля используют JDK 21 и генерируют байткод для JVM 17. [Gradle Wrapper](../gradle/wrapper/gradle-wrapper.properties) загрузит Gradle 9.8.2. Для установки нужен Android 12 или новее (`minSdk = 31`). Сборка использует `compileSdk = targetSdk = 37`.

На Linux [скрипт настройки](../tools/setup-android-sdk.sh) использует `curl`, `unzip` и `sha1sum`. **Запуск автоматически принимает лицензии Android SDK и перезаписывает `local.properties`** строкой `sdk.dir`. Если SDK уже настроен, достаточно указать его путь и проверить наличие пакетов `platforms;android-37.0`, `build-tools;37.0.0` и `platform-tools`. При ручной установке пропустите вызов скрипта.

```bash
java -version
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/android-sdk}}"
bash tools/setup-android-sdk.sh
export PATH="$ANDROID_HOME/platform-tools:$PATH"

bash gradlew :core:model:test :app:assembleDebug
python3 tools/check-migrations.py debug
```

Для установки на подключённое тестовое устройство с разрешённой отладкой проверьте список `adb devices`. Если устройств несколько, задайте нужный `ANDROID_SERIAL`.

```bash
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.dpsmpx.dptasker.debug/com.dpsmpx.dptasker.MainActivity
```

Пакет `com.dpsmpx.dptasker.debug` подписан общедоступным [отладочным ключом](../app/debug.keystore). Не храните в нём личные данные. Для проверки импорта подойдёт [демонстрационная копия](../examples/DP_Tasker-demo.json).

## Архитектура и исходный код

[Настройки проекта](../settings.gradle.kts) подключают два модуля. [Модель](../core/model/src/main/kotlin/com/dpsmpx/dptasker/model) работает на Kotlin/JVM без Android. [Приложение](../app/src/main/kotlin/com/dpsmpx/dptasker) содержит интерфейс Compose, хранилище Room и интеграции с системой. Пути в таблице даны относительно этих двух каталогов.

| Область | `:core:model` | `:app` |
| --- | --- | --- |
| Задачи, повторы, редактор и быстрый ввод | `Tasks.kt`, `TaskEdits.kt`, `QuickAdd` в `Progress.kt` | `ui/TasksScreen.kt`, `ui/TaskEditor.kt`, `QuickAddActivity.kt` |
| «Сегодня», виджет и выбор свободного дела | `Agenda.kt`, `AvailableNow.kt` | `ui/TodayScreen.kt`, `platform/TaskWidget.kt` |
| План дня, ночные блоки и период | `Planning.kt`, `DayPlanner.kt`, `MultiDay.kt`, `PlanPeriod.kt` | `ui/DayPlanScreen.kt`, `ui/PlanDates.kt`, `ui/PlanPeriod.kt`, `platform/TaskCalendar.kt` |
| Журнал, таймер, цели и показатели | `Journal.kt`, `TimeParts.kt`, `Progress.kt`, `Planning.kt` | `ui/History.kt`, `ui/TimerRecovery.kt`, `ui/GoalsScreen.kt`, `ui/Meters.kt` |
| Напоминания и действия из уведомлений | `Snooze` и `TaskHistory` в `Tasks.kt` | `platform/Scheduler.kt`, `platform/Receivers.kt`, `platform/Notifier.kt`, `platform/ReminderMemory.kt` |
| Копии, настройки и восстановление | `TaskBackup.kt`, `Json.kt` | `ui/AppRoot.kt`, `platform/Settings.kt`, `platform/AutoBackup.kt`, `data/TaskRepository.kt` |

`MainActivity` открывает `AppRoot`. Экраны получают зависимости через `TaskerApp.graph(context)` и наблюдают за потоками `Flow` через `collectAsStateWithLifecycle`. В `TaskerApp.kt` класс `AppGraph` связывает базу, репозиторий и системные службы. Часть операций с целями, включая изменение счётчика, идёт прямо через `graph.goals` (`GoalDao`).

Изменения задач проводите через [TaskRepository](../app/src/main/kotlin/com/dpsmpx/dptasker/data/TaskRepository.kt). Он упорядочивает записи с помощью `Mutex`, сохраняет связанные изменения в транзакции Room и синхронизирует напоминания и календарь после записи. Сохраняйте проверки `revision` и `completionId`, чтобы устаревшие действия из редактора, виджета или уведомления не затронули новый повтор или чужую отметку.

### Ограничения планировщика

1. `DayPlanner.arrange` рассматривает до 12 000 вариантов при глубине поиска до 160 задач. Расширенный расчёт из экрана дня допускает 60 000 посещений. Исчерпание лимита ещё не доказывает, что решения нет.
2. `PlanWindow` учитывает соседние даты. `applyPlan` перед записью сверяет это окно и проверяет задачи из сохраняемых блоков. Ночной блок принадлежит дню начала.
3. `fillPeriod` идёт по датам включительно, пропускает сохранённые планы и записывает каждый готовый день отдельно. Расчёт привязан к экрану `ui/PlanPeriod.kt`. После остановки повторный запуск с теми же датами продолжит заполнение пропусков.

## Схема Room и перенос данных

В [Database.kt](../app/src/main/kotlin/com/dpsmpx/dptasker/data/Database.kt) находятся сущности, DAO, открытие базы и все миграции. Версия схемы — **5**. Автоматического удаления базы при несовместимой схеме и обратной миграции нет.

| Переход | Что меняется |
| --- | --- |
| 1 → 2 | Числовая цель получает `target` и `progress`. |
| 2 → 3 | Добавляются архив, планирование, поля истории, дневные цели, показатели и таймер. Составной ключ `goal_link` допускает несколько целей у одной задачи. |
| 3 → 4 | Появляются `revision` и `completionId`. Закрывающая отметка связывается с задачей только при единственном совпадении по задаче и времени. |
| 4 → 5 | Вместо единственного плана с ключом `1` таблица `day_plan` хранит записи по `day`. Ключ берётся из локальной даты в JSON через `Schedule.decode(value).date.toEpochDay()`. |

Перенос файла и обновление схемы — разные операции. После первой разблокировки `TaskDatabase.open` переносит старую `tasker.db` из доступного до разблокировки хранилища в `private-tasker.db`. Перед копированием SQLite записывает изменения из журнала WAL в файл базы. После миграций и успешного `PRAGMA quick_check` приложение удаляет старую базу. До разблокировки обработчики Direct Boot используют `ReminderMemory` без открытия Room.

### Как добавить миграцию

1. Обновите сущности и DAO, при необходимости [преобразования модели](../app/src/main/kotlin/com/dpsmpx/dptasker/data/Mappers.kt). Увеличьте версию `@Database`, добавьте явную `Migration` и зарегистрируйте её в `addMigrations`. Сохраните все предыдущие переходы.
2. В [check-migrations.py](../tools/check-migrations.py) добавьте исходную схему 5, расширьте цепочку переходов и проверки сохранности данных. При изменении числа таблиц обновите ожидаемое количество. Скрипт извлекает SQL из Kotlin регулярными выражениями. Проверьте их при смене формата запросов или версии Room.
3. В [android-update-fixture.py](../tools/android-update-fixture.py) сохраните старую схему 3 как исходное состояние. Обновите ожидаемую версию и проверки результата. Согласуйте с ними [workflow](../.github/workflows/build.yml).
4. Если меняется содержимое JSON, отдельно проверьте чтение старых [копий](DATA.md) и сохранённых планов. Структура таблицы может остаться прежней даже при изменении формата строки.

## Проверки перед выпуском

Для повторения этапа `build` без подписи используйте окружение без `KEYSTORE_FILE`. Понадобится Python 3.8+ с модулем `sqlite3`. Запускайте Python с включёнными проверками `assert`.

```bash
bash gradlew --console=plain :core:model:test
bash gradlew --console=plain --no-configuration-cache :app:assembleRelease
python3 tools/check-migrations.py release
```

- [Тесты модели](../core/model/src/test/kotlin/com/dpsmpx/dptasker/model) выполняются на JVM с JUnit 4. Для отдельного класса используйте `bash gradlew :core:model:test --tests '*PlanPeriodTest'`. Отчёт находится в `core/model/build/reports/tests/test/index.html`.
- `:app:assembleRelease` зависит от `:app:lintRelease`. Результат без ключа — `app/build/outputs/apk/release/app-release-unsigned.apk`. Для проверки варианта beta добавьте `-Pprerelease` к команде сборки.
- `check-migrations.py` сравнивает столбцы и индексы после переходов с версий 1–4 с SQL, который Room сгенерировал в `TaskDatabase_Impl.kt`. Скрипт также проверяет данные и постраничное чтение планов. Если файла нет, сначала соберите нужный вариант. Для debug достаточно `bash gradlew :app:kspDebugKotlin`. Извлечение даты в переходе 4 → 5 здесь повторено на Python.
- Отдельная задача CI `android-update` выполняет Kotlin-миграции на чистом эмуляторе Android 12. [Скрипт](../tools/check-android-update.sh) устанавливает debug, подставляет базу версии 3 с зафиксированной транзакцией в WAL и дважды запускает приложение. Он проверяет перенос, целостность, историю, связи, план и время приостановленного таймера. Скрипт допускает только одноразовый эмулятор на GitHub-hosted runner.

CI не проверяет установку опубликованного APK поверх предыдущего релиза, работу системного календаря или интерфейс на разных устройствах. Для этого есть [сценарии ручной проверки](../PREVIEW.md).

## Каналы выпуска

[build.yml](../.github/workflows/build.yml) запускается при отправке изменений в `main` и вручную через `workflow_dispatch`. Отдельного запуска для pull request нет. Наличие `DP_Tasker*.zip` в корне останавливает сборку. Проверяйте распакованные исходники в отдельной ветке.

| Как запустить | Что появится в [GitHub Releases](https://github.com/dpsmpx/DP_Tasker/releases) после успешных проверок |
| --- | --- |
| Push в `main` или ручной запуск для `main` | Стабильный выпуск с меткой Latest и автоматически составленным описанием |
| Ручной запуск для `feature/day-planner` | Пререлиз с суффиксом `-beta` и текстом [PRERELEASE.md](../PRERELEASE.md) из этой ревизии, без метки Latest |
| Ручной запуск для другой ветки | Только проверки и сборка, без подписи и публикации |

**Если изменена только документация**, добавьте `[skip ci]` в сообщение коммита, который попадёт в `main`, включая итоговый коммит при squash. Иначе push запустит выпуск новой версии. Маркер [пропускает автоматический запуск](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/skip-workflow-runs) и не блокирует ручной запуск.

Перед публикацией беты обновите [PRERELEASE.md](../PRERELEASE.md). В описании на GitHub Releases используйте полные ссылки на документы. После отправки кода в `feature/day-planner` выполните `gh workflow run build.yml --ref feature/day-planner`. Команда запускает весь процесс вплоть до публикации.

Базовая версия `0.14` задана в [app/build.gradle.kts](../app/build.gradle.kts). CI читает строку `val appVersion = "0.14"` и использует `GITHUB_RUN_NUMBER` как `versionCode` и последнюю часть `versionName`. Например, запуск 43 в `main` даёт тег `v0.14.43` и файл `DP_Tasker-0.14.43.apk`. Локально без номера запуска получаются `versionCode = 1` и версия `0.14.0` с суффиксом варианта.

## Подпись и проверка APK

Стабильный выпуск и beta используют пакет `com.dpsmpx.dptasker` и один релизный сертификат. Установка beta обновляет обычное приложение. Перед обновлением сделайте экспорт. Для возвращения на стабильный канал дождитесь выпуска с более высоким `versionCode`.

После успешных `build` и `android-update` задача `sign` в среде `release-signing` получает неподписанный APK без загрузки исходников и запуска Gradle. Она сверяет ревизию ветки, SHA-256 файла, пакет и версию. Для подписи используются секреты `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` и `KEY_PASSWORD`. После подписи проверяется сертификат. Только задача `publish` получает право записи в репозиторий. Перед созданием релиза она повторно проверяет ревизию и сумму подписанного файла.

При локальной сборке Gradle поддерживает отдельный файл ключа через `KEYSTORE_FILE` и те же переменные паролей и псевдонима. Релизный ключ храните вне репозитория. Подстановки отладочного ключа для release нет.

Перед установкой проверьте скачанный APK. Для стабильного релиза 0.14.43 следующая команда [проверит подпись](../tools/verify-release.sh), имя пакета, `versionName` и `versionCode`.

```bash
bash tools/verify-release.sh DP_Tasker-0.14.43.apk com.dpsmpx.dptasker 0.14.43 43
```

Скрипт использует `apksigner` и `aapt` из Build Tools 37.0.0. Если передать только путь, он проверит подпись и сертификат. Дополнительные аргументы включают проверку соответствующих полей. Код возврата 0 означает успех.

**SHA-256 сертификата подписанта** · стабильные и предварительные версии

```text
9c70b2d03c97c1b7425679a65a87ec9f35b4c9453402038867d153dddb5d0821
```
