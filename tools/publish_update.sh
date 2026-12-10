#!/bin/bash
# Автоматическая сборка, подпись и публикация OTA-обновления LIMIO «по воздуху»
# 1) Скоростное HTTPS-зеркало для ТВ в РФ без VPN -> k1ro-hosthatch (https://31-187-64-184.sslip.io:8443/limio/)
# 2) Резервная витрина обновлений -> GitHub Releases k1romusic/limio-updates + закрытый код k1romusic/limio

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

./gradlew clean testDebugUnitTest lintVitalRelease assembleRelease --max-workers=4 --no-daemon

mkdir -p release
APK_NAME="LIMIO_v${VER_NAME}.apk"
APK_PATH="release/${APK_NAME}"
cp -f app/build/outputs/apk/release/app-release.apk "$APK_PATH"
find release -maxdepth 1 -name "LIMIO_v*.apk" ! -name "$APK_NAME" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true

# Заводской бинарный контроль перед выкладкой на боевой сервер!
chmod +x "$SCRIPT_DIR/verify_apk_factory.sh"
"$SCRIPT_DIR/verify_apk_factory.sh" "$APK_PATH" "$VER_CODE" "$VER_NAME"

# Сохраняем таблицу деобфускации R8 (mapping.txt) и резервную копию APK на внешний SSDHII до очистки build/
if [ -d "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" ]; then
  find "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" -maxdepth 1 -name "LIMIO_v*.apk" ! -name "$APK_NAME" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true
  cp -f "$APK_PATH" "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/${APK_NAME}"
  if [ -f "app/build/outputs/mapping/release/mapping.txt" ]; then
    find "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" -maxdepth 1 -name "LIMIO_mapping_v*.txt" ! -name "LIMIO_mapping_v${VER_NAME}.txt" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true
    cp -f "app/build/outputs/mapping/release/mapping.txt" "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/LIMIO_mapping_v${VER_NAME}.txt"
    echo "📦 Архив APK и R8 mapping.txt сохранены на /Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/"
  fi
fi

SHA256=$(shasum -a 256 "$APK_PATH" | awk '{print $1}')
SIZE_BYTES=$(stat -f%z "$APK_PATH")

VPS_BASE_URL="https://31-187-64-184.sslip.io:8443/limio"
GH_APK_URL="https://github.com/k1romusic/limio-updates/releases/download/v${VER_NAME}/${APK_NAME}"

if ssh -o BatchMode=yes -o ConnectTimeout=6 k1ro-hosthatch "mkdir -p /var/www/limio" >/dev/null 2>&1; then
  APK_URL="${VPS_BASE_URL}/${APK_NAME}"
  VPS_AVAILABLE=1
else
  APK_URL="$GH_APK_URL"
  VPS_AVAILABLE=0
fi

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
    f.write("\n")
print("Сформирован манифест tools/version.json (SHA-256:", sha[:16] + "...)")
PY

# 1. Публикация на скоростной HTTPS-сервер k1ro-hosthatch (работает мгновенно по SSH-ключу без лимитов GitHub)
if [ "$VPS_AVAILABLE" = "1" ]; then
  ssh -o BatchMode=yes k1ro-hosthatch "rm -f /var/www/limio/LIMIO_v*.apk"
  scp -o BatchMode=yes "$APK_PATH" "tools/version.json" "tools/remote_config.json" k1ro-hosthatch:/var/www/limio/
  ssh -o BatchMode=yes k1ro-hosthatch "chmod 644 /var/www/limio/*"
  echo "✅ Опубликовано на основном HTTPS OTA-сервере: ${VPS_BASE_URL}/version.json"
fi

# 2. Публикация в резервную витрину GitHub k1romusic/limio-updates по SSH-ключу (стандартный HTTPS порт 443 + DoH без зависимости от gh OAuth!)
GH_RAW_APK_URL="https://raw.githubusercontent.com/k1romusic/limio-updates/main/${APK_NAME}"
if ssh -o BatchMode=yes -o ConnectTimeout=6 -T git@github.com 2>&1 | grep -qi "successfully authenticated"; then
  UPD_STAGE="$(mktemp -d)"
  python3 - "$VER_CODE" "$VER_NAME" "$GH_RAW_APK_URL" "$SHA256" "$SIZE_BYTES" "$NOTES" "$UPD_STAGE/version.json" <<'PYGH'
import json, sys
code = int(sys.argv[1])
name = sys.argv[2]
url = sys.argv[3]
sha = sys.argv[4]
size = int(sys.argv[5])
notes = [x.strip() for x in sys.argv[6].split(";") if x.strip()]
out_path = sys.argv[7]
manifest = {
    "versionCode": code,
    "versionName": name,
    "apkUrl": url,
    "sha256": sha,
    "apkSizeBytes": size,
    "mandatory": False,
    "changelog": notes
}
with open(out_path, "w", encoding="utf-8") as f:
    json.dump(manifest, f, ensure_ascii=False, indent=2)
    f.write("\n")
PYGH
  cp -f "tools/remote_config.json" "$UPD_STAGE/remote_config.json"
  cp -f "$APK_PATH" "$UPD_STAGE/${APK_NAME}"
  printf "# LIMIO OTA Updates\n\nLatest release: **LIMIO v%s** (code %s)\n" "$VER_NAME" "$VER_CODE" > "$UPD_STAGE/README.md"
  mkdir -p "$UPD_STAGE/.github/workflows"
  cat <<'YML' > "$UPD_STAGE/.github/workflows/publish-release.yml"
name: Sync Latest OTA Release

on:
  push:
    branches: [ main ]

permissions:
  contents: write

jobs:
  publish:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - name: Create or Update Latest GitHub Release
        env:
          GH_TOKEN: ${{ secrets.GITHUB_TOKEN }}
        run: |
          VER_NAME=$(python3 -c 'import json; print(json.load(open("version.json"))["versionName"])')
          APK_FILE="LIMIO_v${VER_NAME}.apk"
          if gh release view "v${VER_NAME}" >/dev/null 2>&1; then
            gh release upload "v${VER_NAME}" "$APK_FILE" version.json remote_config.json --clobber
            gh release edit "v${VER_NAME}" --latest
          else
            gh release create "v${VER_NAME}" "$APK_FILE" version.json remote_config.json \
              --title "LIMIO v${VER_NAME}" \
              --notes "Automatic OTA sync for LIMIO v${VER_NAME}" \
              --latest
          fi
YML
  (
    cd "$UPD_STAGE"
    git init -q -b main
    git config user.name "k1romusic"
    git config user.email "k1romusic@users.noreply.github.com"
    git add README.md version.json remote_config.json "${APK_NAME}" .github/workflows/publish-release.yml
    git commit -q -m "Publish LIMIO v${VER_NAME} (code ${VER_CODE})"
    git push -f -q git@github.com:k1romusic/limio-updates.git main
  ) && echo "✅ Синхронизирована резервная HTTPS-витрина (порт 443 + DoH + GitHub Release): https://raw.githubusercontent.com/k1romusic/limio-updates/main/version.json"
  mv "$UPD_STAGE" "$HOME/.Trash/limio_upd_stage_$(date +%s)" 2>/dev/null || true
fi

# 3. Синхронизация исходников в закрытый репозиторий k1romusic/limio по SSH (независимо от gh OAuth)
if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  git add -A
  if ! git diff --cached --quiet; then
    git commit -m "Release LIMIO v${VER_NAME} (code ${VER_CODE})"
  fi
  git push origin main || echo "⚠️ Не удалось отправить git push в k1romusic/limio"
fi

# 4. Дополнительная прямая синхронизация GitHub Releases (если активна сессия gh CLI)
if gh auth status >/dev/null 2>&1; then

  if gh release view "v${VER_NAME}" --repo k1romusic/limio-updates >/dev/null 2>&1; then
    gh release upload "v${VER_NAME}" "$APK_PATH" "tools/version.json" "tools/remote_config.json" --clobber --repo k1romusic/limio-updates
  else
    gh release create "v${VER_NAME}" "$APK_PATH" "tools/version.json" "tools/remote_config.json" \
      --repo k1romusic/limio-updates \
      --title "LIMIO v${VER_NAME}" \
      --notes "$NOTES"
  fi
  echo "✅ GitHub Releases k1romusic/limio-updates синхронизированы"
fi

# Чистим временные сборочные кэши в Корзину
TS=$(date +%s)
for d in .gradle .kotlin build app/build; do
  if [ -e "$d" ]; then
    mv "$d" "$HOME/.Trash/limio_cache_${d//\//_}_$TS"
  fi
done

echo "✅ Готово! Автообновление LIMIO v${VER_NAME} уже доступно по воздуху на всех телевизорах:"
echo "   $APK_URL"
