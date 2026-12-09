# LIMIO · Android & Android TV Project Rules (`AGENTS.md`)

При любой работе с проектом **LIMIO** (`com.k1romusic.limio`) ОБЯЗАТЕЛЬНО загружай и соблюдай глобальный мастер-скилл **`k1ro-android-factory`** (`/Users/denis/.gemini/config/skills/k1ro-android-factory/SKILL.md`).

## Обязательные правила релиза и стабильности LIMIO
1. **Защита от вечных циклов OTA-обновлений:**
   - Никогда не сравнивать версию обновления по заинлайненному `BuildConfig.VERSION_CODE` — только через живой `PackageManager` (`LimioUpdateManager.installedVersionCode(context)`) + сверку `SHA-256` установленного APK с манифестом `version.json`.
   - Автоустановка при старте строго выключена (`autoInstall = false` — пользователь всегда сам выбирает «Обновить сейчас / Позже / Пропустить»).
   - Всегда собирать релиз через `./tools/publish_update.sh "Описание изменений"` (`clean` + `testDebugUnitTest` + `lintVitalRelease` + `assembleRelease` + бинарный аудит `./tools/verify_apk_factory.sh` + бэкап APK и R8 `mapping.txt` на `/Volumes/SSDHII/Antigravity_Archive/tv_apps_2026/`).
2. **Совместимость со всеми ТВ-приставками (32-bit `armeabi-v7a` + 64-bit `arm64-v8a`):**
   - Большинство кастомных прошивок ТВ-боксов (`slimBOXtv` на `Amlogic S905W2/X3/X4`, `Allwinner`, `Rockchip`) работают в 32-битном режиме `armeabi-v7a` с GPU `Mali-G31`. Оба ABI обязаны присутствовать в APK (проверяется `verify_apk_factory.sh`), без `x86` мусора.
   - На внешних ТВ-приставках (`MemcSupportKind.HDMI_BOX_TO_TV`, `!tvCaps.hasHardwareMemcChip`) показывать честный статус `MEMC · не поддерживается`.
   - Фильтр торрентов по умолчанию всегда `Качество: Все` (`0`), `HDRip` классифицировать строго как `sdr` (`\bHDR(?:10\+?)?\b`), сортируя `1080p/720p SDR` наверх на Full HD телевизорах без скрытия раздач.
3. **Плеер (`Media3 ExoPlayer`) и память:**
   - Каждый экземпляр `ExoPlayer` обязан владеть собственным приватным `DefaultTrackSelector`; освобождать `exoPlayer.release()` строго в отдельном `DisposableEffect(exoPlayer)` (никогда при смене серии!).
   - Обязательна автопауза и сохранение позиции по `Lifecycle.Event.ON_STOP` (кнопка `HOME` на пульте).
   - Поддерживать коды пультов, аэромышей и геймпадов (`DPAD_CENTER`, `ENTER`, `NUMPAD_ENTER`, `BUTTON_A`, `MENU`, `INFO`, `MEDIA_NEXT`, `MEDIA_PREVIOUS`).
4. **Ресурсы Mac (16 ГБ RAM) и уборка:**
   - Запуск Gradle строго с `--max-workers=4 --no-daemon`.
   - После любых проверок на приставке или эмуляторе (`/Volumes/SSDHII/K1RO-Models/android-emulator`) обязательно гасить `qemu` и `adb kill-server`, проверяя отсутствие висячих процессов через `ps`, а сборочные кэши убирать в `~/.Trash`.
