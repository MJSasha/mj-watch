#!/usr/bin/env bash
set -euo pipefail
: "${GITHUB_REPOSITORY:?}" "${RUNNER_TEMP:?}"
out=${1:-dist/release}
channel=release
if [[ "${MJWATCH_DRY_RUN:-false}" == true && "${GITHUB_REF:-}" != refs/heads/main ]]; then
  channel=local-test
fi
SERVER_SUPPLY=$(python3 scripts/verify_release_artifact.py "$out" "$channel")
if [[ "${MJWATCH_DRY_RUN:-false}" == true ]]; then
  echo "Ready to publish $GITHUB_SHA at $(date -u +%FT%TZ)"
  exit 0
fi
[[ "${GITHUB_REF:-}" == refs/heads/main ]]
skip_reason=$(gh release download --repo "$GITHUB_REPOSITORY" --pattern update.json --output - | python3 -c '
import json
import re
import sys
from pathlib import Path

def version(manifest):
    name, code = manifest["versionName"], manifest["versionCode"]
    if not isinstance(name, str) or not re.fullmatch(r"\d+\.\d+\.\d+", name) or type(code) is not int or not 0 < code < 2**31:
        raise SystemExit("Invalid release version in update.json")
    return tuple(map(int, name.split("."))), code

published = json.load(sys.stdin)
candidate = json.loads(Path(sys.argv[1]).read_text())
latest_name, latest_code = version(published)
candidate_name, candidate_code = version(candidate)
if candidate_name <= latest_name or candidate_code <= latest_code:
    print("Skipping publication. Candidate {} ({}), latest {} ({}).".format(
        candidate["versionName"], candidate_code, published["versionName"], latest_code))
' "$out/update.json")
if [[ -n "$skip_reason" ]]; then
  echo "$skip_reason"
  exit 0
fi
VERSION_NAME=$(sed -n 's/^mjwatchVersionName=//p' gradle.properties)
CHANGES=$(awk -v version="$VERSION_NAME" '
  $0 == "## " version {current=1; next}
  /^## / && current {exit}
  current && NF {print}
' CHANGELOG.md)
[[ -n "$CHANGES" ]]
TAG="test-${GITHUB_RUN_NUMBER}"
SERVER_VERSION=${SERVER_SUPPLY#mjwatch-}
SERVER_VERSION=${SERVER_VERSION%-supply.zip}
cat > "$RUNNER_TEMP/release-notes.md" <<EOF
MJWatch $VERSION_NAME — стабильный выпуск.

Установка и обновление:
- MJWatch-mobile.apk — телефон и планшет.
- MJWatch-tv.apk — Android TV.
- Подписанная серверная поставка: mjwatch-$SERVER_VERSION-supply.zip.
- Устанавливайте APK поверх предыдущей версии: подпись совместима с опубликованными тестовыми выпусками, данные сохраняются.
- Проверить обновление можно в Настройки → Обновления. Установку подтверждает Android.

Что изменилось:
$CHANGES

FFmpeg распространяется по LGPL 2.1 или новее. [Исходники и пересборка](https://repo.maven.apache.org/maven2/io/put/media3-ffmpeg-decoder/1.11.1+1/media3-ffmpeg-decoder-1.11.1+1-ffmpeg-source.tar.xz).

Перед публикацией CI проверяет сборки Android, unit-тесты, lint, сервер и приложение на эмуляторах телефона и Android TV.

Публикация не вводит новую подпись APK или серверной поставки. Старые клиенты продолжают находить обновления: технические test-N и channel=testing сохранены как совместимый формат, сам GitHub Release не является prerelease и помечен Latest.

Вход на TV: https://github.com/$GITHUB_REPOSITORY/blob/$GITHUB_SHA/docs/testing/TV-QR.md
Приглашения ссылкой: https://github.com/$GITHUB_REPOSITORY/blob/$GITHUB_SHA/docs/testing/INVITATION-LINKS.md
Проверки TV-плеера: https://github.com/$GITHUB_REPOSITORY/blob/$GITHUB_SHA/docs/testing/issue-32-player/README.md
Исходники: $GITHUB_SHA. Контрольные суммы: SHA256SUMS.txt.
EOF

gh release create "$TAG" "$out/MJWatch-mobile.apk" "$out/MJWatch-tv.apk" "$out/update.json" \
  "$out/SHA256SUMS.txt" "$out/$SERVER_SUPPLY" --repo "$GITHUB_REPOSITORY" --target "$GITHUB_SHA" \
  --title "MJWatch $VERSION_NAME" --notes-file "$RUNNER_TEMP/release-notes.md" --latest
