package com.k1romusic.limio.ui

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.k1romusic.limio.network.LimioNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * R8-immune, low-RAM multi-mirror image loader tuned for 4-core Android TV Box SoCs
 * (Amlogic S905W2 / S905X3 / S905X4, Allwinner H618, Rockchip RK3528, Mali-G31).
 * - Stores ImageBitmap directly in LRU RAM cache (zero wrapper allocations on recomposition)
 * - Caps concurrent BitmapFactory decodes via Semaphore(3) so D-Pad scrolling never starves UI thread
 * - Skips offscreen RenderNode alpha layers on cached/settled posters for 60 fps scrolling
 */
object LimioImageCache {

    private val IMAGE_MIRROR_HOSTS = listOf(
        "http://nmtmdb.duckdns.org/t/p/",
        "https://image.tmdb.org/t/p/",
        "http://nmapi.duckdns.org/t/p/",
        "https://imagetmdb.com/t/p/"
    )

    private data class CachedImg(val image: ImageBitmap, val sizeKb: Int)

    // Bounded decode concurrency: leaves CPU & memory bus headroom for 60 fps Compose UI on quad-core Cortex-A35/A53 boxes
    private val decodeSemaphore = Semaphore(3)

    // 48 MB default RAM cache cap (dynamically tuned via configureForDevice: 12 MB on 1GB sticks, up to 68 MB on 4K TVs)
    private val memoryCache = object : LruCache<String, CachedImg>(48 * 1024) {
        override fun sizeOf(key: String, value: CachedImg): Int = value.sizeKb.coerceAtLeast(1)
    }

    fun configureForDevice(context: Context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val memClassMb = am.memoryClass.coerceAtLeast(64)
        val targetKb = if (am.isLowRamDevice || memClassMb <= 128) {
            // 1 GB – 1.5 GB TV sticks: keep poster cache lean (12 MB) per Android TV Low-RAM guidelines
            12 * 1024
        } else {
            // Modern 2GB..4GB+ TVs & 4K Smart TVs: 28..68 MB holds ~300 RGB_565 posters in RAM so vertical
            // shelf scrolling NEVER evicts upper shelves or flashes dark placeholders on scroll-back!
            ((memClassMb * 1024) * 25 / 100).coerceIn(28 * 1024, 68 * 1024)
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

    fun getFromMemory(url: String): ImageBitmap? {
        if (url.isBlank()) return null
        return synchronized(memoryCache) { memoryCache.get(url) }?.image
    }

    fun effectiveMaxPixelDim(context: Context, requestedMaxDim: Int): Int {
        val screenW = context.resources.displayMetrics.widthPixels
        return if (screenW in 1..2000 && requestedMaxDim in 420..800) {
            (requestedMaxDim * 0.75f).toInt().coerceAtLeast(360)
        } else {
            requestedMaxDim
        }
    }

    data class LoadedImageResult(val bitmap: ImageBitmap, val fromNetwork: Boolean)

    suspend fun loadBitmap(cacheRoot: File, rawUrl: String, maxPixelDim: Int = 960): ImageBitmap? =
        loadBitmapDetailed(cacheRoot, rawUrl, maxPixelDim)?.bitmap

    /**
     * Background shelf pre-warmer: decodes and GPU-prepares (`prepareToDraw`) upcoming shelf posters into
     * RAM ahead of D-Pad scrolling so entering shelves render on Frame 0 with zero flicker or pop-in!
     */
    suspend fun prefetchUrls(context: Context, urls: List<String>, requestedMaxDim: Int = 520) =
        withContext(Dispatchers.IO) {
            val cacheDir = context.cacheDir
            val targetDim = effectiveMaxPixelDim(context, requestedMaxDim)
            for (u in urls) {
                if (u.isBlank()) continue
                if (getFromMemory(u) != null) continue
                loadBitmapDetailed(cacheDir, u, targetDim)
            }
        }

    suspend fun loadBitmapDetailed(cacheRoot: File, rawUrl: String, maxPixelDim: Int = 960): LoadedImageResult? =
        withContext(Dispatchers.IO) {
            if (rawUrl.isBlank()) return@withContext null
            synchronized(memoryCache) { memoryCache.get(rawUrl) }?.let {
                return@withContext LoadedImageResult(it.image, fromNetwork = false)
            }

            val diskDir = File(cacheRoot, "limio_img_v2").apply { mkdirs() }
            val diskFile = File(diskDir, sha1Hex(rawUrl))
            var downloadedFromNet = false

            val bytes: ByteArray? = if (diskFile.exists() && diskFile.length() > 256L) {
                runCatching { diskFile.readBytes() }.getOrNull()
            } else {
                val candidates = buildMirrorCandidates(rawUrl)
                var fetched: ByteArray? = null
                for (candidate in candidates) {
                    val b = LimioNetwork.getBytes(candidate)
                    if (b != null && b.size > 256) {
                        fetched = b
                        break
                    }
                }
                if (fetched != null) {
                    downloadedFromNet = true
                    runCatching {
                        diskFile.writeBytes(fetched)
                        pruneDiskIfNeeded(diskDir)
                    }
                }
                fetched
            }

            if (bytes == null || bytes.isEmpty()) return@withContext null

            val decoded = decodeSemaphore.withPermit {
                synchronized(memoryCache) { memoryCache.get(rawUrl) }?.let { return@withPermit null }
                decodeDownsampled(bytes, maxPixelDim)?.also { bmp ->
                    // Pre-upload pixel buffer to hwui GPU texture cache on IO thread so RenderThread NEVER stalls mid-scroll!
                    runCatching { bmp.prepareToDraw() }
                }
            }
            if (decoded == null) {
                return@withContext synchronized(memoryCache) { memoryCache.get(rawUrl) }?.let {
                    LoadedImageResult(it.image, fromNetwork = false)
                }
            }
            val imgBitmap = decoded.asImageBitmap()
            val kb = (decoded.allocationByteCount / 1024).coerceAtLeast(1)
            synchronized(memoryCache) {
                memoryCache.put(rawUrl, CachedImg(imgBitmap, kb))
            }
            LoadedImageResult(imgBitmap, fromNetwork = downloadedFromNet)
        }

    private fun buildMirrorCandidates(url: String): List<String> {
        val tpIdx = url.indexOf("/t/p/")
        if (tpIdx == -1) return listOf(url)
        val tail = url.substring(tpIdx + "/t/p/".length) // e.g. "w500/abc.jpg"
        return (listOf(url) + IMAGE_MIRROR_HOSTS.map { "$it$tail" }).distinct()
    }

    private fun decodeDownsampled(bytes: ByteArray, maxDim: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxDim * 1.35 || bounds.outHeight / sample > maxDim * 1.35) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }.getOrNull()

    private fun sha1Hex(s: String): String {
        val md = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        return md.joinToString("") { "%02x".format(it) }
    }

    @Volatile
    private var writeCounter = 0

    private fun pruneDiskIfNeeded(dir: File) {
        writeCounter++
        if (writeCounter % 40 != 0) return
        val files = dir.listFiles() ?: return
        if (files.size > 320) {
            files.sortedBy { it.lastModified() }.take(files.size - 240).forEach {
                runCatching { it.delete() }
            }
        }
    }
}

@Composable
fun LimioRemoteImage(
    url: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    maxPixelDim: Int = 640
) {
    val context = LocalContext.current
    val initialMemHit = remember(url) { LimioImageCache.getFromMemory(url) }
    var bitmap by remember(url) { mutableStateOf(initialMemHit) }
    val fadeAnim = remember(url) { Animatable(if (initialMemHit != null) 1f else 0f) }

    val effectiveMaxDim = remember(context, maxPixelDim) {
        LimioImageCache.effectiveMaxPixelDim(context, maxPixelDim)
    }

    LaunchedEffect(url) {
        if (bitmap == null && url.isNotBlank()) {
            val res = LimioImageCache.loadBitmapDetailed(context.cacheDir, url, effectiveMaxDim)
            if (res != null) {
                if (!res.fromNetwork) {
                    // Disk/RAM cache hit: snap immediately to 1f before setting bitmap so scrolling NEVER flashes!
                    fadeAnim.snapTo(1f)
                    bitmap = res.bitmap
                } else {
                    fadeAnim.snapTo(0f)
                    bitmap = res.bitmap
                    fadeAnim.animateTo(1f, tween(durationMillis = 170, easing = FastOutSlowInEasing))
                }
            }
        } else if (bitmap != null && fadeAnim.value < 1f) {
            fadeAnim.snapTo(1f)
        }
    }

    val palette = LocalGlassPalette.current
    Box(modifier = modifier.background(palette.cardPlaceholder)) {
        val bmp = bitmap
        if (bmp != null) {
            // Pass alpha directly to DrawScope Image shader (ZERO .alpha() offscreen RenderNode layer creation/teardown flicker!)
            Image(
                bitmap = bmp,
                contentDescription = contentDescription,
                contentScale = contentScale,
                alpha = fadeAnim.value,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}
