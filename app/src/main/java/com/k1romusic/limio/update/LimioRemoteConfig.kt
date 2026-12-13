package com.k1romusic.limio.update

import android.content.Context
import com.k1romusic.limio.network.LimioNetwork
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.optCleanString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Hot-updatable Remote Mirror Configuration:
 * Allows adding or rotating catalog, balancer, and torrent-indexer mirrors remotely via GitHub
 * so friends' & colleagues' TVs stay working 24/7 even if an ISP blocks a domain — without needing an APK update!
 */
object LimioRemoteConfig {

    private const val PREFS_NAME = "limio_remote_cfg"
    private const val KEY_JSON = "cached_remote_config_json"

    val CONFIG_URLS = listOf(
        "https://31-187-64-184.sslip.io:8443/limio/remote_config.json",
        "https://raw.githubusercontent.com/k1romusic/limio-updates/main/remote_config.json",
        "https://github.com/k1romusic/limio-updates/releases/latest/download/remote_config.json"
    )

    @Volatile
    var catalogMirrors: List<String> = emptyList()
        private set

    @Volatile
    var embedMirrors: List<String> = emptyList()
        private set

    @Volatile
    var torrentIndexers: List<String> = emptyList()
        private set

    @Volatile
    var bwaBaseUrl: String = ""
        private set

    fun initFromCache(context: Context) {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_JSON, null)
        if (!raw.isNullOrBlank()) {
            applyJson(raw)
        }
    }

    suspend fun refreshAsync(context: Context) = withContext(Dispatchers.IO) {
        initFromCache(context)
        for (url in CONFIG_URLS) {
            val raw = LimioNetwork.getStringCancellable(url, requireHttps = true) ?: continue
            if (applyJson(raw)) {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_JSON, raw)
                    .apply()
                LimioLogger.info(
                    "REMOTE_CFG",
                    "Synced remote config (catalog=${catalogMirrors.size}, embed=${embedMirrors.size}, torrents=${torrentIndexers.size})"
                )
                return@withContext
            }
        }
    }

    internal fun applyJson(raw: String): Boolean = runCatching {
        val obj = JSONObject(raw)
        catalogMirrors = parseCleanUrlArray(obj.optJSONArray("catalogMirrors"))
        embedMirrors = parseCleanUrlArray(obj.optJSONArray("embedMirrors"))
        torrentIndexers = parseCleanUrlArray(obj.optJSONArray("torrentIndexers"))
        val rawBwa = obj.optCleanString("bwaBaseUrl").trimEnd('/')
        bwaBaseUrl = if (rawBwa.startsWith("http://") || rawBwa.startsWith("https://")) rawBwa else ""
        true
    }.getOrDefault(false)

    private fun parseCleanUrlArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val u = arr.optCleanString(i).trimEnd('/')
            if (u.startsWith("http://") || u.startsWith("https://")) {
                out.add(u)
            }
        }
        return out.distinct()
    }
}
