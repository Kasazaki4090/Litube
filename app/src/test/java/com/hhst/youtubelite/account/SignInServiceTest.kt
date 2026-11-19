package com.hhst.youtubelite.account

import com.hhst.youtubelite.account.data.MediaSignInService
import com.hhst.youtubelite.data.media.MediaException
import com.hhst.youtubelite.data.media.MediaSession
import com.hhst.youtubelite.data.media.MemoryAuthStore
import com.liskovsoft.youtubeapi.videoinfo.V2.AccessToken
import com.liskovsoft.youtubeapi.videoinfo.V2.RequestFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class SignInServiceTest {
    private lateinit var store: MemoryAuthStore

    @Before fun setup() {
        store = MemoryAuthStore()
        store.write(MediaSession.KEY_CLIENT_ID, "test-client")
        store.write(MediaSession.KEY_CLIENT_SECRET, "test-secret")
        store.write(MediaSession.KEY_DEVICE_ID, "test-device")
        MediaSession.initialize(store)
    }

    @After fun cleanup() { MediaSession.initialize(MemoryAuthStore()) }

    private fun service(failProfiles: Boolean = false, beforeProfiles: () -> Unit = {}): MediaSignInService {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val codeRequest = request.url.encodedPath.endsWith("device/code")
            if (!codeRequest) {
                assertTrue(request.url.encodedPath.endsWith("account/accounts_list"))
                beforeProfiles()
            }
            val body = when {
                codeRequest -> """{"device_code":"device","user_code":"ABCD","verification_url":"https://www.google.com/device","expires_in":300,"interval":1}"""
                failProfiles -> """{"error":{"code":503,"status":"UNAVAILABLE"}}"""
                else -> """{"contents":[{"accountItemRenderer":{"accountId":"owner",
                    "accountName":{"simpleText":"Owner"},"isSelected":true}}]}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(if (!codeRequest && failProfiles) 503 else 200).message("test")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        return MediaSignInService(http, store)
    }

    @Test fun profileFailureCannotDiscardAnAuthorizedCredential() = runBlocking {
        val service = service(failProfiles = true)
        service.loadCode()
        assertTrue(service.complete(AccessToken("access", "refresh", Long.MAX_VALUE)).isEmpty())
        assertTrue(MediaSession.signedIn())
        MediaSession.initialize(store)
        assertTrue(MediaSession.signedIn())
        assertEquals("access", MediaSession.snapshot().accessToken)
    }

    @Test fun profilesFillTheCommittedSession() = runBlocking {
        val service = service(beforeProfiles = { assertTrue(MediaSession.signedIn()) })
        service.loadCode()
        val accounts = service.complete(AccessToken("access", "refresh", Long.MAX_VALUE))
        assertEquals("owner", accounts.single().id)
        assertEquals("owner", MediaSession.snapshot().accountId)
    }

    @Test fun signingOutDuringDiscoveryCannotRestoreTheAccount() = runBlocking {
        val service = service(beforeProfiles = MediaSession::signOut)
        service.loadCode()
        try {
            service.complete(AccessToken("access", "refresh", Long.MAX_VALUE))
            fail("A replaced session accepted a late profile")
        } catch (_: CancellationException) {
            assertFalse(MediaSession.signedIn())
        }
    }

    @Test fun pollRetriesTransientTransportFailuresBeforeCodeExpires() = runBlocking {
        val pollAttempts = AtomicInteger(0)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.encodedPath.endsWith("device/code")) {
                return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body("""{"device_code":"device","user_code":"ABCD","verification_url":"https://www.google.com/device","expires_in":300,"interval":1}"""
                        .toResponseBody("application/json".toMediaType())).build()
            }
            if (pollAttempts.incrementAndGet() <= 2) throw IOException("simulated background network drop")
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body("""{"access_token":"tok","refresh_token":"ref","expires_in":3600,"token_type":"Bearer"}"""
                    .toResponseBody("application/json".toMediaType())).build()
        }.build()
        val service = MediaSignInService(http, store, nowMs = { 1_000L }, retryDelayMs = { 0L })
        val code = service.loadCode()
        val token = service.poll(code)
        assertEquals(3, pollAttempts.get())
        assertEquals("tok", token.accessToken)
    }

    @Test fun pollStopsRetryingTransportFailuresAfterCodeExpires() = runBlocking {
        val pollAttempts = AtomicInteger(0)
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.encodedPath.endsWith("device/code")) {
                return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body("""{"device_code":"device","user_code":"ABCD","verification_url":"https://www.google.com/device","expires_in":300,"interval":1}"""
                        .toResponseBody("application/json".toMediaType())).build()
            }
            pollAttempts.incrementAndGet()
            throw IOException("still offline")
        }.build()
        val service = MediaSignInService(http, store, nowMs = { Long.MAX_VALUE }, retryDelayMs = { 0L })
        val code = service.loadCode()
        try {
            service.poll(code)
            fail("Expected transport error once code expired")
        } catch (error: MediaException) {
            assertEquals(RequestFailure.TRANSPORT, error.failure.kind)
            assertEquals(1, pollAttempts.get())
        }
    }
}
