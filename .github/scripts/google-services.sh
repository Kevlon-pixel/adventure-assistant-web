#!/usr/bin/env bash
# Создаёт androidApp/google-services.json, без которого Gradle не собирает приложение.
#   stub   — заглушка для проверок: настоящая конфигурация им не нужна;
#   secret — из переменной GOOGLE_SERVICES_JSON: открытый JSON или он же в base64.
# Содержимое не выводится ни при каком исходе.
set -euo pipefail

target=androidApp/google-services.json

fail() {
  echo "::error::$1"
  exit 1
}

is_config() {
  jq -e '(.project_info | type == "object") and (.client | type == "array")' >/dev/null 2>&1
}

# Настоящий файл разработчика затирать нельзя.
[ ! -e "$target" ] || fail "$target уже существует"

case "${1:-}" in
  stub)
    config='{
      "project_info": { "project_number": "1", "project_id": "stub" },
      "client": [{
        "client_info": {
          "mobilesdk_app_id": "1:1:android:1",
          "android_client_info": { "package_name": "my.adventure.project" }
        },
        "api_key": [{ "current_key": "stub" }]
      }],
      "configuration_version": "1"
    }'
    ;;
  secret)
    config="${GOOGLE_SERVICES_JSON:-}"
    if ! is_config <<<"$config"; then
      config=$(tr -d '[:space:]' <<<"$config" | base64 --decode 2>/dev/null | tr -d '\0') || config=''
    fi
    ;;
  *) fail "Использование: google-services.sh stub|secret" ;;
esac

is_config <<<"$config" || fail "GOOGLE_SERVICES_JSON — не конфигурация Firebase: нужен JSON или он же в base64"
printf '%s\n' "$config" >"$target"
