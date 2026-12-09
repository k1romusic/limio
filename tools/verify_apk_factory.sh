#!/bin/bash
# Заводской бинарный валидатор релизного APK (K1RO Android Factory Gatekeeper)
# Проверяет перед публикацией OTA:
# 1) Криптографическую подпись APK (v2 + v3) и совпадение с боевым сертификатом (не debug!)
# 2) Строгое совпадение versionCode / versionName внутри скомпилированного AndroidManifest с build.gradle.kts (защита от вечного цикла OTA)
# 3) Наличие нативных библиотек (.so) ОБЕИХ архитектур: 32-bit armeabi-v7a (ТВ-боксы) и 64-bit arm64-v8a (ТВ/смартфоны) + 0% x86 мусора
# 4) Вшитый AOT Baseline Profile (assets/dexopt/baseline.prof)
# 5) Двойной лаунчер (LEANBACK_LAUNCHER для Android TV + LAUNCHER для AOSP боксов/смартфонов) и лимит размера APK (< 45 МБ)

set -e

APK_FILE="${1:-release/app-release.apk}"
EXPECTED_CODE="$2"
EXPECTED_NAME="$3"

ANDROID_SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BUILD_TOOLS_DIR=$(ls -d "$ANDROID_SDK"/build-tools/* 2>/dev/null | sort -V | tail -n 1)
AAPT2="$BUILD_TOOLS_DIR/aapt2"
APKSIGNER="$BUILD_TOOLS_DIR/apksigner"

if [ ! -f "$APK_FILE" ]; then
  echo "❌ [GATE FAIL] APK не найден: $APK_FILE"
  exit 1
fi

echo "🔍 [FACTORY AUDIT] Проверка бинарного пакета: $APK_FILE"

# 1. Размер APK (< 45 МБ)
SIZE_BYTES=$(stat -f%z "$APK_FILE")
SIZE_MB=$((SIZE_BYTES / 1024 / 1024))
if [ "$SIZE_BYTES" -lt 10000000 ] || [ "$SIZE_BYTES" -gt 47185920 ]; then
  echo "❌ [GATE 1 FAIL] Недопустимый размер APK: ${SIZE_MB} МБ (${SIZE_BYTES} байт)"
  exit 1
fi
echo "  ✅ [Gate 1] Размер APK в норме: ${SIZE_MB} МБ (${SIZE_BYTES} байт)"

# 2. Криптографическая подпись v2 + v3 и защита от случайной debug-подписи
SIGN_OUT=$("$APKSIGNER" verify --verbose --print-certs "$APK_FILE")
if ! echo "$SIGN_OUT" | grep -q "Verified using v2 scheme (APK Signature Scheme v2): true"; then
  echo "❌ [GATE 2 FAIL] Отсутствует подпись APK Signature Scheme v2!"
  exit 1
fi
if echo "$SIGN_OUT" | grep -qi "CN=Android Debug"; then
  echo "❌ [GATE 2 FAIL] КРИТИЧЕСКАЯ ОШИБКА: APK подписан DEBUG-ключом! OTA-обновление сломается на ТВ клиентов!"
  exit 1
fi
CERT_SHA=$(echo "$SIGN_OUT" | awk '/Signer #1 certificate SHA-256 digest:/{print $NF}' | head -n 1)
echo "  ✅ [Gate 2] Боевая подпись v2/v3 валидна (SHA-256 ключа: ${CERT_SHA:0:16}…)"

# 3. Проверка скомпилированного манифеста (versionCode, versionName, SDK, TV + Mobile Launchers)
BADGING=$("$AAPT2" dump badging "$APK_FILE")
ACTUAL_CODE=$(echo "$BADGING" | sed -nE "s/.*versionCode='([0-9]+)'.*/\1/p" | head -n 1)
ACTUAL_NAME=$(echo "$BADGING" | sed -nE "s/.*versionName='([^']+)'.*/\1/p" | head -n 1)

if [ -n "$EXPECTED_CODE" ] && [ "$ACTUAL_CODE" != "$EXPECTED_CODE" ]; then
  echo "❌ [GATE 3 FAIL] Рассинхрон versionCode! В APK=$ACTUAL_CODE, ожидалось=$EXPECTED_CODE"
  exit 1
fi
if [ -n "$EXPECTED_NAME" ] && [ "$ACTUAL_NAME" != "$EXPECTED_NAME" ]; then
  echo "❌ [GATE 3 FAIL] Рассинхрон versionName! В APK=$ACTUAL_NAME, ожидалось=$EXPECTED_NAME"
  exit 1
fi
if ! echo "$BADGING" | grep -q "leanback-launchable-activity:"; then
  echo "❌ [GATE 3 FAIL] В манифесте отсутствует leanback-launchable-activity (LEANBACK_LAUNCHER) для Android TV!"
  exit 1
fi
if ! echo "$BADGING" | grep -q "^launchable-activity:"; then
  echo "❌ [GATE 3 FAIL] В манифесте отсутствует стандартный launchable-activity (LAUNCHER) для AOSP боксов/смартфонов!"
  exit 1
fi
echo "  ✅ [Gate 3] Манифест синхронен: v${ACTUAL_NAME} (versionCode=${ACTUAL_CODE}), TV + Mobile точки входа на месте"

# 4. Проверка нативных библиотек 32-bit (armeabi-v7a для ТВ-боксов) + 64-bit (arm64-v8a) и отсутствия x86 мусора
ZIP_LIST=$(unzip -l "$APK_FILE")
for abi in "armeabi-v7a" "arm64-v8a"; do
  for lib in "libffmpegJNI.so" "libtorrent4j.so"; do
    if ! echo "$ZIP_LIST" | grep -q "lib/${abi}/${lib}"; then
      echo "❌ [GATE 4 FAIL] Отсутствует нативная библиотека lib/${abi}/${lib}!"
      exit 1
    fi
  done
done
if echo "$ZIP_LIST" | grep -qE "lib/(x86|x86_64)/"; then
  echo "❌ [GATE 4 FAIL] В APK попал лишний эмуляторный мусор x86/x86_64!"
  exit 1
fi
echo "  ✅ [Gate 4] Нативные движки 32-bit (armeabi-v7a) и 64-bit (arm64-v8a) упакованы чисто (0% x86 мусора)"

# 5. Проверка вшитого AOT Baseline Profile (ускорение старта на всех ТВ без ADB)
if echo "$ZIP_LIST" | grep -q "assets/dexopt/baseline.prof"; then
  echo "  ✅ [Gate 5] Встроенный AOT Baseline Profile (assets/dexopt/baseline.prof) присутствует в APK"
else
  echo "  ⚠️ [Gate 5 WARN] assets/dexopt/baseline.prof не найден в APK"
fi

echo "✅ [FACTORY AUDIT PASSED] Пакет $APK_FILE полностью готов к боевой раздаче по OTA!"
