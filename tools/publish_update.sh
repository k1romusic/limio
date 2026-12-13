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
echo " 🚀 Публикация OTA-обновления LIMIO v${VER_NAME} + Lite (code ${VER_CODE})"
echo "=========================================================="

for task in clean testStandardDebugUnitTest testLiteDebugUnitTest lintVitalStandardRelease lintVitalLiteRelease assembleStandardRelease assembleLiteRelease; do
  echo "▶ Gradle: $task"
  ./gradlew "$task" --max-workers=4 --no-daemon
done

mkdir -p release
APK_NAME="LIMIO_v${VER_NAME}.apk"
APK_PATH="release/${APK_NAME}"
LITE_APK_NAME="LIMIO_Lite_v${VER_NAME}.apk"
LITE_APK_PATH="release/${LITE_APK_NAME}"

cp -f app/build/outputs/apk/standard/release/app-standard-release.apk "$APK_PATH"
cp -f app/build/outputs/apk/lite/release/app-lite-release.apk "$LITE_APK_PATH"
find release -maxdepth 1 -name "LIMIO_v*.apk" ! -name "$APK_NAME" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true
find release -maxdepth 1 -name "LIMIO_Lite_v*.apk" ! -name "$LITE_APK_NAME" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true

# Заводской бинарный контроль обеих версий перед выкладкой на боевой сервер!
chmod +x "$SCRIPT_DIR/verify_apk_factory.sh"
"$SCRIPT_DIR/verify_apk_factory.sh" "$APK_PATH" "$VER_CODE" "$VER_NAME"
"$SCRIPT_DIR/verify_apk_factory.sh" "$LITE_APK_PATH" "$VER_CODE" "${VER_NAME}-lite"

# Сохраняем таблицы деобфускации R8 (mapping.txt) и резервные копии APK на внешний SSDHII
if [ -d "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" ]; then
  find "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" -maxdepth 1 -name "LIMIO_v*.apk" ! -name "$APK_NAME" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true
  find "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" -maxdepth 1 -name "LIMIO_Lite_v*.apk" ! -name "$LITE_APK_NAME" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true
  cp -f "$APK_PATH" "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/${APK_NAME}"
  cp -f "$LITE_APK_PATH" "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/${LITE_APK_NAME}"
  if [ -f "app/build/outputs/mapping/standardRelease/mapping.txt" ]; then
    find "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" -maxdepth 1 -name "LIMIO_mapping_v*.txt" ! -name "LIMIO_mapping_v${VER_NAME}.txt" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true
    cp -f "app/build/outputs/mapping/standardRelease/mapping.txt" "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/LIMIO_mapping_v${VER_NAME}.txt"
  fi
  if [ -f "app/build/outputs/mapping/liteRelease/mapping.txt" ]; then
    find "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" -maxdepth 1 -name "LIMIO_Lite_mapping_v*.txt" ! -name "LIMIO_Lite_mapping_v${VER_NAME}.txt" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true
    cp -f "app/build/outputs/mapping/liteRelease/mapping.txt" "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/LIMIO_Lite_mapping_v${VER_NAME}.txt"
  fi
  echo "📦 Архивы Standard + Lite APK и R8 mapping.txt сохранены на /Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/"
fi

SHA256=$(shasum -a 256 "$APK_PATH" | awk '{print $1}')
SIZE_BYTES=$(stat -f%z "$APK_PATH")
LITE_SHA256=$(shasum -a 256 "$LITE_APK_PATH" | awk '{print $1}')
LITE_SIZE_BYTES=$(stat -f%z "$LITE_APK_PATH")

VPS_BASE_URL="https://31-187-64-184.sslip.io:8443/limio"
GH_APK_URL="https://github.com/k1romusic/limio-updates/releases/download/v${VER_NAME}/${APK_NAME}"
GH_LITE_APK_URL="https://github.com/k1romusic/limio-updates/releases/download/v${VER_NAME}/${LITE_APK_NAME}"

if ssh -o BatchMode=yes -o ConnectTimeout=6 k1ro-hosthatch "mkdir -p /var/www/limio" >/dev/null 2>&1; then
  APK_URL="${VPS_BASE_URL}/${APK_NAME}"
  LITE_APK_URL="${VPS_BASE_URL}/${LITE_APK_NAME}"
  VPS_AVAILABLE=1
else
  APK_URL="$GH_APK_URL"
  LITE_APK_URL="$GH_LITE_APK_URL"
  VPS_AVAILABLE=0
fi

python3 - "$VER_CODE" "$VER_NAME" "$APK_URL" "$SHA256" "$SIZE_BYTES" "$LITE_APK_URL" "$LITE_SHA256" "$LITE_SIZE_BYTES" "$NOTES" <<'PY'
import json, sys
code = int(sys.argv[1])
name = sys.argv[2]
url, sha, size = sys.argv[3], sys.argv[4], int(sys.argv[5])
lurl, lsha, lsize = sys.argv[6], sys.argv[7], int(sys.argv[8])
notes = [x.strip() for x in sys.argv[9].split(";") if x.strip()]

def write_manifest(path, vname, apk_url, sha256, sz):
    manifest = {
        "versionCode": code,
        "versionName": vname,
        "apkUrl": apk_url,
        "sha256": sha256,
        "apkSizeBytes": sz,
        "mandatory": False,
        "changelog": notes
    }
    with open(path, "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
        f.write("\n")

write_manifest("tools/version.json", name, url, sha, size)
write_manifest("tools/version_lite.json", f"{name}-lite", lurl, lsha, lsize)
print(f"Сформированы манифесты tools/version.json ({sha[:12]}...) и tools/version_lite.json ({lsha[:12]}...)")
PY

# 1. Публикация на скоростной HTTPS-сервер k1ro-hosthatch (работает мгновенно по SSH-ключу без лимитов GitHub)
if [ "$VPS_AVAILABLE" = "1" ]; then
  ssh -o BatchMode=yes k1ro-hosthatch "rm -f /var/www/limio/LIMIO_v*.apk /var/www/limio/LIMIO_Lite_v*.apk"
  scp -o BatchMode=yes "$APK_PATH" "$LITE_APK_PATH" "tools/version.json" "tools/version_lite.json" "tools/remote_config.json" k1ro-hosthatch:/var/www/limio/
  ssh -o BatchMode=yes k1ro-hosthatch "chmod 644 /var/www/limio/*"
  echo "✅ Опубликовано на основном HTTPS OTA-сервере:"
  echo "   Standard: ${VPS_BASE_URL}/version.json"
  echo "   Lite:     ${VPS_BASE_URL}/version_lite.json"
fi

# 2. Публикация в резервную витрину GitHub k1romusic/limio-updates по SSH-ключу
GH_SSH_SYNCED=0
GH_RAW_APK_URL="https://raw.githubusercontent.com/k1romusic/limio-updates/main/${APK_NAME}"
GH_RAW_LITE_APK_URL="https://raw.githubusercontent.com/k1romusic/limio-updates/main/${LITE_APK_NAME}"
if ssh -o BatchMode=yes -o ConnectTimeout=6 -T git@github.com 2>&1 | grep -qi "successfully authenticated"; then
  UPD_STAGE="$(mktemp -d)"
  python3 - "$VER_CODE" "$VER_NAME" "$GH_RAW_APK_URL" "$SHA256" "$SIZE_BYTES" "$GH_RAW_LITE_APK_URL" "$LITE_SHA256" "$LITE_SIZE_BYTES" "$NOTES" "$UPD_STAGE" <<'PYGH'
import json, os, sys
code = int(sys.argv[1])
name = sys.argv[2]
url, sha, size = sys.argv[3], sys.argv[4], int(sys.argv[5])
lurl, lsha, lsize = sys.argv[6], sys.argv[7], int(sys.argv[8])
notes = [x.strip() for x in sys.argv[9].split(";") if x.strip()]
stage = sys.argv[10]

def write_m(fname, vname, u, s, sz):
    with open(os.path.join(stage, fname), "w", encoding="utf-8") as f:
        json.dump({
            "versionCode": code,
            "versionName": vname,
            "apkUrl": u,
            "sha256": s,
            "apkSizeBytes": sz,
            "mandatory": False,
            "changelog": notes
        }, f, ensure_ascii=False, indent=2)
        f.write("\n")

write_m("version.json", name, url, sha, size)
write_m("version_lite.json", f"{name}-lite", lurl, lsha, lsize)
PYGH
  cp -f "tools/remote_config.json" "$UPD_STAGE/remote_config.json"
  cp -f "$APK_PATH" "$UPD_STAGE/${APK_NAME}"
  cp -f "$LITE_APK_PATH" "$UPD_STAGE/${LITE_APK_NAME}"
  printf "# LIMIO OTA Updates\n\nLatest release: **LIMIO v%s** & **LIMIO Lite v%s-lite** (code %s)\n" "$VER_NAME" "$VER_NAME" "$VER_CODE" > "$UPD_STAGE/README.md"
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
          LITE_APK_FILE="LIMIO_Lite_v${VER_NAME}.apk"
          if gh release view "v${VER_NAME}" >/dev/null 2>&1; then
            gh release upload "v${VER_NAME}" "$APK_FILE" "$LITE_APK_FILE" version.json version_lite.json remote_config.json --clobber
            gh release edit "v${VER_NAME}" --latest
          else
            gh release create "v${VER_NAME}" "$APK_FILE" "$LITE_APK_FILE" version.json version_lite.json remote_config.json \
              --title "LIMIO v${VER_NAME}" \
              --notes "Automatic OTA sync for LIMIO v${VER_NAME} (Standard + Lite)" \
              --latest
          fi
YML
  (
    cd "$UPD_STAGE"
    git init -q -b main
    git config user.name "k1romusic"
    git config user.email "k1romusic@users.noreply.github.com"
    git add README.md version.json version_lite.json remote_config.json "${APK_NAME}" "${LITE_APK_NAME}" .github/workflows/publish-release.yml
    git commit -q -m "Publish LIMIO v${VER_NAME} + Lite (code ${VER_CODE})"
    git push -f -q git@github.com:k1romusic/limio-updates.git main
  ) && { GH_SSH_SYNCED=1; echo "✅ Синхронизирована резервная HTTPS-витрина GitHub (Standard + Lite)"; }
  mv "$UPD_STAGE" "$HOME/.Trash/limio_upd_stage_$(date +%s)" 2>/dev/null || true
fi

# 3. Синхронизация исходников в закрытый репозиторий k1romusic/limio по SSH
if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
  git add -A
  if ! git diff --cached --quiet; then
    git commit -m "Release LIMIO v${VER_NAME} + Lite (code ${VER_CODE})"
  fi
  git push origin main || echo "⚠️ Не удалось отправить git push в k1romusic/limio"
fi

# 4. Резервная прямая синхронизация GitHub Releases (только если GitHub Actions в п.2 не сработал по SSH)
if [ "$GH_SSH_SYNCED" = "0" ] && gh auth status >/dev/null 2>&1; then
  if gh release view "v${VER_NAME}" --repo k1romusic/limio-updates >/dev/null 2>&1; then
    gh release upload "v${VER_NAME}" "$APK_PATH" "$LITE_APK_PATH" "tools/version.json" "tools/version_lite.json" "tools/remote_config.json" --clobber --repo k1romusic/limio-updates
  else
    gh release create "v${VER_NAME}" "$APK_PATH" "$LITE_APK_PATH" "tools/version.json" "tools/version_lite.json" "tools/remote_config.json" \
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

echo "✅ Готово! Автообновление LIMIO v${VER_NAME} (Standard + Lite) уже доступно по воздуху:"
echo "   Standard: $APK_URL"
echo "   Lite:     $LITE_APK_URL"
