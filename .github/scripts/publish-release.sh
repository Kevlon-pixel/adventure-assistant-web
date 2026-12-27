#!/usr/bin/env bash
# Публикует APK в GitHub Releases. Для main это один предварительный релиз main-latest,
# который обновляется на месте; для тега v* — отдельный постоянный релиз.
#   publish-release.sh <файл APK>
#
# Каждый шаг можно повторить: оборванный запуск оставляет черновик, и следующий доводит его
# до публикации. Успех — только если опубликованный релиз содержит именно этот APK.
set -euo pipefail

apk=$1
name=$(basename "$apk")
digest="sha256:$(sha256sum "$apk" | cut -d' ' -f1)"
short_sha=${GITHUB_SHA:0:7}
notes="Сборка $GITHUB_RUN_NUMBER из коммита [$short_sha]($GITHUB_SERVER_URL/$GITHUB_REPOSITORY/commit/$GITHUB_SHA)."

if [ "$GITHUB_REF_TYPE" = tag ]; then
  tag=$GITHUB_REF_NAME
  title=$tag
  prerelease=false
else
  tag=main-latest
  title="Последняя сборка main: $GITHUB_RUN_NUMBER, $short_sha"
  prerelease=true
fi

view() {
  gh release view "$tag" --json assets,author,isDraft --jq "$1"
}

# Запрос отдельно от поиска: сбой сети останавливает скрипт, а не сходит за «релиза ещё нет».
releases=$(gh release list --limit 1000 --json tagName --jq '.[].tagName')
if ! grep -Fxq "$tag" <<<"$releases"; then
  gh release create "$tag" --draft --prerelease="$prerelease" --target "$GITHUB_SHA" \
    --title "$title" --notes "$notes"
fi

draft=$(view .isDraft)
author=$(view .author.login)
if [ "$draft" = true ] && [ "$author" != 'github-actions[bot]' ]; then
  echo "::error::Черновик релиза $tag создан вручную: опубликуйте или удалите его и повторите запуск"
  exit 1
fi

# Повторный запуск старого коммита сохраняет свой номер и не должен заменить более новую сборку.
published=$(view '[select(.isDraft | not) | .assets[] | select(.state == "uploaded") | .name
  | capture("-(?<build>[0-9]+)-[0-9a-f]{7}\\.apk$").build | tonumber] | max // 0')
if [ "$published" -gt "$GITHUB_RUN_NUMBER" ]; then
  # Второй APK или тег на другом коммите — след оборванной публикации: довести её может только её запуск.
  apks=$(view '.assets[].name | select(test("^trip-planner-.*\\.apk$"))')
  complete=true
  [[ "$apks" != *$'\n'* ]] || complete=false
  if [ "$GITHUB_REF_TYPE" = branch ]; then
    tag_sha=$(gh api "repos/$GITHUB_REPOSITORY/git/matching-refs/tags/$tag" \
      --jq ".[] | select(.ref == \"refs/tags/$tag\") | .object.sha")
    [[ -n "$tag_sha" && "$apks" == *"-${tag_sha:0:7}.apk" ]] || complete=false
  fi
  if [ "$complete" = false ]; then
    echo "::error::Публикация более новой сборки не закончена, повторите запуск самой новой из них: ${apks//$'\n'/, }"
    exit 1
  fi
  echo "::notice::Опубликована более новая сборка $published, релиз не изменён"
  exit
fi

gh release upload "$tag" "$apk" --clobber

if [ "$GITHUB_REF_TYPE" = branch ]; then
  refs="repos/$GITHUB_REPOSITORY/git"
  tag_exists=$(gh api "$refs/matching-refs/tags/$tag" --jq "any(.[]; .ref == \"refs/tags/$tag\")")
  if [ "$tag_exists" = true ]; then
    gh api --silent --method PATCH "$refs/refs/tags/$tag" -f sha="$GITHUB_SHA" -F force=true
  else
    gh api --silent --method POST "$refs/refs" -f ref="refs/tags/$tag" -f sha="$GITHUB_SHA"
  fi
fi

# Описание релиза, который человек опубликовал сам, остаётся за ним.
if [ "$author" = 'github-actions[bot]' ]; then
  gh release edit "$tag" --draft=false --prerelease="$prerelease" --title "$title" --notes "$notes"
fi

# Прежние APK удаляются последними: до этого момента есть что скачать.
view '.assets[].name | select(test("^trip-planner-.*\\.apk$"))' | while IFS= read -r asset; do
  [ "$asset" = "$name" ] || gh release delete-asset "$tag" "$asset" --yes
done

# Черновик по этому адресу не отдаётся, поэтому ответ означает, что релиз опубликован.
actual=$(gh api "repos/$GITHUB_REPOSITORY/releases/tags/$tag" \
  --jq '.assets[] | select(.name | test("^trip-planner-.*\\.apk$")) | "\(.name) \(.state) \(.digest)"')
if [ "$actual" != "$name uploaded $digest" ]; then
  echo "::error::Релиз $tag опубликован не с тем APK, повторите запуск"
  exit 1
fi
