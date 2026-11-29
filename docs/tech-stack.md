# Технологии приложения

Точные версии — в `gradle/libs.versions.toml`. Здесь — что используется и
зачем.

| Технология | Версия | Роль |
|---|---|---|
| Kotlin | 2.4.21 | Язык приложения |
| Kotlin Multiplatform | 2.4.21 | Общий код для Android и iOS |
| Compose Multiplatform | 1.12.2 | Интерфейс |
| Material 3 | 1.12.0-alpha03 | Компоненты интерфейса |
| Navigation Compose | 2.10.0 | Навигация между экранами |
| Lifecycle (ViewModel) | 2.11.0 | Состояние экранов |
| Ktor Client | 3.6.0 | Запросы к серверу (OkHttp на Android, Darwin на iOS) |
| kotlinx.serialization | 1.11.0 | JSON |
| kotlinx.coroutines | 1.11.0 | Асинхронность |
| kotlinx-datetime | 0.8.0 | Даты |
| SQLDelight | 2.4.1 | Локальная база SQLite с типобезопасными запросами |
| Multiplatform Settings | 1.3.0 | Хранение сессии и настроек устройства |
| Compose Resources | в составе Compose Multiplatform | Тексты интерфейса |
| MapLibre Compose | 0.20.0 | Карта |
| FileKit | 0.17.1 | Выбор фото из галереи, съёмка камерой, сжатие изображений, файлы приложения |
| Coil | 3.6.3 | Загрузка изображений |
| Firebase Cloud Messaging | BoM 35.2.0 | Приём push-уведомлений (только Android) |
| Google Services Gradle Plugin | 4.6.0 | Передаёт приложению настройки проекта Firebase |
| Android Gradle Plugin | 9.3.1 | Сборка Android |
| Gradle | 9.7.1 | Система сборки |

Android: минимальная версия SDK 24, целевая и версия компиляции — 37.
iOS: минимальная версия 15.5 (требование MapLibre).

## Внешние сервисы

| Сервис | Роль | Ключ доступа |
|---|---|---|
| Сервер проекта | Каталог, синхронизация, маршруты, подбор плана | Вход по почте и паролю |
| OpenFreeMap | Подложка карты: стили `liberty`, `bright`, `positron`, `dark` | Не нужен |
| Яндекс Карты, 2ГИС, Google Карты | Открытие точки по ссылке во внешнем приложении или браузере | Не нужен |
| Викисклад | Фотографии мест по ссылкам из каталога | Не нужен |
| Firebase Cloud Messaging | Доставка напоминаний от сервера | `google-services.json` |
