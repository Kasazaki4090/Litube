@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.hhst.youtubelite.player.datasource

import androidx.core.net.toUri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.diagnostics.DiagnosticContext
import com.hhst.youtubelite.diagnostics.DiagnosticNetwork
import com.hhst.youtubelite.extractor.ExtractionContext
import com.hhst.youtubelite.extractor.ExtractionDiagnostics
import com.hhst.youtubelite.extractor.ExtractionTransport
import com.hhst.youtubelite.extractor.MediaProtocol
import com.hhst.youtubelite.extractor.MediaRange
import com.hhst.youtubelite.extractor.MediaRequestPlan
import com.hhst.youtubelite.extractor.PageResponse
import com.hhst.youtubelite.extractor.PoTokenMinter
import com.hhst.youtubelite.extractor.StreamClient
import com.hhst.youtubelite.extractor.YoutubeSessionProvider
import com.hhst.youtubelite.extractor.YoutubeWebSession
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class EnrichedSubtitleRequest(
    val url: String,
    val plan: MediaRequestPlan?,
)

/**
 * Lazily attaches a `SUBS` poToken and web-client context to `/api/timedtext`
 * requests when the subtitle stream originated from a non-web client such as
 * `VISIONOS`. Runs only when the subtitle `DataSource` is actually opened.
 */
class SubtitleRequestEnricher(
    private val captureWebSession: (videoId: String, deadlineNanos: Long, current: () -> Boolean) -> YoutubeWebSession,
    private val isSessionCurrent: (YoutubeWebSession) -> Boolean,
    private val tokens: PoTokenMinter,
    private val transport: ExtractionTransport,
    private val diagnostics: ExtractionDiagnostics,
) {
    constructor(
        sessions: YoutubeSessionProvider,
        tokens: PoTokenMinter,
        http: OkHttpClient,
        diagnostics: ExtractionDiagnostics,
    ) : this(
        captureWebSession = { videoId, deadline, current ->
            sessions.captureBounded(videoId, fresh = false, deadline = deadline, current = current)
        },
        isSessionCurrent = sessions::isCurrent,
        tokens = tokens,
        transport = OkHttpSubtitleTransport(http, diagnostics),
        diagnostics = diagnostics,
    )

    @Throws(IOException::class)
    fun enrich(
        url: String,
        fallbackPlan: MediaRequestPlan?,
        diagnosticContext: DiagnosticContext? = null,
    ): EnrichedSubtitleRequest {
        val httpUrl = url.toHttpUrlOrNull() ?: return EnrichedSubtitleRequest(url, fallbackPlan)
        if (!httpUrl.encodedPath.contains("/api/timedtext")) {
            return EnrichedSubtitleRequest(url, fallbackPlan)
        }
        val existingPot = httpUrl.queryParameter("pot")?.takeIf { it.isNotBlank() }
        if (existingPot != null && fallbackPlan?.client?.webTokens == true) {
            return EnrichedSubtitleRequest(url, fallbackPlan)
        }
        val videoId = httpUrl.queryParameter("v")?.takeIf { it.isNotBlank() }
            ?: return EnrichedSubtitleRequest(url, fallbackPlan)

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TOKEN_TIMEOUT_SECONDS)
        val notInterrupted = { !Thread.currentThread().isInterrupted }
        val webSession = try {
            captureWebSession(videoId, deadline, notInterrupted)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("SUBTITLE_SESSION_INTERRUPTED").apply { initCause(e) }
        }

        val scopedDiagnostics = diagnosticContext?.let { diagnostics.scoped(it) } ?: diagnostics
        val context = ExtractionContext(
            session = webSession,
            transport = transport,
            live = false,
            catalog = false,
            playbackPriority = true,
            demandKey = "",
            deadlineNanos = deadline,
            current = { isSessionCurrent(webSession) && notInterrupted() },
            diagnostics = scopedDiagnostics,
        )
        diagnosticContext?.let { diagnostics.bind(context, it) }

        val poToken = existingPot ?: try {
            tokens.mint(
                PoTokenMinter.TokenRequest(
                    purpose = PoTokenMinter.Purpose.SUBS,
                    client = StreamClient.WEB,
                    protocol = MediaProtocol.HTTPS,
                    binding = PoTokenMinter.Binding.VIDEO,
                    identifier = videoId,
                    scope = webSession.scope(),
                ),
                context,
            ).value
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("SUBTITLE_TOKEN_INTERRUPTED").apply { initCause(e) }
        } catch (e: IOException) {
            AppLog.event(
                AppLog.Category.EXTRACTOR,
                "subtitle_po_token_failed",
                mapOf("video_id" to videoId),
                e,
                context = diagnosticContext,
            )
            throw e
        }

        val signedParams = httpUrl.queryParameter("sparams")
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()

        val builder = httpUrl.newBuilder()
        if (existingPot == null) {
            if (httpUrl.queryParameter("potc").isNullOrBlank() && "potc" !in signedParams) {
                builder.setQueryParameter("potc", "1")
            }
            builder.setQueryParameter("pot", poToken)
        }
        val existingClient = httpUrl.queryParameter("c")
        val isWebClient = existingClient == "WEB" || existingClient == "MWEB"
        if (!isWebClient && "c" !in signedParams) {
            builder.setQueryParameter("c", StreamClient.WEB.clientName)
        }
        if ((!isWebClient || httpUrl.queryParameter("cver").isNullOrBlank()) && "cver" !in signedParams) {
            builder.setQueryParameter("cver", StreamClient.WEB.version(webSession))
        }
        if (httpUrl.queryParameter("cplayer").isNullOrBlank() && "cplayer" !in signedParams) {
            builder.setQueryParameter("cplayer", "UNIPLAYER")
        }

        val webPlan = if (fallbackPlan?.client?.webTokens == true && fallbackPlan.session.scope() == webSession.scope()) {
            fallbackPlan
        } else {
            MediaRequestPlan(
                session = webSession,
                client = StreamClient.WEB,
                protocol = MediaProtocol.HTTPS,
                range = MediaRange.NONE,
                allowPostFallback = false,
                resourceLength = -1,
                expiresAtMillis = fallbackPlan?.expiresAtMillis ?: Long.MAX_VALUE,
            )
        }
        return EnrichedSubtitleRequest(builder.build().toString(), webPlan)
    }

    private companion object {
        const val TOKEN_TIMEOUT_SECONDS = 20L
    }
}

internal class SubtitleEnrichingDataSource(
    private val inner: DataSource,
    private val fallbackPlan: MediaRequestPlan?,
    private val enricher: SubtitleRequestEnricher,
    private val registerPlan: (String, MediaRequestPlan?) -> Unit,
) : DataSource by inner {
    override fun getResponseHeaders(): Map<String, List<String>> = inner.responseHeaders

    override fun open(dataSpec: DataSpec): Long {
        val originalUrl = dataSpec.uri.toString()
        val diagnostic = dataSpec.customData as? DiagnosticContext
        val enriched = enricher.enrich(originalUrl, fallbackPlan, diagnostic)
        registerPlan(enriched.url, enriched.plan)
        val targetSpec = if (enriched.url == originalUrl) {
            dataSpec
        } else {
            dataSpec.buildUpon().setUri(enriched.url.toUri()).build()
        }
        return inner.open(targetSpec)
    }
}

private class OkHttpSubtitleTransport(
    private val http: OkHttpClient,
    private val diagnostics: ExtractionDiagnostics,
) : ExtractionTransport {
    private val watchdog = Executors.newSingleThreadScheduledExecutor {
        Thread(it, "youtube-subtitle-cancellation").apply { isDaemon = true }
    }

    override fun get(context: ExtractionContext, url: String, headers: Map<String, List<String>>): PageResponse =
        exchange(context, "GET", url, headers, null)

    override fun post(
        context: ExtractionContext,
        url: String,
        headers: Map<String, List<String>>,
        body: ByteArray,
    ): PageResponse = exchange(context, "POST", url, headers, body)

    private fun exchange(
        context: ExtractionContext,
        method: String,
        url: String,
        headers: Map<String, List<String>>,
        body: ByteArray?,
    ): PageResponse {
        context.check()
        val builder = Request.Builder().url(url)
        headers.forEach { (name, values) -> values.forEach { builder.addHeader(name, it) } }
        if (body != null) {
            val type = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value?.firstOrNull()
            builder.post(body.toRequestBody(type?.let { runCatching { it.toMediaType() }.getOrNull() }))
        } else {
            builder.get()
        }
        val client = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val request = builder.build()
        val call = client.newCall(
            ExtractionDiagnostics.diagnosticContext(context)
                ?.let { DiagnosticNetwork.tag(request, it) } ?: request,
        )
        val started = System.nanoTime()
        val remaining = minOf(context.remainingMillis().coerceAtLeast(0), 10_000L)
        if (remaining <= 0) throw IOException("REQUEST_DEADLINE")
        call.timeout().timeout(remaining, TimeUnit.MILLISECONDS)
        val cancel = watchdog.scheduleWithFixedDelay({
            if (System.nanoTime() >= context.deadlineNanos || runCatching { context.check() }.isFailure) {
                call.cancel()
            }
        }, 100, 100, TimeUnit.MILLISECONDS)
        try {
            return call.execute().use { response ->
                val source = response.body?.source() ?: throw IOException("EMPTY_RESPONSE")
                val target = URI(url)
                val isPage = target.scheme == "https" && target.host == "www.youtube.com" && target.path in setOf("/", "/watch")
                val limit = if (url.contains("/s/player/") || isPage) 8L * 1024 * 1024 else 2L * 1024 * 1024
                if (source.request(limit + 1)) throw IOException("RESPONSE_TOO_LARGE")
                val text = source.readUtf8()
                context.check()
                val path = target.path.orEmpty()
                val kind = when {
                    path.startsWith("/s/player/") -> "player-source"
                    path == "/watch" || path == "/" -> "page"
                    path.startsWith("/youtubei/") -> "innertube"
                    else -> "token-transport"
                }
                diagnostics.forContext(context).event(
                    "request",
                    kind,
                    method,
                    (System.nanoTime() - started) / 1_000_000,
                    response.code,
                )
                PageResponse(response.code, response.headers.toMultimap(), text, response.request.url.toString())
            }
        } finally {
            cancel.cancel(false)
        }
    }
}
