package com.k1romusic.limio.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.network.LimioNetwork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * R8-immune, low-RAM multi-mirror image loader tuned for 4-core Android TV & Smart TV SoCs:
 * - Stores GPU-prepared (`prepareToDraw`) ImageBitmap directly in LRU RAM cache (zero wrapper allocations)
 * - Sticky fastest-mirror promotion + 3-minute dead-mirror penalty box (eliminates repeated 4s timeouts)
 * - Deduplicates concurrent in-flight requests for the same poster URL
 * - Renders via pure DrawScope `drawImage(alpha = fadeAnim.value)` — ZERO recompositions during fade-in
 *   and ZERO offscreen RenderNode alpha layer flashes!
 */
object LimioImageCache {

    private val IMAGE_MIRROR_HOSTS = listOf(
        "http://nmtmdb.duckdns.org/t/p/",
        "https://image.tmdb.org/t/p/",
        "http://nmapi.duckdns.org/t/p/",
        "https://imagetmdb.com/t/p/"
    )

    private const val MIRROR_PENALTY_MS = 3 * 60_000L

    private data class CachedImg(
        val image: ImageBitmap,
        val sizeKb: Int,
        val wasDownsampled: Boolean,
        val maxDim: Int
    )

    // True on Standard >=2 GB Smart TVs (full 32-bit ARGB_8888 crispness); false on Lite or <=1.5 GB sticks (RGB_565)
    @Volatile
    private var useHighColor32Bit: Boolean = !BuildConfig.IS_LITE_EDITION

    // Global user-interaction cooldown stamp: updated directly from D-Pad key/scroll events with
    // ZERO Compose state invalidations so background image decoding & ambient effects yield immediately!
    @Volatile
    private var lastScrollInteractionMs: Long = 0L

    fun notifyScrollActivity() {
        lastScrollInteractionMs = System.currentTimeMillis()
    }

    fun isRecentlyScrolling(cooldownMs: Long = 550L): Boolean =
        (System.currentTimeMillis() - lastScrollInteractionMs) < cooldownMs

    // Dedicated low-priority decoder thread pool: Linux CFS always prioritizes MainThread & RenderThread
    // over JPEG decoding and prepareToDraw() on 4-core TV SoCs (1 worker on Lite, 2 on Standard).
    private val decodeWorkerCount = if (BuildConfig.IS_LITE_EDITION) 1 else 2
    private val decodeDispatcher = Executors.newFixedThreadPool(decodeWorkerCount) { runnable ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            runnable.run()
        }, "limio-img-decode").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }
    }.asCoroutineDispatcher()

    // Bounded decode semaphore + visible-load counter so background prefetch yields strictly to on-screen cards
    private val decodeSemaphore = Semaphore(decodeWorkerCount)
    private val activeVisibleLoads = AtomicInteger(0)
    private val diskPruneInFlight = AtomicBoolean(false)
    private val diskPruneExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST) }
            runnable.run()
        }, "limio-img-prune").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    // Sticky live mirror + penalty box so dead/blocked TMDB mirrors never stall every poster by 2.5-4s
    @Volatile
    private var preferredMirrorPrefix: String = ""
    private val mirrorCooldownUntilMs = ConcurrentHashMap<String, Long>()

    // Coalesces simultaneous prefetch + on-screen loads for the exact same URL|dim
    private val inFlightLoads = ConcurrentHashMap<String, CompletableDeferred<LoadedImageResult?>>()

    // Memoized SHA-1 disk filenames & initialized cache dir (zero repeated mkdirs() stat syscalls)
    private val urlHashCache = object : LruCache<String, String>(512) {}
    @Volatile
    private var initializedDiskDir: File? = null

    // 48 MB default RAM cache cap (dynamically tuned via configureForDevice: 12 MB on 1GB sticks, up to 68 MB on 4K/4GB TVs)
    private val memoryCache = object : LruCache<String, CachedImg>(48 * 1024) {
        override fun sizeOf(key: String, value: CachedImg): Int = value.sizeKb.coerceAtLeast(1)
    }

    fun configureForDevice(context: Context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val memClassMb = am.memoryClass.coerceAtLeast(64)
        val mi = ActivityManager.MemoryInfo()
        runCatching { am.getMemoryInfo(mi) }
        val totalRamMb = if (mi.totalMem > 0L) (mi.totalMem / (1024L * 1024L)).toInt() else 2048

        val lowRamProfile = BuildConfig.IS_LITE_EDITION || am.isLowRamDevice || memClassMb <= 128 || totalRamMb <= 1550
        useHighColor32Bit = !lowRamProfile

        val targetKb = if (lowRamProfile) {
            // 1 GB sticks: 12 MB; 2 GB Lite TV boxes: 18 MB holds ~50 native 342x513 RGB_565 posters without flicker
            if (totalRamMb >= 1750 && !am.isLowRamDevice) 18 * 1024 else 12 * 1024
        } else {
            // Modern 2GB..4GB+ TVs & 4K Smart TVs: 40..96 MB holds ~55–65 full-res 32-bit w500 posters in RAM
            // so vertical shelf scrolling stays razor-sharp at 60/120 FPS without dark placeholder flashes!
            val heapBudgetKb = (memClassMb * 1024) * 28 / 100
            val floorKb = if (totalRamMb >= 3200) 56 * 1024 else 36 * 1024
            heapBudgetKb.coerceIn(floorKb, 96 * 1024)
        }
        synchronized(memoryCache) {
            memoryCache.resize(targetKb)
        }
    }

    fun trimMemory(aggressive: Boolean) {
        synchronized(memoryCache) {
            if (aggressive) {
                memoryCache.evictAll()
            } else {
                memoryCache.trimToSize((memoryCache.maxSize() / 4).coerceAtLeast(1024))
            }
        }
    }

    fun getFromMemory(url: String, minMaxDim: Int = 0): ImageBitmap? {
        if (url.isBlank()) return null
        val hit = synchronized(memoryCache) { memoryCache.get(url) } ?: return null
        if (minMaxDim > 0 && hit.wasDownsampled && hit.maxDim < minMaxDim) return null
        return hit.image
    }

    fun effectiveMaxPixelDim(context: Context, requestedMaxDim: Int): Int {
        if (BuildConfig.IS_LITE_EDITION) {
            // Lite 2 GB profile: decode w342 posters 1:1 (342x513, since 513 <= 420*1.35=567) in compact RGB_565
            // (~350 KB/poster) and w1280 backdrops cleanly at 640x360 without crushing posters to 171x256!
            return when {
                requestedMaxDim <= 520 -> requestedMaxDim.coerceAtMost(380)
                requestedMaxDim <= 800 -> 420
                else -> 640
            }
        }
        // Standard edition: preserve full native resolution (zero 0.75x downscale on 1080p-UI 4K TVs!)
        return requestedMaxDim
    }

    data class LoadedImageResult(val bitmap: ImageBitmap, val fromNetwork: Boolean)

    suspend fun loadBitmap(cacheRoot: File, rawUrl: String, maxPixelDim: Int = 960): ImageBitmap? =
        loadBitmapDetailed(cacheRoot, rawUrl, maxPixelDim)?.bitmap

    fun recommendedPrefetchCardBudget(isBackdrop: Boolean = false): Int {
        if (BuildConfig.IS_LITE_EDITION) return if (isBackdrop) 4 else 10
        val maxKb = synchronized(memoryCache) { memoryCache.maxSize() }
        val estCardKb = if (isBackdrop) 1_100 else 1_500
        // Keep background pre-warming strictly <= 42% of RAM cache so it NEVER evicts visible top shelves!
        return ((maxKb * 0.42f) / estCardKb).toInt().coerceIn(8, 24)
    }

    /**
     * Background shelf pre-warmer: decodes and GPU-prepares (`prepareToDraw`) upcoming shelf posters into
     * RAM ahead of D-Pad scrolling, yielding whenever `shouldPause()`, recent scroll activity, or visible
     * on-screen poster loads are in progress!
     */
    suspend fun prefetchUrls(
        context: Context,
        urls: List<String>,
        requestedMaxDim: Int = 760,
        shouldPause: () -> Boolean = { false }
    ) = withContext(Dispatchers.IO) {
        val cacheDir = context.cacheDir
        val targetDim = effectiveMaxPixelDim(context, requestedMaxDim)
        for (u in urls) {
            if (u.isBlank() || getFromMemory(u, targetDim) != null) continue
            // Yield strictly OUTSIDE inFlightLoads so visible cards coalescing onto an in-flight prefetch can NEVER deadlock!
            while (shouldPause() || isRecentlyScrolling(850L) || activeVisibleLoads.get() > 0) {
                kotlinx.coroutines.delay(160L)
            }
            loadBitmapDetailed(cacheDir, u, targetDim, isPrefetch = true)
        }
    }

    suspend fun loadBitmapDetailed(
        cacheRoot: File,
        rawUrl: String,
        maxPixelDim: Int = 960,
        isPrefetch: Boolean = false
    ): LoadedImageResult? =
        withContext(Dispatchers.IO) {
            if (rawUrl.isBlank()) return@withContext null
            getFromMemory(rawUrl, maxPixelDim)?.let {
                return@withContext LoadedImageResult(it, fromNetwork = false)
            }

            if (!isPrefetch) activeVisibleLoads.incrementAndGet()
            try {
                val coalescedKey = "$rawUrl|$maxPixelDim"
                var finalResult: LoadedImageResult? = null
                while (true) {
                    coroutineContext.ensureActive()
                    val mem = getFromMemory(rawUrl, maxPixelDim)
                    if (mem != null) {
                        finalResult = LoadedImageResult(mem, fromNetwork = false)
                        break
                    }
                    val ownDeferred = CompletableDeferred<LoadedImageResult?>()
                    val existingInFlight = inFlightLoads.putIfAbsent(coalescedKey, ownDeferred)
                    if (existingInFlight != null) {
                        val awaited = try {
                            existingInFlight.await()
                        } catch (_: kotlinx.coroutines.CancellationException) {
                            // If OUR coroutine is still active, the coalesced owner (e.g. prefetchUrls) was cancelled:
                            // loop cleanly to take over loading instead of leaving a permanently blank poster!
                            coroutineContext.ensureActive()
                            continue
                        } catch (_: Throwable) {
                            null
                        }
                        finalResult = awaited
                        break
                    }

                    try {
                        val loaded = performLoadBitmapDetailed(cacheRoot, rawUrl, maxPixelDim)
                        ownDeferred.complete(loaded)
                        finalResult = loaded
                        break
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        // Remove before cancelling so any active waiter immediately takes ownership on retry
                        inFlightLoads.remove(coalescedKey, ownDeferred)
                        ownDeferred.cancel(ce)
                        throw ce
                    } catch (_: Throwable) {
                        ownDeferred.complete(null)
                        finalResult = null
                        break
                    } finally {
                        inFlightLoads.remove(coalescedKey, ownDeferred)
                    }
                }
                finalResult
            } finally {
                if (!isPrefetch) activeVisibleLoads.decrementAndGet()
            }
        }

    private suspend fun performLoadBitmapDetailed(
        cacheRoot: File,
        rawUrl: String,
        maxPixelDim: Int
    ): LoadedImageResult? {
        getFromMemory(rawUrl, maxPixelDim)?.let {
            return LoadedImageResult(it, fromNetwork = false)
        }

        val diskDir = ensureDiskCacheDir(cacheRoot)
        val diskFile = File(diskDir, cachedSha1Hex(rawUrl))
        var downloadedFromNet = false

        val bytes: ByteArray? = if (diskFile.exists() && diskFile.length() > 256L) {
            runCatching { diskFile.readBytes() }.getOrNull()
        } else {
            val candidates = buildMirrorCandidates(rawUrl)
            var fetched: ByteArray? = null
            val nowMs = System.currentTimeMillis()
            for ((prefix, candidateUrl) in candidates) {
                val b = LimioNetwork.getBytesCancellable(candidateUrl)
                if (b != null && b.size > 256) {
                    fetched = b
                    if (prefix.isNotEmpty()) {
                        preferredMirrorPrefix = prefix
                        mirrorCooldownUntilMs.remove(prefix)
                    }
                    break
                } else if (prefix.isNotEmpty()) {
                    mirrorCooldownUntilMs[prefix] = nowMs + MIRROR_PENALTY_MS
                }
            }
            if (fetched != null) {
                downloadedFromNet = true
                runCatching {
                    val tmpFile = File(
                        diskDir,
                        "${diskFile.name}.${System.nanoTime()}.${tmpSeq.incrementAndGet()}.tmp"
                    )
                    try {
                        tmpFile.writeBytes(fetched)
                        if (!tmpFile.renameTo(diskFile)) {
                            tmpFile.delete()
                        }
                    } catch (t: Throwable) {
                        runCatching { tmpFile.delete() }
                        throw t
                    }
                    pruneDiskIfNeeded(diskDir)
                }
            }
            fetched
        }

        if (bytes == null || bytes.isEmpty()) return null

        val decodedPair = decodeSemaphore.withPermit {
            getFromMemory(rawUrl, maxPixelDim)?.let { return@withPermit null }
            withContext(decodeDispatcher) {
                decodeDownsampled(bytes, maxPixelDim)?.also { (bmp, _) ->
                    // Pre-upload pixel buffer to hwui GPU texture cache on low-priority background thread
                    // so RenderThread & MainThread NEVER starve mid-scroll!
                    runCatching { bmp.prepareToDraw() }
                }
            }
        }
        if (decodedPair == null) {
            val memAlt = getFromMemory(rawUrl, maxPixelDim)
            if (memAlt != null) {
                return LoadedImageResult(memAlt, fromNetwork = false)
            }
            if (!downloadedFromNet) {
                runCatching { diskFile.delete() }
            }
            return null
        }
        val (decoded, wasDownsampled) = decodedPair
        val imgBitmap = decoded.asImageBitmap()
        val kb = (decoded.allocationByteCount / 1024).coerceAtLeast(1)
        synchronized(memoryCache) {
            val prev = memoryCache.get(rawUrl)
            // Never overwrite a sharper cached bitmap with a smaller downsampled decode of the same URL!
            if (prev == null || (!wasDownsampled && prev.wasDownsampled) || maxPixelDim >= prev.maxDim) {
                memoryCache.put(rawUrl, CachedImg(imgBitmap, kb, wasDownsampled, maxPixelDim))
            }
        }
        return LoadedImageResult(imgBitmap, fromNetwork = downloadedFromNet)
    }

    private fun ensureDiskCacheDir(cacheRoot: File): File {
        val existing = initializedDiskDir
        if (existing != null && existing.parentFile == cacheRoot && existing.exists()) {
            return existing
        }
        return File(cacheRoot, "limio_img_v2").apply {
            mkdirs()
            initializedDiskDir = this
        }
    }

    private fun buildMirrorCandidates(url: String): List<Pair<String, String>> {
        val tpIdx = url.indexOf("/t/p/")
        if (tpIdx == -1) return listOf("" to url)
        val rawPrefix = url.substring(0, tpIdx + "/t/p/".length)
        val tail = url.substring(tpIdx + "/t/p/".length) // e.g. "w500/abc.jpg"
        val allPrefixes = (listOf(rawPrefix) + IMAGE_MIRROR_HOSTS).distinct()
        val nowMs = System.currentTimeMillis()
        val sticky = preferredMirrorPrefix

        val healthy = ArrayList<Pair<String, String>>(allPrefixes.size)
        val penalized = ArrayList<Pair<String, String>>(allPrefixes.size)
        for (p in allPrefixes) {
            val pair = p to "$p$tail"
            val penaltyUntil = mirrorCooldownUntilMs[p] ?: 0L
            if (penaltyUntil > nowMs) {
                penalized.add(pair)
            } else if (p == sticky) {
                healthy.add(0, pair)
            } else {
                healthy.add(pair)
            }
        }
        return healthy + penalized
    }

    private fun decodeDownsampled(bytes: ByteArray, maxDim: Int): Pair<Bitmap, Boolean>? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxDim * 1.35 || bounds.outHeight / sample > maxDim * 1.35) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = if (useHighColor32Bit) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
        }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        bmp to (sample > 1)
    }.getOrNull()

    private fun cachedSha1Hex(s: String): String {
        synchronized(urlHashCache) {
            urlHashCache.get(s)?.let { return it }
        }
        val md = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        val hex = buildString(40) {
            for (b in md) {
                val v = b.toInt() and 0xFF
                append("0123456789abcdef"[v ushr 4])
                append("0123456789abcdef"[v and 0x0F])
            }
        }
        synchronized(urlHashCache) {
            urlHashCache.put(s, hex)
        }
        return hex
    }

    private val writeCounter = AtomicInteger(0)
    private val tmpSeq = AtomicInteger(0)

    private fun pruneDiskIfNeeded(dir: File) {
        if (writeCounter.incrementAndGet() % 50 != 0) return
        if (isRecentlyScrolling(1_000L)) return
        if (!diskPruneInFlight.compareAndSet(false, true)) return
        runCatching {
            diskPruneExecutor.execute {
                try {
                    runCatching {
                        val allFiles = dir.listFiles() ?: return@runCatching
                        val now = System.currentTimeMillis()
                        val cacheFiles = ArrayList<File>(allFiles.size)
                        for (f in allFiles) {
                            if (f.name.endsWith(".tmp")) {
                                if (now - f.lastModified() > 60_000L) {
                                    runCatching { f.delete() }
                                }
                            } else {
                                cacheFiles.add(f)
                            }
                        }
                        val maxFiles = if (BuildConfig.IS_LITE_EDITION) 180 else 380
                        val keepFiles = if (BuildConfig.IS_LITE_EDITION) 120 else 280
                        if (cacheFiles.size > maxFiles) {
                            // Snapshot lastModified BEFORE sorting so concurrent IO writes can NEVER violate TimSort contract!
                            cacheFiles.map { it to it.lastModified() }
                                .sortedBy { it.second }
                                .take(cacheFiles.size - keepFiles)
                                .forEach { (f, _) -> runCatching { f.delete() } }
                        }
                    }
                } finally {
                    diskPruneInFlight.set(false)
                }
            }
        }.onFailure {
            diskPruneInFlight.set(false)
        }
    }
}

@Composable
fun LimioRemoteImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    maxPixelDim: Int = 640,
    drawPlaceholder: Boolean = true
) {
    val palette = if (drawPlaceholder) LocalGlassPalette.current else null
    val placeholderColor = palette?.cardPlaceholder

    val context = LocalContext.current
    val effectiveMaxDim = remember(context, maxPixelDim) {
        LimioImageCache.effectiveMaxPixelDim(context, maxPixelDim)
    }

    // ULTRA-FAST RAM-HIT PATH: zero Animatable, zero LaunchedEffect, zero coroutine, zero overdraw!
    val memHit = remember(url, effectiveMaxDim) { LimioImageCache.getFromMemory(url, effectiveMaxDim) }
    if (memHit != null) {
        Canvas(modifier = modifier) {
            drawBlitImage(memHit, contentScale, 1f)
        }
        return
    }

    var bitmap by remember(url, effectiveMaxDim) { mutableStateOf<ImageBitmap?>(null) }
    val fadeAnim = remember(url, effectiveMaxDim) { Animatable(0f) }

    LaunchedEffect(url, effectiveMaxDim) {
        if (bitmap == null && url.isNotBlank()) {
            // Yield briefly while user is gliding across shelves so skipped cards cancel before touching
            // disk/network/decoder; capped at 240ms so held D-Pad scrolling still loads visible posters cleanly.
            if (LimioImageCache.isRecentlyScrolling(180L)) {
                var waitedMs = 0L
                while (LimioImageCache.isRecentlyScrolling(160L) && waitedMs < 240L) {
                    kotlinx.coroutines.delay(60L)
                    waitedMs += 60L
                }
            }
            val res = LimioImageCache.loadBitmapDetailed(context.cacheDir, url, effectiveMaxDim)
            if (res != null) {
                // Avoid triggering first-draw GPU mipmap upload right on a spring-launch frame
                if (LimioImageCache.isRecentlyScrolling(110L)) {
                    kotlinx.coroutines.delay(110L)
                }
                if (BuildConfig.IS_LITE_EDITION || !res.fromNetwork || LimioImageCache.isRecentlyScrolling(450L)) {
                    // Lite edition / disk hit / active scroll: snap directly to 1f (ZERO mid-scroll fade redraws!)
                    fadeAnim.snapTo(1f)
                    bitmap = res.bitmap
                } else {
                    fadeAnim.snapTo(0f)
                    bitmap = res.bitmap
                    fadeAnim.animateTo(1f, tween(durationMillis = 140, easing = FastOutSlowInEasing))
                }
            }
        }
    }

    // Pure Draw-Phase Canvas blit: placeholder is drawn ONLY when bitmap == null (ZERO overdraw once loaded!)
    Canvas(modifier = modifier) {
        val bmp = bitmap
        if (bmp == null) {
            if (placeholderColor != null) {
                drawRect(color = placeholderColor)
            }
            return@Canvas
        }
        val a = fadeAnim.value.coerceIn(0f, 1f)
        if (a < 0.995f && placeholderColor != null) {
            drawRect(color = placeholderColor)
        }
        if (a > 0.004f) {
            drawBlitImage(bmp, contentScale, a)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBlitImage(
    bmp: ImageBitmap,
    contentScale: ContentScale,
    alpha: Float
) {
    val dstW = size.width
    val dstH = size.height
    val srcW = bmp.width
    val srcH = bmp.height
    if (dstW <= 0f || dstH <= 0f || srcW <= 0 || srcH <= 0) return

    val blitFilterQuality = if (BuildConfig.IS_LITE_EDITION) FilterQuality.Low else FilterQuality.Medium

    if (contentScale == ContentScale.Fit) {
        val scale = min(dstW / srcW.toFloat(), dstH / srcH.toFloat())
        val outW = (srcW * scale).roundToInt().coerceAtLeast(1)
        val outH = (srcH * scale).roundToInt().coerceAtLeast(1)
        val dx = ((dstW - outW) * 0.5f).roundToInt()
        val dy = ((dstH - outH) * 0.5f).roundToInt()
        drawImage(
            image = bmp,
            dstOffset = IntOffset(dx, dy),
            dstSize = IntSize(outW, outH),
            alpha = alpha,
            filterQuality = blitFilterQuality
        )
    } else {
        val scale = max(dstW / srcW.toFloat(), dstH / srcH.toFloat())
        val cropSrcW = (dstW / scale).roundToInt().coerceIn(1, srcW)
        val cropSrcH = (dstH / scale).roundToInt().coerceIn(1, srcH)
        val sx = ((srcW - cropSrcW) / 2).coerceAtLeast(0)
        val sy = ((srcH - cropSrcH) / 2).coerceAtLeast(0)
        drawImage(
            image = bmp,
            srcOffset = IntOffset(sx, sy),
            srcSize = IntSize(cropSrcW, cropSrcH),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(dstW.roundToInt().coerceAtLeast(1), dstH.roundToInt().coerceAtLeast(1)),
            alpha = alpha,
            filterQuality = blitFilterQuality
        )
    }
}
