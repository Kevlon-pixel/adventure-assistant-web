# Сборка и запуск

Команды выполняются из корня репозитория; полный список — `make help`.

## Что нужно установить

| Программа | Зачем |
|---|---|
| Android Studio | Сборка приложения; с ней ставится JDK |
| Android SDK | Платформа 37, platform-tools; для эмулятора — пакеты emulator и системный образ |
| Xcode | Сборка под iOS |

SDK ожидается в `~/Library/Android/sdk`; путь записывается в `local.properties`
(файл не попадает в систему контроля версий, Android Studio создаёт его сама).
Gradle использует JDK из Android Studio: Makefile сам выставляет `JAVA_HOME`.

Приложению нужен запущенный сервер — он в отдельном репозитории.

Для сборки нужен файл `androidApp/google-services.json` — см. [Секреты](#секреты).
Без него Gradle останавливается с ошибкой.

## Сборка и установка

```bash
make build     # собрать отладочный APK
make install   # собрать и установить на подключённое устройство или эмулятор
```

Готовый APK — `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.
Репозиторий можно также открыть в Android Studio и запускать оттуда.

## На телефоне

1. Включите на телефоне отладку по USB и подключите его к компьютеру.
2. Выполните `make install`.
3. Телефон и компьютер с сервером должны быть в одной сети Wi-Fi.
4. На экране входа нажмите «Сервер: …» и введите
   `http://<IP компьютера>:8000`.

## В эмуляторе

Адрес сервера по умолчанию — `http://10.0.2.2:8000`: так эмулятор видит
компьютер, на котором запущен. Менять его не нужно.

Уведомления в эмуляторе не приходят: сервисы Google Play в его образе
устарели — см. [technical-notes.md](technical-notes.md).

Создано виртуальное устройство `planner` (Pixel 7, Android 36). Запуск:

```bash
~/Library/Android/sdk/emulator/emulator -avd planner
```

## iOS

Проект — `iosApp/iosApp.xcodeproj`. При сборке Xcode сам вызывает Gradle для
сборки общего модуля. Системные библиотеки, нужные движку карт, прописаны в
`iosApp/Configuration/Config.xcconfig`. Адрес сервера по умолчанию —
`http://localhost:8000`.

Общий код под iOS компилируется; сборка приложения в Xcode не выполнялась.

## Значок приложения

Рисунок значка описан в `scripts/make_icons.py`. После его правки:

```bash
uv run --with pillow scripts/make_icons.py
```

Скрипт перезаписывает векторные слои и картинки значка в `androidApp` и
картинку в `iosApp`. Нужен [uv](https://docs.astral.sh/uv/).

## Секреты

| Файл | Что это | Секрет на GitHub |
|---|---|---|
| `androidApp/google-services.json` | Конфигурация Firebase для приложения | `GOOGLE_SERVICES_JSON` |
| `environments.txt` | Список серверов-окружений для панели администратора | `PLANNER_ENVIRONMENTS` (на 29.11.2026 не создан) |

Файлы исключены из git. Правила — в [conventions.md](conventions.md#секреты).

### Окружения

Список серверов, между которыми администратор переключается в приложении,
зашивается в сборку. Формат — по одному на строку (или через `;`):

```
# комментарий
Боевой=https://api.example.org
Тестовый=https://test.example.org
```

Источник — переменная окружения `PLANNER_ENVIRONMENTS`; если её нет — файл
`environments.txt` в корне проекта; если нет и его — список пуст. Задача
Gradle `generateEnvironments` (`shared/build.gradle.kts`) превращает текст в
константу `BUILD_ENVIRONMENTS`, разбирает его `parseEnvironments`
(`Environments.kt`). Строки без названия или без адреса `http(s)://`
пропускаются.

Адреса попадают внутрь APK и достаются из него: секрет бережёт их только в
репозитории.

## Настройки сборки

- Версии библиотек — `gradle/libs.versions.toml`.
- Экспериментальные API, разрешённые на весь модуль, перечислены в
  `shared/build.gradle.kts`.
- Обмен по обычному HTTP разрешён только отладочной сборке
  (`androidApp/src/debug/AndroidManifest.xml`): сервер разработки работает в
  локальной сети без сертификата. Релизной нужен адрес `https://`.
- `testAndroidHostTest` сначала проверяет миграции локальной базы
  (`verifySqlDelightMigration`). Как добавить новую — в
  [data-layer.md](data-layer.md#изменение-таблиц).
