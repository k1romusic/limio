package com.k1romusic.limio.util

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.provider.Settings
import android.view.Display
import com.k1romusic.limio.BuildConfig
import java.util.Locale
import kotlin.math.roundToInt

enum class MemcSupportKind {
    /** Built-in Smart TV SoC with confirmed hardware MEMC / MJC / FRC engine */
    BUILTIN_TV_CHIP,
    /** External HDMI Android TV Box / Stick — MEMC is performed by the connected TV at 60/120Hz, plus AFR is available */
    HDMI_BOX_TO_TV,
    /** Phone / Tablet — no TV MEMC chip; uses high-refresh 90/120Hz cadence matching */
    NONE_MOBILE
}

data class TvCapabilities(
    val deviceModel: String,
    val socPlatform: String,
    val isTvDevice: Boolean,
    val displayWidth: Int,
    val displayHeight: Int,
    val maxRefreshRateHz: Float,
    val supportedRefreshRatesHz: List<Int>,
    val supports120Hz: Boolean,
    val supportsSeamless24pOrAfr: Boolean,
    // HDR capabilities
    val supportsDolbyVision: Boolean,
    val supportsHdr10Plus: Boolean,
    val supportsHdr10: Boolean,
    val supportsHlg: Boolean,
    val supportsWideColorGamut: Boolean,
    val maxLuminanceNits: Int,
    // Motion & AI Picture hardware
    val memcSupport: MemcSupportKind,
    val tvSystemMemcLevel: Int, // -1 = unknown/external TV, 0 = disabled in TV menu, >0 = active level in TV menu
    val hasAiUpscaler: Boolean,
    // Hardware video decoders
    val hwAv1: Boolean,
    val hwHevc10Bit: Boolean,
    val hwVp9Hdr: Boolean,
    val hwDolbyVisionDecoder: Boolean,
    // Audio & HDMI eARC/ARC passthrough capabilities
    val supportsDolbyAtmos: Boolean,
    val supportsDolbyDigitalPlus: Boolean,
    val supportsDts: Boolean,
    val hasSpatializer: Boolean,
    val hasHdmiAudioSink: Boolean,
    val isLowRamDevice: Boolean = false,
    val totalRamMb: Int = 4096
) {
    val is4kDisplay: Boolean get() = displayWidth >= 3200 || displayHeight >= 2000

    /**
     * True on modern Smart TVs (4K / 60-120Hz / MEMC) and >=2 GB boxes/phones where GPU-driven spring
     * animations run at locked 60/120 FPS; false on <=1.5 GB low-RAM sticks for maximum lightness.
     */
    val supportsFluidAnimations: Boolean
        get() = !isLowRamDevice && (totalRamMb >= 1850 || is4kDisplay || supports120Hz || hasHardwareMemcChip)

    val anyHdrSupported: Boolean
        get() = supportsDolbyVision || supportsHdr10Plus || supportsHdr10 || supportsHlg

    val hasHardwareMemcChip: Boolean
        get() = memcSupport == MemcSupportKind.BUILTIN_TV_CHIP

    val showMemcControls: Boolean
        get() = memcSupport != MemcSupportKind.NONE_MOBILE

    /**
     * True when the display does NOT support Dolby Vision (e.g. Samsung HDR10+ TVs or SDR TVs),
     * meaning hybrid DV+HDR10 streams MUST be decoded via HEVC HDR10/SDR to avoid purple/green colors!
     */
    val shouldFallbackDolbyVisionToHevc: Boolean
        get() = !supportsDolbyVision

    val resolutionSummary: String
        get() {
            val resName = when {
                displayWidth >= 7000 -> "8K Ultra HD"
                is4kDisplay -> "4K Ultra HD"
                displayWidth >= 1800 -> "Full HD 1080p"
                displayWidth > 0 -> "${displayWidth}×${displayHeight}"
                else -> "Авто"
            }
            val hzText = if (supports120Hz) "120 Гц" else "${maxRefreshRateHz.roundToInt().coerceAtLeast(60)} Гц"
            return "$resName · $hzText"
        }

    val hdrSummary: String
        get() {
            val badges = buildList {
                if (supportsDolbyVision) add("Dolby Vision")
                if (supportsHdr10Plus) add("HDR10+")
                if (supportsHdr10) add("HDR10")
                if (supportsHlg) add("HLG")
            }
            return if (badges.isEmpty()) {
                "SDR (стандартный цвет)"
            } else {
                val nits = if (maxLuminanceNits >= 250) " · до $maxLuminanceNits нит" else ""
                badges.joinToString(" · ") + nits
            }
        }

    val memcSummary: String
        get() = when (memcSupport) {
            MemcSupportKind.BUILTIN_TV_CHIP -> {
                val base = when {
                    tvSystemMemcLevel > 0 -> "Аппаратный чип MEMC активен (ур. $tvSystemMemcLevel)"
                    tvSystemMemcLevel == 0 -> "Чип MEMC есть (выключен в меню картинки ТВ)"
                    else -> "Аппаратная уплавнялка ТВ (MEMC)"
                }
                if (hasAiUpscaler) "$base · AI-апскейл" else base
            }
            MemcSupportKind.HDMI_BOX_TO_TV -> {
                "Не поддерживается приставкой (нет чипа MEMC)"
            }
            MemcSupportKind.NONE_MOBILE -> {
                if (maxRefreshRateHz >= 90f) "Плавный экран ${maxRefreshRateHz.roundToInt()} Гц"
                else "Стандартная развёртка 60 Гц"
            }
        }

    val codecsSummary: String
        get() = buildList {
            if (hwAv1) add("AV1")
            if (hwHevc10Bit) add("HEVC 10-bit")
            if (hwDolbyVisionDecoder) add("DV")
            if (hwVp9Hdr) add("VP9 HDR")
            add("H.264")
        }.joinToString(" · ")

    val audioSummary: String
        get() = buildList {
            if (supportsDolbyAtmos) add("Dolby Atmos")
            else if (supportsDolbyDigitalPlus) add("Dolby Digital+ 5.1")
            if (supportsDts) add("DTS")
            if (hasHdmiAudioSink) add("HDMI Audio")
            if (isEmpty()) add("Стерео + встроенный декодер 5.1")
        }.joinToString(" · ")

    val featureBadges: List<String>
        get() = buildList {
            add(if (is4kDisplay) "4K UHD" else "Full HD")
            if (supports120Hz) add("120 Гц")
            if (supportsDolbyVision) add("Dolby Vision")
            if (supportsHdr10Plus) add("HDR10+")
            else if (supportsHdr10) add("HDR10")
            if (memcSupport == MemcSupportKind.BUILTIN_TV_CHIP) add("MEMC ТВ")
            if (hasAiUpscaler) add("AI Upscale")
            if (hwAv1) add("AV1")
            if (supportsDolbyAtmos) add("Dolby Atmos")
            else if (supportsDolbyDigitalPlus) add("Dolby 5.1")
            if (supportsDts) add("DTS")
        }
}

object TvCapabilitiesDetector {

    @Volatile
    private var cached: TvCapabilities? = null

    fun detect(context: Context, activity: Activity? = null): TvCapabilities {
        val existing = cached
        if (existing != null && (activity == null || existing.displayWidth > 0)) {
            return existing
        }

        val appCtx = context.applicationContext
        val pm = appCtx.packageManager
        @Suppress("DEPRECATION")
        val isTv = pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)

        val soc = readSysProp("ro.board.platform")
            .ifBlank { readSysProp("ro.hardware") }
            .lowercase(Locale.ROOT)
        val abPartitions = readSysProp("ro.product.ab_ota_partitions").lowercase(Locale.ROOT)
        val model = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

        // 1. Display Modes & HDR Capabilities
        val display: Display? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && activity != null) {
                activity.display
            } else {
                val dm = appCtx.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
                dm?.getDisplay(Display.DEFAULT_DISPLAY)
            }
        }.getOrNull()

        var dispW = 1920
        var dispH = 1080
        var maxHz = 60f
        val hzSet = sortedSetOf<Int>()
        val hdrTypesSet = mutableSetOf<Int>()
        var maxNits = 0
        var wideColor = false

        if (display != null) {
            runCatching {
                val cur = display.mode
                dispW = cur.physicalWidth
                dispH = cur.physicalHeight
                for (m in display.supportedModes) {
                    if (m.physicalWidth > dispW) {
                        dispW = m.physicalWidth
                        dispH = m.physicalHeight
                    }
                    if (m.refreshRate > maxHz) maxHz = m.refreshRate
                    hzSet.add(m.refreshRate.roundToInt())
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        runCatching { m.supportedHdrTypes.forEach { hdrTypesSet.add(it) } }
                    }
                }
                @Suppress("DEPRECATION")
                val hdrCaps = display.hdrCapabilities
                if (hdrCaps != null) {
                    @Suppress("DEPRECATION")
                    hdrCaps.supportedHdrTypes?.forEach { hdrTypesSet.add(it) }
                    maxNits = hdrCaps.desiredMaxLuminance.roundToInt().coerceAtLeast(0)
                }
                wideColor = display.isWideColorGamut
            }
        }

        val hasDvDisplay = Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION in hdrTypesSet
        val hasHdr10Display = Display.HdrCapabilities.HDR_TYPE_HDR10 in hdrTypesSet
        val hasHlgDisplay = Display.HdrCapabilities.HDR_TYPE_HLG in hdrTypesSet
        val hasHdr10PlusDisplay = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS in hdrTypesSet

        // 2. Hardware Video Decoders (MediaCodecList — queried once and reused for audio check below)
        var hwAv1 = false
        var hwHevc10 = false
        var hwVp9Hdr = false
        var hwDvCodec = false
        var hasSmartTvVendorCodec = false

        val allCodecInfos = runCatching { MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos }.getOrDefault(emptyArray())
        runCatching {
            for (info in allCodecInfos) {
                if (info.isEncoder) continue
                val nameLow = info.name.lowercase(Locale.ROOT)
                val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.isHardwareAccelerated && !info.isSoftwareOnly
                } else {
                    !nameLow.startsWith("omx.google.") && !nameLow.startsWith("c2.android.")
                }
                if (!isHw) continue

                if (nameLow.startsWith("omx.ms.") || nameLow.startsWith("omx.mtk.") ||
                    nameLow.startsWith("c2.mtk.") || nameLow.startsWith("omx.rtk.") ||
                    nameLow.startsWith("c2.rtk.")
                ) {
                    hasSmartTvVendorCodec = true
                }

                for (type in info.supportedTypes) {
                    val t = type.lowercase(Locale.ROOT)
                    when {
                        t == "video/av01" -> hwAv1 = true
                        t == "video/dolby-vision" -> hwDvCodec = true
                        t == "video/hevc" -> {
                            val caps = runCatching { info.getCapabilitiesForType(type) }.getOrNull()
                            val has10 = caps?.profileLevels?.any {
                                it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                                    it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                        it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus)
                            } ?: true
                            if (has10) hwHevc10 = true
                        }
                        t.contains("vp9") -> {
                            val caps = runCatching { info.getCapabilitiesForType(type) }.getOrNull()
                            val hasHdr = caps?.profileLevels?.any {
                                it.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR ||
                                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                        it.profile == MediaCodecInfo.CodecProfileLevel.VP9Profile2HDR10Plus)
                            } ?: false
                            if (hasHdr) hwVp9Hdr = true
                        }
                    }
                }
            }
        }

        // 3. Hardware MEMC / MJC / FRC & AI Upscaler Detection
        val cr = appCtx.contentResolver
        val mjcLevel = listOf(
            "tv_picture_advance_video_mjc_effect",
            "tv_memc_level",
            "rtk_memc",
            "memc_level",
            "motion_smoothness"
        ).firstNotNullOfOrNull { key ->
            readSettingInt(cr, key)
        } ?: -1

        val aisrLevel = readSettingInt(cr, "tv_picture_video_aisr") ?: -1
        val aipqLevel = readSettingInt(cr, "is_support_aipq") ?: -1
        val hasTvPictureTable = readSettingInt(cr, "picture_mode") != null

        val isBuiltinSmartTvSoc = mjcLevel >= 0 ||
            hasTvPictureTable ||
            abPartitions.contains("frc") ||
            hasSmartTvVendorCodec ||
            soc.startsWith("mt58") || soc.startsWith("mt96") || soc.startsWith("mt99") ||
            soc.startsWith("m73") || soc.startsWith("m76") ||
            soc.startsWith("rtd28") || soc.startsWith("t96") || soc.startsWith("t98")

        val memcKind = when {
            !isTv -> MemcSupportKind.NONE_MOBILE
            isBuiltinSmartTvSoc -> MemcSupportKind.BUILTIN_TV_CHIP
            else -> MemcSupportKind.HDMI_BOX_TO_TV
        }

        // 4. Audio Capabilities (Dolby Atmos / E-AC3 / AC3 / DTS / Spatializer / HDMI eARC)
        var hasAtmos = false
        var hasDdPlus = false
        var hasDts = false
        var hasHdmiAudio = false
        var hasSpatializer = false

        runCatching {
            val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
                    val spat = am.spatializer
                    hasSpatializer = spat.isAvailable && spat.isEnabled
                    if (spat.isAvailable) hasAtmos = true
                }
                val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                for (dev in outs) {
                    if (dev.type == AudioDeviceInfo.TYPE_HDMI ||
                        dev.type == AudioDeviceInfo.TYPE_HDMI_ARC ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dev.type == AudioDeviceInfo.TYPE_HDMI_EARC)
                    ) {
                        hasHdmiAudio = true
                    }
                    for (enc in dev.encodings) {
                        when (enc) {
                            AudioFormat.ENCODING_E_AC3_JOC,
                            AudioFormat.ENCODING_DOLBY_TRUEHD -> {
                                hasAtmos = true
                                hasDdPlus = true
                            }
                            AudioFormat.ENCODING_E_AC3,
                            AudioFormat.ENCODING_AC3 -> hasDdPlus = true
                            AudioFormat.ENCODING_DTS,
                            AudioFormat.ENCODING_DTS_HD -> hasDts = true
                        }
                    }
                }
            }
            // Also check hardware OMX/Codec2 audio decoders on built-in Smart TVs (reuse cached codec list)
            for (info in allCodecInfos) {
                if (info.isEncoder) continue
                for (t in info.supportedTypes) {
                    when (t.lowercase(Locale.ROOT)) {
                        "audio/eac3-joc" -> {
                            hasAtmos = true
                            hasDdPlus = true
                        }
                        "audio/eac3", "audio/ac3" -> hasDdPlus = true
                        "audio/vnd.dts", "audio/vnd.dts.hd" -> hasDts = true
                    }
                }
            }
        }

        val supportsAfr = hzSet.any { it in 23..25 || it == 50 } || maxHz >= 119f

        var isLowRam = false
        var totalRamMb = 2048
        runCatching {
            val actMgr = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (actMgr != null) {
                isLowRam = actMgr.isLowRamDevice
                val mi = ActivityManager.MemoryInfo()
                actMgr.getMemoryInfo(mi)
                if (mi.totalMem > 0L) {
                    totalRamMb = (mi.totalMem / (1024L * 1024L)).toInt()
                }
            }
        }

        if (BuildConfig.IS_LITE_EDITION) {
            // Lite edition strictly enforces Low-RAM tier even on Chinese boxes whose patched /proc/meminfo spoofs 4 GB RAM!
            isLowRam = true
            totalRamMb = minOf(totalRamMb, 2048)
        }

        val result = TvCapabilities(
            deviceModel = model,
            socPlatform = soc.ifBlank { "arm" },
            isTvDevice = isTv,
            displayWidth = dispW,
            displayHeight = dispH,
            maxRefreshRateHz = maxHz,
            supportedRefreshRatesHz = hzSet.toList(),
            supports120Hz = maxHz >= 119f,
            supportsSeamless24pOrAfr = supportsAfr,
            supportsDolbyVision = hasDvDisplay && hwDvCodec,
            supportsHdr10Plus = hasHdr10PlusDisplay,
            supportsHdr10 = hasHdr10Display,
            supportsHlg = hasHlgDisplay,
            supportsWideColorGamut = wideColor,
            maxLuminanceNits = maxNits,
            memcSupport = memcKind,
            tvSystemMemcLevel = mjcLevel,
            hasAiUpscaler = aisrLevel > 0 || aipqLevel > 0,
            hwAv1 = hwAv1,
            hwHevc10Bit = hwHevc10,
            hwVp9Hdr = hwVp9Hdr,
            hwDolbyVisionDecoder = hwDvCodec,
            supportsDolbyAtmos = hasAtmos,
            supportsDolbyDigitalPlus = hasDdPlus,
            supportsDts = hasDts,
            hasSpatializer = hasSpatializer,
            hasHdmiAudioSink = hasHdmiAudio,
            isLowRamDevice = isLowRam,
            totalRamMb = totalRamMb
        )

        cached = result
        LimioLogger.info(
            "TV_CAPS",
            "Detected capabilities for ${result.deviceModel} (${result.socPlatform}): " +
                "screen=${result.resolutionSummary} | hdr=[${result.hdrSummary}] | " +
                "memc=${result.memcSupport}(lvl=${result.tvSystemMemcLevel}, ai=${result.hasAiUpscaler}) | " +
                "codecs=[${result.codecsSummary}] | audio=[${result.audioSummary}]"
        )
        return result
    }

    /**
     * Unlocks the highest smooth UI display mode (60 Hz or 120 Hz) at the active resolution whenever
     * browsing menus/cards — preventing PAL 50Hz/30Hz UI throttling and restoring 60/120Hz immediately
     * after exiting 24p cinema playback!
     */
    fun ensureFluidUiDisplayMode(activity: Activity?) {
        if (activity == null) return
        runCatching {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                activity.display
            } else {
                @Suppress("DEPRECATION")
                activity.windowManager.defaultDisplay
            } ?: return
            val cur = display.mode ?: return
            val sameResModes = display.supportedModes.filter {
                it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight
            }
            if (sameResModes.isEmpty()) return
            val bestUiMode = sameResModes
                .filter { it.refreshRate >= 59f }
                .maxByOrNull { it.refreshRate }
                ?: sameResModes.maxByOrNull { it.refreshRate }
                ?: return
            val params = activity.window.attributes
            val needsSwitch = cur.refreshRate < 58.5f ||
                (bestUiMode.refreshRate > cur.refreshRate + 1.5f) ||
                (params.preferredDisplayModeId != 0 && params.preferredDisplayModeId != bestUiMode.modeId)
            if (needsSwitch && params.preferredDisplayModeId != bestUiMode.modeId) {
                params.preferredDisplayModeId = bestUiMode.modeId
                activity.window.attributes = params
                LimioLogger.info(
                    "TV_CAPS",
                    "Unlocked fluid UI display mode: ${bestUiMode.physicalWidth}x${bestUiMode.physicalHeight}@${bestUiMode.refreshRate}Hz (was ${cur.refreshRate}Hz)"
                )
            }
        }
    }

    private fun readSettingInt(cr: android.content.ContentResolver, key: String): Int? {
        return runCatching { Settings.Global.getInt(cr, key) }.getOrNull()
            ?: runCatching { Settings.System.getInt(cr, key) }.getOrNull()
    }

    @android.annotation.SuppressLint("PrivateApi")
    private fun readSysProp(key: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (key == "ro.soc.model" || key == "ro.board.platform")
        ) {
            val publicSoc = runCatching { Build.SOC_MODEL.orEmpty().trim() }.getOrDefault("")
            if (publicSoc.isNotBlank() && !publicSoc.equals("unknown", ignoreCase = true)) {
                return publicSoc
            }
        }
        return runCatching {
            val cls = Class.forName("android.os.SystemProperties")
            val m = cls.getMethod("get", String::class.java, String::class.java)
            (m.invoke(null, key, "") as? String).orEmpty()
        }.getOrDefault("")
    }
}
