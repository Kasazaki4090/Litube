package com.hhst.youtubelite.extractor

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OEmbedTitleFetcherTest {
    @Test fun originalTitleCoalescesConcurrentRequestsAndCachesResult() = runBlocking {
        val hits = AtomicInteger()
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    hits.incrementAndGet()
                    Thread.sleep(50)
                    return MockResponse().setBody("""{"title":"【公式】オリジナルタイトル"}""")
                }
            }
            start()
        }
        try {
            val fetcher = OEmbedTitleFetcher(
                client = OkHttpClient(),
                endpointBase = server.url("/oembed").toString(),
            )
            val results = (1..4).map {
                async { fetcher.originalTitle("dQw4w9WgXcQ") }
            }.awaitAll()
            assertEquals(List(4) { "【公式】オリジナルタイトル" }, results)
            assertEquals(1, hits.get())
            assertEquals("【公式】オリジナルタイトル", fetcher.fetchOriginalTitle("dQw4w9WgXcQ"))
            assertEquals(1, hits.get())
        } finally {
            server.shutdown()
        }
    }

    @Test fun originalTitleReturnsNullOnBlankOrFailedResponse() = runBlocking {
        val server = MockWebServer().apply {
            enqueue(MockResponse().setResponseCode(404))
            start()
        }
        try {
            val fetcher = OEmbedTitleFetcher(
                client = OkHttpClient(),
                endpointBase = server.url("/oembed").toString(),
            )
            assertNull(fetcher.originalTitle("dQw4w9WgXcQ"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun vttUrlNormalizesEscapedAndRelativeTimedtextUrls() {
        assertEquals(
            "https://www.youtube.com/api/timedtext?v=abc&lang=ja&fmt=vtt",
            vttUrl("/api/timedtext?v=abc&amp;lang=ja"),
        )
        assertEquals(
            "https://www.youtube.com/api/timedtext?v=abc&lang=zh-Hans&fmt=vtt",
            vttUrl("//www.youtube.com/api/timedtext?v=abc&amp;lang=zh-Hans&amp;fmt=srv3"),
        )
    }
}
