package com.k1romusic.limio.network

import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.optCleanString
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Shared low-footprint OkHttp engine with forced JSON DNS-over-HTTPS for TMDB/image domains
 * (bypassing Russian ISP DNS sinkholes without needing any external VPN app) and direct 0ms
 * in-memory IPv4 resolution for `*.sslip.io` (bypassing router DNS-rebinding filters).
 */
object LimioNetwork {

    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val FORCE_DOH_DOMAINS = listOf(
        "themoviedb.org",
        "tmdb.org",
        "imagetmdb.com",
        "githubusercontent.com",
        "github.com",
        "sslip.io"
    )
    private val SSLIP_IPV4_REGEX = Regex("""^(?:[a-z0-9-]+\.)?(\d{1,3})-(\d{1,3})-(\d{1,3})-(\d{1,3})\.sslip\.io$""", RegexOption.IGNORE_CASE)
    private val DOH_PROVIDERS = listOf(
        "https://cloudflare-dns.com/dns-query",
        "https://dns.google/resolve"
    )
    private const val DNS_TTL_MS = 15 * 60_000L
    private val dnsCache = HashMap<String, Pair<List<InetAddress>, Long>>()

    private val bootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(12, 3, TimeUnit.MINUTES))
            .build()
    }

    internal fun resolveDirectSslipIpv4(hostname: String): InetAddress? {
        val sslipMatch = SSLIP_IPV4_REGEX.find(hostname) ?: return null
        val octets = (1..4).mapNotNull { idx ->
            sslipMatch.groupValues[idx].toIntOrNull()?.takeIf { it in 0..255 }
        }
        if (octets.size != 4) return null
        return runCatching {
            InetAddress.getByAddress(
                hostname,
                byteArrayOf(octets[0].toByte(), octets[1].toByte(), octets[2].toByte(), octets[3].toByte())
            )
        }.getOrNull()
    }

    private val smartDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            synchronized(dnsCache) {
                val cached = dnsCache[hostname]
                if (cached != null && System.currentTimeMillis() - cached.second < DNS_TTL_MS) {
                    return cached.first
                }
            }

            // Direct 0ms in-memory IPv4 resolution for *.sslip.io (bypasses router DNS-rebinding filters while preserving TLS SNI!)
            val sslipAddr = resolveDirectSslipIpv4(hostname)
            if (sslipAddr != null) {
                val directList = listOf(sslipAddr)
                synchronized(dnsCache) { dnsCache[hostname] = directList to System.currentTimeMillis() }
                return directList
            }

            val mustUseDoh = FORCE_DOH_DOMAINS.any { hostname == it || hostname.endsWith(".$it") }
            if (!mustUseDoh) {
                val sys = runCatching { Dns.SYSTEM.lookup(hostname) }.getOrNull()
                    ?.filterNot { it.isLoopbackAddress || it.isAnyLocalAddress }
                if (!sys.isNullOrEmpty()) {
                    synchronized(dnsCache) { dnsCache[hostname] = sys to System.currentTimeMillis() }
                    return sys
                }
            }

            // Resolve via HTTPS JSON DoH so ISP DNS poisoning cannot return sinkhole IPs
            for (provider in DOH_PROVIDERS) {
                val resolved = resolveJsonDoh(provider, hostname)
                if (resolved.isNotEmpty()) {
                    synchronized(dnsCache) { dnsCache[hostname] = resolved to System.currentTimeMillis() }
                    return resolved
                }
            }

            val fallback = runCatching { Dns.SYSTEM.lookup(hostname) }.getOrDefault(emptyList())
            if (fallback.isNotEmpty()) {
                synchronized(dnsCache) { dnsCache[hostname] = fallback to System.currentTimeMillis() }
            }
            return fallback
        }
    }

    private fun resolveJsonDoh(provider: String, hostname: String): List<InetAddress> = runCatching {
        val req = Request.Builder()
            .url("$provider?name=$hostname&type=A")
            .header("Accept", "application/dns-json")
            .build()
        bootstrapClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = readCappedString(resp).orEmpty()
            val answers = JSONObject(body).optJSONArray("Answer") ?: return emptyList()
            buildList {
                for (i in 0 until answers.length()) {
                    val a = answers.optJSONObject(i) ?: continue
                    if (a.optInt("type", 0) != 1) continue
                    val ip = a.optCleanString("data")
                    if (ip.isNotBlank()) {
                        runCatching { InetAddress.getByName(ip) }.getOrNull()?.let { add(it) }
                    }
                }
            }.distinct()
        }
    }.getOrDefault(emptyList())

    val httpClient: OkHttpClient by lazy {
        val apiDispatcher = Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 8
        }
        bootstrapClient.newBuilder()
            .dispatcher(apiDispatcher)
            .dns(smartDns)
            .connectTimeout(3_800, TimeUnit.MILLISECONDS)
            .readTimeout(7_500, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Dedicated fast image pool: isolated Dispatcher prevents poster loads from queueing behind slow
     * torrent-indexer requests, and 2.5s connectTimeout triggers instant mirror failover on dead hosts!
     */
    val imageHttpClient: OkHttpClient by lazy {
        val imgDispatcher = Dispatcher().apply {
            maxRequests = 24
            maxRequestsPerHost = 10
        }
        bootstrapClient.newBuilder()
            .dispatcher(imgDispatcher)
            .dns(smartDns)
            .connectTimeout(2_500, TimeUnit.MILLISECONDS)
            .readTimeout(4_500, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val streamHttpClient: OkHttpClient by lazy {
        bootstrapClient.newBuilder()
            .dns(smartDns)
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    val httpsOnlyHttpClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
    }

    val httpsOnlyStreamHttpClient: OkHttpClient by lazy {
        streamHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(false)
            .build()
    }

    private const val MAX_TEXT_BYTES = 12L * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 16L * 1024 * 1024

    /** Reads at most [MAX_TEXT_BYTES] to avoid OOM on low-RAM TV boxes; returns null if exceeded. */
    private fun readCappedString(resp: Response): String? {
        val body = resp.body ?: return null
        val len = body.contentLength()
        if (len > MAX_TEXT_BYTES) return null
        val source = body.source()
        source.request(MAX_TEXT_BYTES + 1)
        if (source.buffer.size > MAX_TEXT_BYTES) return null
        return body.string()
    }

    private fun readCappedBytes(resp: Response): ByteArray? {
        val body = resp.body ?: return null
        val len = body.contentLength()
        if (len > MAX_IMAGE_BYTES) return null
        val source = body.source()
        source.request(MAX_IMAGE_BYTES + 1)
        if (source.buffer.size > MAX_IMAGE_BYTES) return null
        return body.bytes()
    }

    private fun buildRequest(
        url: String,
        extraHeaders: Map<String, String>,
        includeAcceptLang: Boolean,
        postJson: String? = null
    ): Request {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
        if (includeAcceptLang) {
            reqBuilder.header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.7,en;q=0.6")
        }
        if (postJson != null) {
            reqBuilder.post(postJson.toRequestBody(JSON_MEDIA_TYPE))
        }
        for ((k, v) in extraHeaders) {
            reqBuilder.header(k, v)
        }
        return reqBuilder.build()
    }

    fun getString(url: String, extraHeaders: Map<String, String> = emptyMap()): String? {
        return runCatching {
            val req = buildRequest(url, extraHeaders, includeAcceptLang = true)
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    LimioLogger.warn("NET", "HTTP ${resp.code} for ${url.take(120)}")
                    null
                } else {
                    readCappedString(resp)
                }
            }
        }.onFailure { err ->
            LimioLogger.warn("NET", "Request failed for ${url.take(120)}: ${err.message}")
        }.getOrNull()
    }

    /**
     * Coroutine-cancellable HTTP GET: immediately cancels the underlying OkHttp socket on timeout or
     * coroutine cancellation so slow/dead balancers never stall or leak worker threads.
     */
    suspend fun getStringCancellable(
        url: String,
        extraHeaders: Map<String, String> = emptyMap(),
        requireHttps: Boolean = false
    ): String? = suspendCancellableCoroutine { cont ->
        if (requireHttps && !url.startsWith("https://", ignoreCase = true)) {
            if (cont.isActive) cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val client = if (requireHttps) httpsOnlyHttpClient else httpClient
        val call = runCatching {
            val req = buildRequest(url, extraHeaders, includeAcceptLang = true)
            client.newCall(req)
        }.onFailure { err ->
            LimioLogger.warn("NET", "Invalid async request for ${url.take(120)}: ${err.message}")
        }.getOrNull()
        if (call == null) {
            if (cont.isActive) cont.resume(null)
            return@suspendCancellableCoroutine
        }
        cont.invokeOnCancellation {
            runCatching { call.cancel() }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) {
                    LimioLogger.warn("NET", "Async request failed for ${url.take(120)}: ${e.message}")
                }
                if (cont.isActive) cont.resume(null)
            }

            override fun onResponse(call: Call, response: Response) {
                val bodyStr = runCatching {
                    response.use { resp ->
                        if (requireHttps && !resp.request.url.isHttps) {
                            LimioLogger.warn("NET", "Blocked insecure HTTP downgrade for ${url.take(120)}")
                            null
                        } else if (!resp.isSuccessful) {
                            LimioLogger.warn("NET", "HTTP ${resp.code} for ${url.take(120)}")
                            null
                        } else {
                            readCappedString(resp)
                        }
                    }
                }.getOrNull()
                if (cont.isActive) cont.resume(bodyStr)
            }
        })
    }

    fun postJsonString(
        url: String,
        jsonBody: String,
        extraHeaders: Map<String, String> = emptyMap(),
        requireHttps: Boolean = false
    ): String? {
        if (requireHttps && !url.startsWith("https://", ignoreCase = true)) return null
        val client = if (requireHttps) httpsOnlyHttpClient else httpClient
        return runCatching {
            val req = buildRequest(url, extraHeaders, includeAcceptLang = false, postJson = jsonBody)
            client.newCall(req).execute().use { resp ->
                if (requireHttps && !resp.request.url.isHttps) null
                else if (!resp.isSuccessful) null
                else readCappedString(resp)
            }
        }.getOrNull()
    }

    fun getBytes(url: String, extraHeaders: Map<String, String> = emptyMap()): ByteArray? {
        return runCatching {
            val req = buildRequest(url, extraHeaders, includeAcceptLang = false)
            imageHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else readCappedBytes(resp)
            }
        }.getOrNull()
    }

    suspend fun getBytesCancellable(
        url: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): ByteArray? = suspendCancellableCoroutine { cont ->
        val call = runCatching {
            val req = buildRequest(url, extraHeaders, includeAcceptLang = false)
            imageHttpClient.newCall(req)
        }.onFailure { err ->
            LimioLogger.warn("NET", "Invalid async bytes request for ${url.take(120)}: ${err.message}")
        }.getOrNull()
        if (call == null) {
            if (cont.isActive) cont.resume(null)
            return@suspendCancellableCoroutine
        }
        cont.invokeOnCancellation {
            runCatching { call.cancel() }
        }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) {
                    LimioLogger.warn("NET", "Async bytes request failed for ${url.take(120)}: ${e.message}")
                }
                if (cont.isActive) cont.resume(null)
            }

            override fun onResponse(call: Call, response: Response) {
                val bytes = runCatching {
                    response.use { resp ->
                        if (!resp.isSuccessful) null else readCappedBytes(resp)
                    }
                }.getOrNull()
                if (cont.isActive) cont.resume(bytes)
            }
        })
    }

    /**
     * Streaming OkHttp execution with immediate socket cancellation while parent coroutine is Cancelling:
     * unlike 1-arg `Job.invokeOnCompletion`, a child `UNDISPATCHED` watcher enters `finally` synchronously
     * on cancellation and closes the active `Response`/`Call` to interrupt blocking `InputStream.read()`.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun <T> executeStreamingCancellable(
        client: OkHttpClient,
        request: Request,
        block: suspend (Response) -> T
    ): T {
        lateinit var activeCall: Call
        val response = suspendCancellableCoroutine<Response> { cont ->
            val call = client.newCall(request)
            activeCall = call
            cont.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response) {
                            runCatching { response.close() }
                        }
                    } else {
                        runCatching { response.close() }
                    }
                }
            })
        }

        return coroutineScope {
            val finished = AtomicBoolean(false)
            val cancelWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    if (!finished.get()) {
                        runCatching { activeCall.cancel() }
                        runCatching { response.close() }
                    }
                }
            }
            try {
                response.use { resp ->
                    val res = block(resp)
                    finished.set(true)
                    cancelWatcher.cancel()
                    res
                }
            } finally {
                if (!finished.get()) {
                    runCatching { activeCall.cancel() }
                }
                cancelWatcher.cancel()
            }
        }
    }
}
