# Частые команды приложения. `make help` — список.
.PHONY: help build install test contract

# Gradle нужен JDK; по умолчанию берётся тот, что поставляется с Android Studio.
export JAVA_HOME ?= /Applications/Android Studio.app/Contents/jbr/Contents/Home

# Адрес сервера для контрактного теста.
PLANNER_API_URL ?= http://localhost:8000

help: ## Показать список команд
	@grep -E '^[a-z-]+:.*##' $(MAKEFILE_LIST) | awk -F':.*## ' '{printf "  %-10s %s\n", $$1, $$2}'

build: ## Собрать отладочный APK
	./gradlew :androidApp:assembleDebug

install: ## Собрать и установить приложение на подключённый телефон или эмулятор
	./gradlew :androidApp:installDebug

test: ## Модульные тесты (без устройства и сервера)
	./gradlew :shared:testAndroidHostTest

contract: ## Проверить клиент приложения против запущенного сервера
	PLANNER_API_URL=$(PLANNER_API_URL) ./gradlew :shared:testAndroidHostTest --tests "com.tripplanner.ServerContractTest" --rerun
