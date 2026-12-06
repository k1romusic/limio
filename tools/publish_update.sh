#!/bin/bash
# Автоматическая сборка, подпись и публикация OTA-обновления LIMIO «по воздуху»
# 1) Закрытый исходный код -> приватный репозиторий k1romusic/limio
# 2) Подписанный APK + version.json + remote_config.json -> витрина обновлений k1romusic/limio-updates

set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$PROJECT_DIR"

export JAVA_HOME="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"

VER_CODE=$(grep -E "versionCode\s*=" app/build.gradle.kts | head -n 1 | sed -E 's/[^0-9]*([0-9]+).*/\1/')
VER_NAME=$(grep -E "versionName\s*=" app/build.gradle.kts | head -n 1 | sed -E 's/.*"([^"]+)".*/\1/')
NOTES="${1:-Улучшение стабильности, скорости потоков и удобства управления с пульта}"

echo "=========================================================="
echo " 🚀 Публикация обновления LIMIO v${VER_NAME} (code ${VER_CODE})"
echo "=========================================================="

./gradlew testDebugUnitTest assembleRelease --max-workers=4 --no-daemon

mkdir -p release
APK_NAME="LIMIO_v${VER_NAME}.apk"
APK_PATH="release/${APK_NAME}"
cp -f app/build/outputs/apk/release/app-release.apk "$APK_PATH"

SHA256=$(shasum -a 256 "$APK_PATH" | awk '{print $1}')
SIZE_BYTES=$(stat -f%z "$APK_PATH")
APK_URL="https://github.com/k1romusic/limio-updates/releases/download/v${VER_NAME}/${APK_NAME}"

python3 - "$VER_CODE" "$VER_NAME" "$APK_URL" "$SHA256" "$SIZE_BYTES" "$NOTES" <<'PY'
import json, sys
code = int(sys.argv[1])
name = sys.argv[2]
url = sys.argv[3]
sha = sys.argv[4]
size = int(sys.argv[5])
raw_notes = sys.argv[6]
notes = [x.strip() for x in raw_notes.split(";") if x.strip()]

manifest = {
    "versionCode": code,
    "versionName": name,
    "apkUrl": url,
    "sha256": sha,
    "apkSizeBytes": size,
    "mandatory": False,
    "changelog": notes
}
with open("tools/version.json", "w", encoding="utf-8") as f:
    json.dump(manifest, f, ensure_ascii=False, indent=2)
print("Сформирован манифест tools/version.json (SHA-256:", sha[:16] + "...)")
PY

# 1. Отправка исходников в ЗАКРЫТЫЙ репозиторий k1romusic/limio
if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  git add -A
  if ! git diff --cached --quiet; then
    git commit -m "Release LIMIO v${VER_NAME} (code ${VER_CODE})"
  fi
  git push origin main
  echo "✅ Исходный код синхронизирован с закрытым репозиторием k1romusic/limio"
fi

# 2. Публикация APK и манифестов в GitHub Releases витрины k1romusic/limio-updates
if gh release view "v${VER_NAME}" --repo k1romusic/limio-updates >/dev/null 2>&1; then
  gh release upload "v${VER_NAME}" "$APK_PATH" "tools/version.json" "tools/remote_config.json" --clobber --repo k1romusic/limio-updates
else
  gh release create "v${VER_NAME}" "$APK_PATH" "tools/version.json" "tools/remote_config.json" \
    --repo k1romusic/limio-updates \
    --title "LIMIO v${VER_NAME}" \
    --notes "$NOTES"
fi

# Обновляем резервные version.json и remote_config.json в ветке main k1romusic/limio-updates через GitHub API
for fname in version.json remote_config.json; do
  EXISTING_SHA=$(gh api "repos/k1romusic/limio-updates/contents/${fname}" --jq '.sha' 2>/dev/null || true)
  B64_CONTENT=$(base64 -i "tools/${fname}" | tr -d '\n')
  if [ -n "$EXISTING_SHA" ]; then
    gh api --method PUT "repos/k1romusic/limio-updates/contents/${fname}" \
      -f message="Update ${fname} for v${VER_NAME}" \
      -f content="$B64_CONTENT" \
      -f sha="$EXISTING_SHA" >/dev/null
  else
    gh api --method PUT "repos/k1romusic/limio-updates/contents/${fname}" \
      -f message="Add ${fname} for v${VER_NAME}" \
      -f content="$B64_CONTENT" >/dev/null
  fi
done

# Чистим временные сборочные кэши в Корзину
TS=$(date +%s)
for d in .gradle .kotlin build app/build; do
  if [ -e "$d" ]; then
    mv "$d" "$HOME/.Trash/limio_cache_${d//\//_}_$TS"
  fi
done

echo "✅ Готово! Обновление LIMIO v${VER_NAME} уже доступно по воздуху на всех телевизорах:"
echo "   $APK_URL"
