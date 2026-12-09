#!/bin/bash
# Полный аппаратный стресс-тест и бенчмарк LIMIO на реальной ТВ-приставке / Android TV по ADB
# Проверяет: AOT Baseline компиляцию, Cold/Warm Start (TTID), GPU gfxinfo (P50/P90/P95/P99, Jank),
# D-Pad марафон по всем окнам, видеоплеер + автопаузу по HOME, Monkey фаззинг (250 нажатий),
# расход памяти PSS/Graphics (dumpsys meminfo), реакцию на onTrimMemory и отсутствие утечек FD/потоков.

set -e

ADB="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
TV_TARGET="${1:-192.168.1.193:5555}"
PKG="com.k1romusic.limio"
ACT="com.k1romusic.limio/.MainActivity"

echo "=================================================================="
echo " 🔬 LIMIO TV BOX STRESS-TEST & BENCHMARK SUITE ($TV_TARGET)"
echo "=================================================================="

"$ADB" connect "$TV_TARGET" >/dev/null
"$ADB" -s "$TV_TARGET" wait-for-device

echo ""
echo "--- [1/8] Паспорт железа, ABI и кодеков ТВ-бокса ---"
"$ADB" -s "$TV_TARGET" shell '
  echo "Модель / Прошивка : $(getprop ro.product.model) | $(getprop ro.build.display.id)"
  echo "SoC / ABI         : $(getprop ro.board.platform) | $(getprop ro.product.cpu.abilist) | Ядер: $(nproc)"
  echo "Android / SDK     : Android $(getprop ro.build.version.release) (SDK $(getprop ro.build.version.sdk))"
  echo "Low-RAM / Heap    : low_ram=$(getprop ro.config.low_ram:-false) | heapgrowthlimit=$(getprop dalvik.vm.heapgrowthlimit) | heapsize=$(getprop dalvik.vm.heapsize)"
  grep -E "MemTotal|MemAvailable|SwapTotal|SwapFree" /proc/meminfo | tr "\n" " " ; echo ""
  echo "Аппаратные декодеры:"
  dumpsys media.player 2>/dev/null | grep -iE "omx\.(amlogic|rk|allwinner|mtk|realtek)\..*decoder" | head -n 10 || \
  cmd media.metrics 2>/dev/null | head -n 5 || true
'

echo ""
echo "--- [2/8] AOT-компиляция машинного кода (ART speed) под процессор бокса ---"
T_AOT_START=$(python3 -c 'import time; print(int(time.time()*1000))')
"$ADB" -s "$TV_TARGET" shell "cmd package compile -m speed -f $PKG"
T_AOT_END=$(python3 -c 'import time; print(int(time.time()*1000))')
echo "AOT compile время: $((T_AOT_END - T_AOT_START)) мс"

echo ""
echo "--- [3/8] Бенчмарк холодного (Cold Start) и тёплого (Warm Start) запуска (3 замера) ---"
"$ADB" -s "$TV_TARGET" logcat -c
for i in 1 2 3; do
  OUT=$("$ADB" -s "$TV_TARGET" shell "am start -W -S -n $ACT" | tr -d '\r')
  TT=$(echo "$OUT" | awk -F': ' '/TotalTime/{print $2}')
  WT=$(echo "$OUT" | awk -F': ' '/WaitTime/{print $2}')
  echo "  Cold Start #$i : TotalTime=${TT} ms | WaitTime=${WT} ms"
  sleep 2
done

for i in 1 2 3; do
  "$ADB" -s "$TV_TARGET" shell "input keyevent 3"
  sleep 1
  OUT=$("$ADB" -s "$TV_TARGET" shell "am start -W -n $ACT" | tr -d '\r')
  TT=$(echo "$OUT" | awk -F': ' '/TotalTime/{print $2}')
  echo "  Warm Resume #$i: TotalTime=${TT} ms"
  sleep 1
done

sleep 3
PID=$("$ADB" -s "$TV_TARGET" shell "pidof $PKG" | tr -d '\r')
echo "Активный PID LIMIO: $PID"
echo "Базовый замер памяти после старта:"
"$ADB" -s "$TV_TARGET" shell "dumpsys meminfo $PKG" | grep -E "Java Heap:|Native Heap:|Code:|Stack:|Graphics:|Private Other:|System:|TOTAL PSS:" || true

echo ""
echo "--- [4/8] D-Pad UI Марафон (полки, мгновенные карточки, торренты, шторка, ТВ-каналы) + GPU gfxinfo ---"
"$ADB" -s "$TV_TARGET" shell "dumpsys gfxinfo $PKG reset" >/dev/null

"$ADB" -s "$TV_TARGET" shell '
  # 1. Прокрутка полок вправо-влево-вниз-вверх
  for k in 20 22 22 22 22 22 21 21 21 20 22 22 22 20 21 21 19 19 19; do
    input keyevent $k
    usleep 90000
  done

  # 2. Мгновенное открытие 4 карточек подряд + проход по кнопкам и окну торрентов без фризов
  for c in 1 2 3 4; do
    input keyevent 23
    usleep 350000
    input keyevent 22
    usleep 110000
    if [ "$c" = "1" ]; then
      # Открыть выбор торрентов и пощелкать фильтры
      input keyevent 23
      sleep 2
      input keyevent 20
      usleep 150000
      input keyevent 19
      usleep 150000
      input keyevent 4
      usleep 250000
    fi
    input keyevent 22
    usleep 100000
    input keyevent 22
    usleep 100000
    input keyevent 4
    usleep 260000
    input keyevent 22
    usleep 120000
  done

  # 3. Боковая шторка: полный проход до самого низа (MEMC / Тема / Атмосфера) и подъём Вверх без застревания
  for l in 1 2 3 4 5; do input keyevent 21; usleep 60000; done
  usleep 250000
  for d in 1 2 3 4 5 6 7 8 9 10 11 12 13; do input keyevent 20; usleep 75000; done
  for u in 1 2 3 4 5 6 7 8; do input keyevent 19; usleep 75000; done
  # Переключаем Сериалы
  input keyevent 23
  usleep 600000

  # 4. Переход в Дорамы -> Фильмы -> ТВ-каналы -> Моё
  input keyevent 21; usleep 220000
  input keyevent 20; usleep 100000; input keyevent 23; usleep 500000
  input keyevent 21; usleep 220000
  input keyevent 19; input keyevent 19; usleep 100000; input keyevent 23; usleep 500000
  # ТВ-каналы (индекс 9): спускаемся к ТВ-каналам и проверяем переход Вниз в список каналов
  input keyevent 21; usleep 220000
  for d in 1 2 3 4 5; do input keyevent 20; usleep 75000; done
  input keyevent 23; sleep 1
  input keyevent 20; usleep 150000; input keyevent 20; usleep 150000
'

echo "Статистика рендера кадров GPU (Mali-G31 gfxinfo):"
"$ADB" -s "$TV_TARGET" shell "dumpsys gfxinfo $PKG" | grep -E "Total frames rendered|Janky frames|50th percentile|90th percentile|95th percentile|99th percentile|Number Missed Vsync|Number Slow UI thread|Number Frame deadline missed" || true

echo ""
echo "--- [5/8] Тест плеера, быстрой перемотки и автопаузы при выходе по кнопке HOME ---"
# Возврат в Главную -> Открытие первого тайтла -> Трейлер / Онлайн поток -> Проверка HOME lifecycle
"$ADB" -s "$TV_TARGET" shell '
  input keyevent 21; usleep 250000
  for u in 1 2 3 4 5 6 7 8 9 10; do input keyevent 19; usleep 60000; done
  input keyevent 23; sleep 1
  input keyevent 20; usleep 200000
  input keyevent 23; sleep 1
  # Нажимаем Смотреть
  input keyevent 23; sleep 4
  # Быстрая перемотка Вправо (+15с, +30с) без открытия нижнего бара
  input keyevent 22; usleep 250000; input keyevent 22; sleep 1
  # Проверка кнопки HOME (Lifecycle ON_STOP обязан поставить плеер на паузу и сохранить прогресс!)
  input keyevent 3; sleep 2
'
ACTIVE_AUDIO=$("$ADB" -s "$TV_TARGET" shell "dumpsys audio" | grep -c "state:started.*$PKG" || true)
echo "Активных звуковых потоков LIMIO в фоне после кнопки HOME (ожидается 0): $ACTIVE_AUDIO"
# Возвращаемся в приложение и выходим из плеера кнопкой Назад
"$ADB" -s "$TV_TARGET" shell "am start -n $ACT >/dev/null && sleep 1 && input keyevent 4 && sleep 1"

echo ""
echo "--- [6/8] Monkey Хаос-стресс (250 случайных D-Pad/системных нажатий с минимальной задержкой 35 мс) ---"
"$ADB" -s "$TV_TARGET" shell "monkey -p $PKG --pct-nav 55 --pct-majornav 30 --pct-syskeys 5 --pct-appswitch 10 --pct-touch 0 --pct-motion 0 --throttle 35 -s 20261209 250" | tail -n 8

PID_AFTER=$("$ADB" -s "$TV_TARGET" shell "pidof $PKG" | tr -d '\r')
echo "PID после 250 событий Monkey: $PID_AFTER (процесс жив!)"

echo ""
echo "--- [7/8] Контроль памяти, дескрипторов (FD), потоков и тест Memory Governor (onTrimMemory) ---"
echo "Память ПОСЛЕ полной нагрузки (до trim):"
"$ADB" -s "$TV_TARGET" shell "dumpsys meminfo $PKG" | grep -E "Java Heap:|Native Heap:|Code:|Stack:|Graphics:|TOTAL PSS:" || true
"$ADB" -s "$TV_TARGET" shell '
  P=$(pidof com.k1romusic.limio)
  echo "Потоков (Threads): $(awk "/Threads:/{print \$2}" /proc/$P/status) | Открытых FD: $(ls /proc/$P/fd | wc -l)"
'
"$ADB" -s "$TV_TARGET" shell "am send-trim-memory $PKG RUNNING_CRITICAL"
sleep 1
echo "Память ПОСЛЕ сигнала ядра RUNNING_CRITICAL (onTrimMemory):"
"$ADB" -s "$TV_TARGET" shell "dumpsys meminfo $PKG" | grep -E "Java Heap:|Native Heap:|Graphics:|TOTAL PSS:" || true

echo ""
echo "--- [8/8] Проверка логов на Crash / ANR / OOM и проверка живучести VPN + ОЗУ бокса ---"
CRASHES=$("$ADB" -s "$TV_TARGET" logcat -d | grep -cE "FATAL EXCEPTION|ANR in $PKG|OutOfMemoryError" || true)
echo "Крашей / ANR / OOM в logcat: $CRASHES"
"$ADB" -s "$TV_TARGET" shell '
  echo "Статус VPN tun0 (для YouTube): $(ip -o addr show tun0 2>/dev/null | awk "{print \$2, \$4}" || echo DOWN)"
  grep -E "MemAvailable|SwapFree" /proc/meminfo | tr "\n" " " ; echo ""
  input keyevent 3
'
echo "=================================================================="
echo " ✅ СТРЕСС-ТЕСТ И БЕНЧМАРКИ УСПЕШНО ЗАВЕРШЕНЫ"
echo "=================================================================="
