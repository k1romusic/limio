#!/bin/bash
# Сборка, заводской аудит (12 гейтов) и архивация облегчённой версии LIMIO Lite (2 ГБ ОЗУ)
set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$PROJECT_DIR"

export JAVA_HOME="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"

VER_CODE=$(grep -E "versionCode\s*=" app/build.gradle.kts | head -n 1 | sed -E 's/[^0-9]*([0-9]+).*/\1/')
VER_NAME=$(grep -E "versionName\s*=" app/build.gradle.kts | head -n 1 | sed -E 's/.*"([^"]+)".*/\1/')
LITE_VER_NAME="${VER_NAME}-lite"

echo "=========================================================="
echo " 🚀 Сборка LIMIO Lite v${LITE_VER_NAME} (code ${VER_CODE})"
echo "=========================================================="

./gradlew clean testLiteDebugUnitTest testStandardDebugUnitTest lintVitalLiteRelease assembleLiteRelease --max-workers=4 --no-daemon

mkdir -p release
APK_NAME="LIMIO_Lite_v${VER_NAME}.apk"
APK_PATH="release/${APK_NAME}"
cp -f app/build/outputs/apk/lite/release/app-lite-release.apk "$APK_PATH"
find release -maxdepth 1 -name "LIMIO_Lite_v*.apk" ! -name "$APK_NAME" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true

# Заводской бинарный контроль (подпись v2/v3, манифест, ARM 32+64, 0% x86, Baseline Profile)
chmod +x "$SCRIPT_DIR/verify_apk_factory.sh"
"$SCRIPT_DIR/verify_apk_factory.sh" "$APK_PATH" "$VER_CODE" "$LITE_VER_NAME"

# Архивация APK и R8 mapping.txt на внешний SSDHII
if [ -d "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" ]; then
  find "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" -maxdepth 1 -name "LIMIO_Lite_v*.apk" ! -name "$APK_NAME" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true
  cp -f "$APK_PATH" "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/${APK_NAME}"
  if [ -f "app/build/outputs/mapping/liteRelease/mapping.txt" ]; then
    find "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026" -maxdepth 1 -name "LIMIO_Lite_mapping_v*.txt" ! -name "LIMIO_Lite_mapping_v${VER_NAME}.txt" -exec mv {} "$HOME/.Trash/" \; 2>/dev/null || true
    cp -f "app/build/outputs/mapping/liteRelease/mapping.txt" "/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/LIMIO_Lite_mapping_v${VER_NAME}.txt"
    echo "📦 Архив LIMIO Lite APK и R8 mapping.txt сохранены на /Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/"
  fi
fi

echo "✅ LIMIO Lite готов: $APK_PATH"
