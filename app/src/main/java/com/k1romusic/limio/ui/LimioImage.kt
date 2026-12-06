package com.k1romusic.limio.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.k1romusic.limio.network.LimioNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * R8-immune, low-RAM multi-mirror image loader built directly on LimioNetwork + BitmapFactory.
 * Automatically fails over across multiple TMDB image mirrors so posters, backdrops,
 * episode stills, and actor photos ALWAYS load even on DPI-filtered home networks.
 */
object LimioImageCache {

    private val IMAGE_MIRROR_HOSTS = listOf(
        "http://nmtmdb.duckdns.org/t/p/",
        "https://image.tmdb.org/t/p/",
        "http://nmapi.duckdns.org/t/p/",
        "https://imagetmdb.com/t/p/"
    )

    // 28 MB RAM cache cap (~180 compressed TV posters without pressuring 2 GB devices)
    private val memoryCache = object : LruCache<String, Bitmap>(28 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount / 1024
    }

    fun getFromMemory(url: String): ImageBitmap? {
        return synchronized(memoryCache) { memoryCache.get(url) }?.asImageBitmap()
    }

    suspend fun loadBitmap(cacheRoot: File, rawUrl: String, maxPixelDim: Int = 960): ImageBitmap? =
        withContext(Dispatchers.IO) {
            if (rawUrl.isBlank()) return@withContext null
            synchronized(memoryCache) { memoryCache.get(rawUrl) }?.let { return@withContext it.asImageBitmap() }

            val diskDir = File(cacheRoot, "limio_img_v2").apply { mkdirs() }
            val diskFile = File(diskDir, sha1Hex(rawUrl))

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
                    runCatching {
                        diskFile.writeBytes(fetched)
                        pruneDiskIfNeeded(diskDir)
                    }
                }
                fetched
            }

            if (bytes == null || bytes.isEmpty()) return@withContext null

            val decoded = decodeDownsampled(bytes, maxPixelDim) ?: return@withContext null
            synchronized(memoryCache) {
                memoryCache.put(rawUrl, decoded)
            }
            decoded.asImageBitmap()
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
        while (bounds.outWidth / sample > maxDim * 1.5 || bounds.outHeight / sample > maxDim * 1.5) {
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
    maxPixelDim: Int = 720
) {
    val context = LocalContext.current
    var bitmap by remember(url) { mutableStateOf(LimioImageCache.getFromMemory(url)) }

    LaunchedEffect(url) {
        if (bitmap == null && url.isNotBlank()) {
            bitmap = LimioImageCache.loadBitmap(context.cacheDir, url, maxPixelDim)
        }
    }

    val alpha by animateFloatAsState(
        targetValue = if (bitmap != null) 1f else 0f,
        animationSpec = tween(220),
        label = "imgFade"
    )

    val palette = LocalGlassPalette.current
    Box(modifier = modifier.background(palette.cardPlaceholder)) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = Modifier
                    .matchParentSize()
                    .alpha(alpha)
            )
        }
    }
}
