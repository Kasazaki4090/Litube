package com.hhst.youtubelite.account.data

import com.hhst.youtubelite.data.media.AuthStore
import com.hhst.youtubelite.data.media.MediaClient
import com.hhst.youtubelite.data.media.MediaException
import com.hhst.youtubelite.data.media.MediaSession
import com.hhst.youtubelite.data.media.requireValue
import com.hhst.youtubelite.diagnostics.AppLog
import com.liskovsoft.youtubeapi.videoinfo.V2.AccessToken
import com.liskovsoft.youtubeapi.videoinfo.V2.Account
import com.liskovsoft.youtubeapi.videoinfo.V2.HttpClient
import com.liskovsoft.youtubeapi.videoinfo.V2.RequestContext
import com.liskovsoft.youtubeapi.videoinfo.V2.RequestFailure
import com.liskovsoft.youtubeapi.videoinfo.V2.SignInClient
import com.liskovsoft.youtubeapi.videoinfo.V2.SignInCode
import com.liskovsoft.youtubeapi.videoinfo.V2.loadAccounts
import com.liskovsoft.youtubeapi.videoinfo.V2.loadSignInCode
import com.liskovsoft.youtubeapi.videoinfo.V2.loadSignInCredentials
import com.liskovsoft.youtubeapi.videoinfo.V2.pollSignIn
import kotlinx.coroutines.delay
import java.util.UUID

/** Device-code sign-in steps; credentials themselves are only ever entered in the browser. */
interface SignInService {
    suspend fun loadCode(): SignInCode
    suspend fun poll(code: SignInCode): AccessToken
    suspend fun complete(token: AccessToken): List<Account>
}

class MediaSignInService(
    http: okhttp3.OkHttpClient,
    private val store: AuthStore,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val retryDelayMs: (Long) -> Long = { intervalMs -> intervalMs.coerceIn(2_000L, 10_000L) },
) : SignInService {
    private val client = MediaClient(http)
    private var resolved: SignInClient? = null

    override suspend fun loadCode(): SignInCode = client.read { _, http ->
        val signInClient = resolveClient(http)
        resolved = signInClient
        loadSignInCode(signInClient, http).requireValue()
    }

    override suspend fun poll(code: SignInCode): AccessToken {
        val signInClient = resolved ?: error("loadCode must run before poll")
        while (true) {
            try {
                return client.read { _, http ->
                    pollSignIn(code, signInClient, http).requireValue()
                }
            } catch (error: MediaException) {
                if (error.failure.kind != RequestFailure.TRANSPORT || nowMs() >= code.expiresAtMs) {
                    AppLog.event(
                        AppLog.Category.APP,
                        "sign_in.poll_failed",
                        mapOf("kind" to error.failure.kind.name, "code" to error.failure.code),
                        failure = error,
                    )
                    throw error
                }
                AppLog.event(
                    AppLog.Category.APP,
                    "sign_in.poll_transport_retry",
                    mapOf("code" to error.failure.code),
                    failure = error,
                    critical = false,
                )
                delay(retryDelayMs(code.intervalMs).coerceAtLeast(0L))
            }
        }
    }

    override suspend fun complete(token: AccessToken): List<Account> {
        val signInClient = resolved ?: error("loadCode must run before complete")
        MediaSession.completeSignIn(signInClient, token, emptyList())
        val generation = MediaSession.snapshot().generation
        return try {
            val accounts = client.read { _, http ->
                loadAccounts(RequestContext(accessToken = token.accessToken), http).requireValue()
            }
            if (!MediaSession.updateAccounts(accounts, generation)) throw kotlinx.coroutines.CancellationException("Session changed")
            accounts
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.event(
                AppLog.Category.APP, "sign_in.accounts_unavailable", failure = error)
            emptyList()
        }
    }

    private fun resolveClient(http: HttpClient): SignInClient {
        val id = store.read(MediaSession.KEY_CLIENT_ID)
        val secret = store.read(MediaSession.KEY_CLIENT_SECRET)
        val credentials = if (!id.isNullOrBlank() && !secret.isNullOrBlank()) {
            com.liskovsoft.youtubeapi.videoinfo.V2.SignInCredentials(id, secret)
        } else {
            loadSignInCredentials(http).requireValue().also {
                store.write(MediaSession.KEY_CLIENT_ID, it.clientId)
                store.write(MediaSession.KEY_CLIENT_SECRET, it.clientSecret)
            }
        }
        val device = store.read(MediaSession.KEY_DEVICE_ID)?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString().also { store.write(MediaSession.KEY_DEVICE_ID, it) }
        return SignInClient(credentials.clientId, credentials.clientSecret, device)
    }
}
