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
3. **Плеер (`Media3 ExoPlayer`), защита от гонок и память:**
   - Каждый экземпляр `ExoPlayer` обязан владеть собственным приватным `DefaultTrackSelector`; освобождать `exoPlayer.release()` строго в отдельном `DisposableEffect(exoPlayer)` (никогда при смене серии!).
   - Хранить `userPausedManually` отдельно от `playWhenReady` и выставлять `exoPlayer.playWhenReady = shouldAutoPlay` **строго до** `setMediaItem()` и `prepare()` (иначе синхронный `STATE_BUFFERING` срывает автостарт); до рендера 1-го кадра (`!hasRenderedFirstFrame`) закрывать `SurfaceView` чёрным `Box(Color.Black)` против серой вспышки `YUV Y=16`, полностью удаляя его после 1-го кадра для сохранения `HWComposer` (`MEMC`).
   - Обязательна автопауза и сохранение позиции по `Lifecycle.Event.ON_STOP` (кнопка `HOME` на пульте).
   - Поддерживать коды пультов, аэромышей и геймпадов (`DPAD_CENTER`, `ENTER`, `NUMPAD_ENTER`, `BUTTON_A`, `MENU`, `INFO`, `MEDIA_NEXT`, `MEDIA_PREVIOUS`), а в `Modifier.tvClickable` требовать `sawDownWhileFocused && !longPressConsumed` на `ACTION_UP`, чтобы отпускание `OK` после открытия модалки удержанием не нажимало кнопку внутри модалки.
4. **Бесшовный `60/120 Гц` UI и раздельные загрузки вкладок:**
   - Никогда не считать устройство бюджетным по `availableProcessors() <= 4` (флагманские `4K 120 Гц` Smart TV имеют 4 ядра); определять `supportsFluidAnimations` по `!isLowRamDevice && (totalRamMb >= 1850 || is4kDisplay || supports120Hz || hasHardwareMemcChip)`.
   - Выезжающую боковую шторку держать предсмонтированной в `Modifier.graphicsLayer` (`0` рекомпозиций на кадр), вне `ScreenRoute.Player` разблокировать `60/120 Гц` через `TvCapabilitiesDetector.ensureFluidUiDisplayMode`, а для вкладок `Онлайн` и `Торренты` держать раздельные флаги загрузки и отменяемые `Job`.
5. **100% защита сериалов от повтора старых серий (Онлайн + Торренты):**
   - Запрещён любой откат на 1-ю серию или крупнейший файл пака (`maxByOrNull`) при отсутствии запрошенной серии — возвращать `emptyList()` / `-2` и честное уведомление.
   - Фильтровать клонированные заглушки балансеров по `streamIdentityKey` (удаляя и временные query-параметры `sig/token/expires`, и динамические сегменты `/s/<session_token>/`) и отсекать URL с чужим кодом эпизода; на торрентах сериалов ранжировать полные сезоны выше онгоингов (`[+8 серия]`) и сразу открывать окно выбора серии.
6. **Нулевая фоновая телеметрия и тикеты `#LIM-XXX` по кнопке:**
   - Никаких скрытых фоновых отправок логов — только ручная кнопка «Отправить лог» (`LimioTelemetry` с редактированием URL-токенов и magnet-хэшей), возвращающая пользователю номер `#LIM-XXX` (просмотр и закрытие через `./tools/limio_logs.sh`).
7. **Ресурсы Mac (16 ГБ RAM) и уборка:**
   - Запуск Gradle строго с `--max-workers=4 --no-daemon`.
   - После любых проверок на приставке или эмуляторе (`/Volumes/SSDHII/K1RO-Models/android-emulator`) обязательно гасить `qemu` и `adb kill-server`, проверяя отсутствие висячих процессов через `ps`, а сборочные кэши убирать в `~/.Trash`.
8. **Маршрутизация моделей Gemini 4 (Android / TV APK):**
   - Основная разработка фич, Media3, Compose UI и фиксы — **`Gemini 4 Neon (High)`** (или `Orchestrator`: `Neon High` + `Hydrogen High`); **`Carbon`** для повседневной сборки APK не использовать.
   - Перед публикацией релиза (`publish_update.sh`) — прогонять чистый аудит через субагента **`release-auditor`** (`model: pro`) или в новом чате на **`Gemini 4 Neon (Extra)`**.
   - Рутинные правки строк, ресурсов, типовых тестов — **`Gemini 4 Hydrogen (High)`** или субагент **`fast-worker`** (`model: flash`).
