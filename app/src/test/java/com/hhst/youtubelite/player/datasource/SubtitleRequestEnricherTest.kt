package com.hhst.youtubelite.player.datasource

import com.hhst.youtubelite.extractor.ExtractionContext
import com.hhst.youtubelite.extractor.ExtractionDiagnostics
import com.hhst.youtubelite.extractor.ExtractionTransport
import com.hhst.youtubelite.extractor.MediaProtocol
import com.hhst.youtubelite.extractor.MediaRange
import com.hhst.youtubelite.extractor.MediaRequestPlan
import com.hhst.youtubelite.extractor.PageResponse
import com.hhst.youtubelite.extractor.PoTokenMinter
import com.hhst.youtubelite.extractor.StreamClient
import com.hhst.youtubelite.extractor.WebAccount
import com.hhst.youtubelite.extractor.YoutubeWebSession
import java.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class SubtitleRequestEnricherTest {

    private fun webSession(version: String = "2.20260708.00.00", cookies: String = "SID=abc; SAPISID=xyz"): YoutubeWebSession {
        val config = JsonObject(
            mapOf(
                "INNERTUBE_CONTEXT" to JsonObject(
                    mapOf(
                        "client" to JsonObject(
                            mapOf(
                                "clientName" to JsonPrimitive("WEB"),
                                "clientVersion" to JsonPrimitive(version),
                            ),
                        ),
                    ),
                ),
            ),
        )
        return YoutubeWebSession(
            key = "session-key",
            account = WebAccount.AUTHENTICATED,
            accountIndex = 0,
            delegatedId = null,
            userSessionId = "user-1",
            dataSyncId = "ds-1",
            visitorData = "visitor-1",
            userAgent = "Mozilla/5.0 TestBrowser",
            networkGeneration = 1L,
            playerUrl = "https://www.youtube.com/s/player/test/base.js",
            configurationSource = "test",
            configuration = config,
            credentials = { cookies },
        )
    }

    private val noopTransport = object : ExtractionTransport {
        override fun get(context: ExtractionContext, url: String, headers: Map<String, List<String>>) =
            PageResponse(200, emptyMap(), "", url)

        override fun post(context: ExtractionContext, url: String, headers: Map<String, List<String>>, body: ByteArray) =
            PageResponse(200, emptyMap(), "", url)
    }

    @Test
    fun enrichesVisionOsTimedtextUrlWithSubsPoTokenAndWebPlan() {
        val session = webSession()
        val capturedRequests = mutableListOf<PoTokenMinter.TokenRequest>()
        val minter = object : PoTokenMinter {
            override fun mint(request: PoTokenMinter.TokenRequest, context: ExtractionContext): PoTokenMinter.Token {
                capturedRequests += request
                return PoTokenMinter.Token("sub-po-token+==", System.currentTimeMillis() + 60_000)
            }

            override fun invalidate(scope: String) = Unit
        }
        val enricher = SubtitleRequestEnricher(
            captureWebSession = { _, _, _ -> session },
            isSessionCurrent = { true },
            tokens = minter,
            transport = noopTransport,
            diagnostics = ExtractionDiagnostics(),
        )
        val visionOsPlan = MediaRequestPlan(session, StreamClient.VISIONOS, MediaProtocol.HTTPS, MediaRange.NONE)
        val inputUrl = "https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ&lang=en&sparams=v,expire&signature=SIG&fmt=vtt"

        val enriched = enricher.enrich(inputUrl, visionOsPlan)
        val parsed = enriched.url.toHttpUrl()

        assertEquals(1, capturedRequests.size)
        assertEquals(PoTokenMinter.Purpose.SUBS, capturedRequests[0].purpose)
        assertEquals(StreamClient.WEB, capturedRequests[0].client)
        assertEquals(PoTokenMinter.Binding.VIDEO, capturedRequests[0].binding)
        assertEquals("dQw4w9WgXcQ", capturedRequests[0].identifier)

        assertEquals("1", parsed.queryParameter("potc"))
        assertEquals("sub-po-token+==", parsed.queryParameter("pot"))
        assertEquals("WEB", parsed.queryParameter("c"))
        assertEquals("2.20260708.00.00", parsed.queryParameter("cver"))
        assertEquals("UNIPLAYER", parsed.queryParameter("cplayer"))
        assertEquals("vtt", parsed.queryParameter("fmt"))

        assertNotNull(enriched.plan)
        val plan = enriched.plan!!
        assertEquals(StreamClient.WEB, plan.client)
        assertEquals("Mozilla/5.0 TestBrowser", plan.userAgent)
        assertEquals("SID=abc; SAPISID=xyz", plan.cookies(enriched.url))
    }

    @Test
    fun skipsMintingWhenWebTimedtextAlreadyCarriesPoToken() {
        val session = webSession()
        var mintCalls = 0
        val minter = object : PoTokenMinter {
            override fun mint(request: PoTokenMinter.TokenRequest, context: ExtractionContext): PoTokenMinter.Token {
                mintCalls++
                error("should not mint")
            }

            override fun invalidate(scope: String) = Unit
        }
        val enricher = SubtitleRequestEnricher(
            captureWebSession = { _, _, _ -> error("should not capture") },
            isSessionCurrent = { true },
            tokens = minter,
            transport = noopTransport,
            diagnostics = ExtractionDiagnostics(),
        )
        val webPlan = MediaRequestPlan(session, StreamClient.WEB, MediaProtocol.HTTPS, MediaRange.NONE)
        val inputUrl = "https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ&lang=en&potc=1&pot=existing&fmt=vtt"

        val enriched = enricher.enrich(inputUrl, webPlan)

        assertEquals(0, mintCalls)
        assertEquals(inputUrl, enriched.url)
        assertSame(webPlan, enriched.plan)
    }

    @Test
    fun preservesClientParamWhenIncludedInSparams() {
        val session = webSession()
        val minter = object : PoTokenMinter {
            override fun mint(request: PoTokenMinter.TokenRequest, context: ExtractionContext) =
                PoTokenMinter.Token("tok", System.currentTimeMillis() + 60_000)

            override fun invalidate(scope: String) = Unit
        }
        val enricher = SubtitleRequestEnricher(
            captureWebSession = { _, _, _ -> session },
            isSessionCurrent = { true },
            tokens = minter,
            transport = noopTransport,
            diagnostics = ExtractionDiagnostics(),
        )
        val inputUrl = "https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ&c=VISIONOS&sparams=v,c&lang=ja&fmt=vtt"

        val enriched = enricher.enrich(inputUrl, null)
        val parsed = enriched.url.toHttpUrl()

        assertEquals("VISIONOS", parsed.queryParameter("c"))
        assertEquals("tok", parsed.queryParameter("pot"))
        assertEquals("1", parsed.queryParameter("potc"))
    }

    @Test
    fun ignoresNonTimedtextUrls() {
        val minter = object : PoTokenMinter {
            override fun mint(request: PoTokenMinter.TokenRequest, context: ExtractionContext): PoTokenMinter.Token =
                error("should not mint")

            override fun invalidate(scope: String) = Unit
        }
        val enricher = SubtitleRequestEnricher(
            captureWebSession = { _, _, _ -> error("should not capture") },
            isSessionCurrent = { true },
            tokens = minter,
            transport = noopTransport,
            diagnostics = ExtractionDiagnostics(),
        )
        val inputUrl = "https://rr1---sn.googlevideo.com/videoplayback?id=123"

        val enriched = enricher.enrich(inputUrl, null)
        assertEquals(inputUrl, enriched.url)
    }

    @Test
    fun propagatesIoExceptionWhenMintFails() {
        val session = webSession()
        val minter = object : PoTokenMinter {
            override fun mint(request: PoTokenMinter.TokenRequest, context: ExtractionContext): PoTokenMinter.Token {
                throw IOException("PO_NO_CHALLENGE")
            }

            override fun invalidate(scope: String) = Unit
        }
        val enricher = SubtitleRequestEnricher(
            captureWebSession = { _, _, _ -> session },
            isSessionCurrent = { true },
            tokens = minter,
            transport = noopTransport,
            diagnostics = ExtractionDiagnostics(),
        )

        assertThrows(IOException::class.java) {
            enricher.enrich("https://www.youtube.com/api/timedtext?v=dQw4w9WgXcQ&lang=en&fmt=vtt", null)
        }
    }
}
