#!/bin/bash
# Удобный запуск Android / Android TV эмуляторов с внешнего диска (/Volumes/SSDHII/K1RO-Models/android-emulator)
# При закрытии окна эмулятора или терминала автоматически завершает qemu и adb, не оставляя процессов в памяти.

export ANDROID_HOME="$HOME/Library/Android/sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export JAVA_HOME="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"
EMU_BIN="$ANDROID_HOME/emulator/emulator"
ADB_BIN="$ANDROID_HOME/platform-tools/adb"
SDKM_BIN="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
AVDM_BIN="$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager"
EXT_ROOT="/Volumes/SSDHII/K1RO-Models/android-emulator"

clear
echo "=========================================================="
echo "   📺 K1RO · ЗАПУСК ANDROID TV / БОКС ЭМУЛЯТОРА"
echo "   Хранилище образов: /Volumes/SSDHII/K1RO-Models"
echo "=========================================================="
echo ""

if [ ! -d "/Volumes/SSDHII" ]; then
  echo "❌ Внешний диск SSDHII сейчас не подключён!"
  echo "Подключите SSDHII (на нём лежат образы эмуляторов) и запустите файл снова."
  echo ""
  read -r -p "Нажмите Enter для выхода..."
  exit 1
fi

if [ ! -x "$EMU_BIN" ]; then
  echo "❌ Не найден бинарник эмулятора: $EMU_BIN"
  read -r -p "Нажмите Enter для выхода..."
  exit 1
fi

# Убираем служебные AppleDouble файлы ._* на exFAT, чтобы они не мешали списку AVD
dot_clean -m "$EXT_ROOT/avd" 2>/dev/null || rm -f "$EXT_ROOT/avd"/._* 2>/dev/null || true

stop_all_emulators() {
  echo ""
  echo "🧹 Завершаю эмулятор и освобождаю оперативную память..."
  "$ADB_BIN" devices 2>/dev/null | awk '/^emulator-/ {print $1}' | while read -r dev; do
    "$ADB_BIN" -s "$dev" emu kill 2>/dev/null || true
  done
  sleep 1
  pkill -TERM -f "qemu-system-.*-avd" 2>/dev/null || true
  "$ADB_BIN" kill-server 2>/dev/null || true
  echo "✅ Все процессы эмулятора и adb остановлены (0 МБ в RAM)."
}

launch_avd() {
  local avd_name="$1"
  local label="$2"
  echo ""
  echo "🚀 Запускаю: $label ($avd_name)"
  echo "💡 Режим ТВ 1920x1080 · 2 ГБ RAM · без сохранения тяжёлых RAM-снэпшотов."
  echo "🛑 Когда закончите проверку — просто закройте окно эмулятора (или нажмите Ctrl+C здесь),"
  echo "   все фоновые процессы завершатся автоматически."
  echo ""

  trap 'stop_all_emulators; exit 0' INT TERM HUP EXIT

  "$EMU_BIN" -avd "$avd_name" \
    -gpu host \
    -no-boot-anim \
    -no-snapshot-save \
    -skin 1920x1080 \
    -memory 2048

  trap - INT TERM HUP EXIT
  stop_all_emulators
}

install_apk_menu() {
  echo ""
  local script_root
  script_root="$(cd "$(dirname "$0")/.." && pwd)"
  local default_apk=""
  default_apk=$(ls -t "$script_root/release"/*.apk 2>/dev/null | head -n 1)
  if [ -n "$default_apk" ]; then
    echo "Найден свежий APK LIMIO:"
    echo "  $default_apk"
    read -r -p "Нажмите Enter, чтобы установить его, или перетащите другой .apk файл сюда: " apk_path
    apk_path="${apk_path:-$default_apk}"
  else
    read -r -p "Перетащите .apk файл в это окно и нажмите Enter: " apk_path
  fi
  apk_path=$(echo "$apk_path" | sed -e "s/^'//" -e "s/'$//" -e 's/^"//' -e 's/"$//')
  if [ ! -f "$apk_path" ]; then
    echo "❌ Файл не найден: $apk_path"
    return
  fi
  echo "📦 Устанавливаю $(basename "$apk_path")..."
  "$ADB_BIN" install -r "$apk_path"
  echo ""
  read -r -p "Готово! Нажмите Enter для выхода..."
}

download_legacy_tv_avd() {
  echo ""
  echo "📥 Докачка старого ARM64-образа Android TV 11 (API 30 — аналог старых Mi Box на Apple Silicon)"
  echo "⚠️  Примечание: для Android 9 (API 28) у Google нет ARM64-образа под чипы M1–M4 (только x86),"
  echo "   самый ранний официальный ARM64-образ для старых приставок — Android 11 (API 30). Нужен включённый VPN."
  read -r -p "Скачать на внешний диск SSDHII и создать профиль mibox_api30? [y/N]: " yn
  case "$yn" in
    [Yy]*)
      "$SDKM_BIN" "system-images;android-30;google_apis;arm64-v8a" && \
      echo "no" | "$AVDM_BIN" create avd -n "mibox_api30" -k "system-images;android-30;google_apis;arm64-v8a" --force && \
      echo "✅ Профиль mibox_api30 успешно создан на SSDHII!"
      ;;
  esac
  read -r -p "Нажмите Enter для выхода..."
}

HAS_LEGACY=0
if [ -d "$HOME/.android/avd/mibox_api30.avd" ]; then
  HAS_LEGACY=1
fi

echo "Доступные действия:"
echo "  [1] 📺 Запустить Android TV / Бокс 14 (API 34 · 1920x1080 — актуальный профиль с LIMIO)"
if [ "$HAS_LEGACY" -eq 1 ]; then
  echo "  [2] 📼 Запустить старый ТВ-бокс Android 11 (API 30 · проверка старых Mi Box)"
else
  echo "  [2] 📥 Докачать старый ТВ-профиль (Android 11 ARM64 под старые Mi Box — с VPN, сразу на SSDHII)"
fi
echo "  [3] 📦 Установить APK (LIMIO или любой другой) в открытый эмулятор"
echo "  [4] 🧹 Принудительно выключить зависшие эмуляторы и освободить RAM"
echo "  [0] Выход"
echo ""
read -r -p "Ваш выбор [1]: " choice
choice="${choice:-1}"

case "$choice" in
  1)
    launch_avd "t96_api34" "Android 14 · API 34 (Актуальный ТВ-бокс)"
    ;;
  2)
    if [ "$HAS_LEGACY" -eq 1 ]; then
      launch_avd "mibox_api30" "Android 11 · API 30 (Старый Mi Box профиль)"
    else
      download_legacy_tv_avd
    fi
    ;;
  3)
    install_apk_menu
    ;;
  4)
    stop_all_emulators
    read -r -p "Нажмите Enter для выхода..."
    ;;
  *)
    exit 0
    ;;
esac
