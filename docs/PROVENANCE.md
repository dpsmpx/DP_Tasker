# Происхождение и зависимости

[О проекте](../README.md) · [Сборка и выпуск](DEVELOPMENT.md)

DP Tasker вырос из раздела «Задачи» проекта [DP_Clock](https://github.com/dpsmpx/DP_Clock) версии 0.29.1. Лицензия проекта — [GNU GPL версии 3](../LICENSE). Копия текста лицензии для экрана «О программе» находится в [ресурсах приложения](../app/src/main/assets/LICENSE).

Модель задач и планировщик написаны на Kotlin и находятся в [core/model](../core/model/src/main/kotlin/com/dpsmpx/dptasker/model). Планирование работает на устройстве. Для сборки и запуска не нужны Python, Pydroid и OR-Tools. Python используется в отдельных проверках миграций.

## Прямые зависимости

Список относится к `v0.14.43`. Точные версии задаются в [каталоге Gradle](../gradle/libs.versions.toml). Подключение зависимостей показано в [app](../app/build.gradle.kts) и [core/model](../core/model/build.gradle.kts). При добавлении прямой зависимости внесите её в каталог и в таблицу ниже.

| Компонент | Версия | Назначение |
| --- | --- | --- |
| [Android Gradle Plugin](https://developer.android.com/build/releases/gradle-plugin) · `com.android.application` | 9.4.1 | Сборка Android-приложения |
| [Kotlin](https://kotlinlang.org/) · `org.jetbrains.kotlin.jvm` и `org.jetbrains.kotlin.plugin.compose` | 2.4.21 | Модуль модели и компиляция Compose |
| [Kotlin Symbol Processing](https://github.com/google/ksp) · `com.google.devtools.ksp` | 2.3.12 | Генерация кода Room |
| [Compose BOM](https://developer.android.com/develop/ui/compose/bom) · `androidx.compose:compose-bom` | 2026.09.00 | Согласование версий Compose |
| [Material 3](https://developer.android.com/jetpack/androidx/releases/compose-material3) · `androidx.compose.material3:material3` | Из BOM | Компоненты интерфейса и темы |
| [Core KTX](https://developer.android.com/jetpack/androidx/releases/core) · `androidx.core:core-ktx` | 1.19.1 | Расширения Android API |
| [Activity Compose](https://developer.android.com/jetpack/androidx/releases/activity) · `androidx.activity:activity-compose` | 1.13.0 | Экраны Android и получение результатов действий |
| [Lifecycle](https://developer.android.com/jetpack/androidx/releases/lifecycle) · `androidx.lifecycle:lifecycle-runtime-compose` | 2.11.0 | Подписка на данные с учётом жизненного цикла |
| [Room](https://developer.android.com/jetpack/androidx/releases/room) · `androidx.room:room-runtime` и `androidx.room:room-compiler` | 2.8.5 | База SQLite, запросы и миграции. Компилятор работает на этапе сборки |
| [JUnit](https://github.com/junit-team/junit4) · `junit:junit` | 4.13.2 | Модульные тесты на JVM |

Библиотеки AndroidX, Kotlin и KSP распространяются по Apache License 2.0. Для JUnit 4 действует Eclipse Public License 1.0. Лицензии сторонних компонентов сохраняют силу.

## Инструменты и проверка состава

[Gradle Wrapper](../gradle/wrapper/gradle-wrapper.properties) фиксирует версию 9.8.2 и контрольную сумму дистрибутива. Платформа Android и Build Tools указаны в [настройках модуля приложения](../app/build.gradle.kts). Условия Android SDK принимаются отдельно при установке.

Выполните эти команды из корня проекта, чтобы увидеть версии, которые Gradle выбрал для приложения и тестов, включая транзитивные зависимости.

```bash
bash gradlew :app:dependencies --configuration releaseRuntimeClasspath
bash gradlew :core:model:dependencies --configuration testRuntimeClasspath
```

Снимки в [README](../README.md) сделаны на одноразовом эмуляторе Android 12 с установленным [релизным APK 0.14.43](https://github.com/dpsmpx/DP_Tasker/releases/tag/v0.14.43). В локальную тестовую базу добавлены вымышленные задачи, время и отметки. Файлы PNG получены командой `adb exec-out screencap -p`. README задаёт только ширину отображения.
