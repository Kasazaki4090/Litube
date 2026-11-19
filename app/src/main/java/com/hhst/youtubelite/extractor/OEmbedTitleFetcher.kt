package com.hhst.youtubelite.extractor

import com.hhst.youtubelite.core.Constants
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Fetches the original (untranslated) video title via the locale-agnostic oEmbed endpoint.
 */
class OEmbedTitleFetcher(
    client: OkHttpClient,
    private val endpointBase: String = "https://www.youtube.com/oembed",
    private val scope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(4)),
) {
    private val http = client.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val titles = object : LinkedHashMap<String, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) =
            size > MAX_TITLES
    }

    /** Failed lookups, so an unavailable title does not re-issue the request per playback. */
    private val failures = ConcurrentHashMap<String, Long>()

    /** Coalesces concurrent card/player lookups for the same video ID onto a single request. */
    private val inFlight = ConcurrentHashMap<String, Deferred<String?>>()
    private val requests = Semaphore(4)

    /** Suspend lookup that coalesces concurrent callers for the same video ID. */
    suspend fun originalTitle(videoId: String): String? {
        val id = VideoId.parse(videoId) ?: return null
        cachedTitle(id)?.let { return it }
        if (hasRecentFailure(id)) return null
        val deferred = synchronized(inFlight) {
            inFlight[id] ?: run {
                if (inFlight.size >= MAX_IN_FLIGHT) return null
                scope.async(start = CoroutineStart.LAZY) {
                    requests.withPermit {
                        cachedTitle(id) ?: fetchAndStore(id)
                    }
                }.also { pending ->
                    inFlight[id] = pending
                    pending.invokeOnCompletion { synchronized(inFlight) { inFlight.remove(id, pending) } }
                }
            }
        }
        deferred.start()
        return deferred.await()
    }

    /** The canonical title in the video's own language, or null when unavailable. */
    fun fetchOriginalTitle(videoId: String): String? {
        val id = VideoId.parse(videoId) ?: return null
        cachedTitle(id)?.let { return it }
        if (hasRecentFailure(id)) return null
        return fetchAndStore(id)
    }

    private fun cachedTitle(id: String): String? = synchronized(titles) { titles[id] }

    private fun hasRecentFailure(id: String): Boolean {
        val failedAt = failures[id] ?: return false
        if (System.currentTimeMillis() - failedAt < FAILURE_TTL_MS) return true
        failures.remove(id, failedAt)
        return false
    }

    private fun fetchAndStore(id: String): String? {
        val title = runCatching {
            val watch = VideoId.watchUrl(id)
            val separator = if ('?' in endpointBase) "&" else "?"
            val request = Request.Builder()
                .url(
                    endpointBase + separator + "url=" +
                        URLEncoder.encode(watch, Charsets.UTF_8.name()),
                )
                .header("User-Agent", Constants.userAgent())
                .get()
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val body = response.body?.string() ?: return@runCatching null
                val json = runCatching { parseJson(body) as? JsonObject }.getOrNull()
                json?.get("title")?.asText
                    ?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
        if (title == null) {
            if (failures.size >= MAX_FAILURES) {
                val cutoff = System.currentTimeMillis() - FAILURE_TTL_MS
                failures.entries.removeIf { it.value < cutoff }
            }
            failures[id] = System.currentTimeMillis()
            return null
        }
        failures.remove(id)
        synchronized(titles) { titles[id] = title }
        return title
    }

    private companion object {
        val FAILURE_TTL_MS = TimeUnit.MINUTES.toMillis(5)

        const val MAX_TITLES = 512
        const val MAX_FAILURES = 256
        const val MAX_IN_FLIGHT = 64
    }
}
