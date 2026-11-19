package com.hhst.youtubelite.account

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsServiceConnection
import androidx.browser.customtabs.CustomTabsSession
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hhst.youtubelite.R
import com.hhst.youtubelite.account.data.MediaSignInService
import com.hhst.youtubelite.account.domain.SignInAction
import com.hhst.youtubelite.account.domain.SignInUiState
import com.hhst.youtubelite.account.presentation.SignInViewModel
import com.hhst.youtubelite.data.media.ContentRepositories
import com.hhst.youtubelite.data.media.PreferencesAuthStore
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.ui.components.AppTextButton
import com.hhst.youtubelite.ui.components.AppTopAppBar
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens
import com.hhst.youtubelite.ui.design.setAppContent
import com.hhst.youtubelite.ui.noticeText
import com.hhst.youtubelite.ui.theme.AppStyle

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
class SignInActivity : com.hhst.youtubelite.ui.NativeActivity() {

    /** The page the user must open; exposed for instrumentation. */
    var currentUrl: String? = null
        private set

    private var fixtures = false
    private var customTabsBound = false
    private var customTabsPackage: String? = null
    private var customTabsClient: CustomTabsClient? = null
    private var customTabsSession: CustomTabsSession? = null

    private val customTabsConnection = object : CustomTabsServiceConnection() {
        override fun onCustomTabsServiceConnected(name: ComponentName, client: CustomTabsClient) {
            customTabsClient = client
            runCatching { client.warmup(0L) }
            customTabsSession = client.newSession(null)
            currentUrl?.let { url ->
                runCatching { customTabsSession?.mayLaunchUrl(url.toUri(), null, null) }
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            customTabsClient = null
            customTabsSession = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fixtures = ContentRepositories.fixtures(intent)
        if (fixtures) currentUrl = FIXTURE_URL
        val model = androidx.lifecycle.ViewModelProvider(this,
            object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass == SignInViewModel::class.java)
                    val service = if (fixtures) object : com.hhst.youtubelite.account.data.SignInService {
                        override suspend fun loadCode() = com.liskovsoft.youtubeapi.videoinfo.V2.SignInCode(
                            "fixture", FIXTURE_CODE, FIXTURE_URL, Long.MAX_VALUE, 1000)
                        override suspend fun poll(code: com.liskovsoft.youtubeapi.videoinfo.V2.SignInCode):
                            com.liskovsoft.youtubeapi.videoinfo.V2.AccessToken = kotlinx.coroutines.awaitCancellation()
                        override suspend fun complete(token: com.liskovsoft.youtubeapi.videoinfo.V2.AccessToken) =
                            emptyList<com.liskovsoft.youtubeapi.videoinfo.V2.Account>()
                    } else MediaSignInService(
                        org.koin.java.KoinJavaComponent.getKoin().get<okhttp3.OkHttpClient>(), PreferencesAuthStore(this@SignInActivity))
                    return SignInViewModel(service) as T
                }
            })[SignInViewModel::class.java]
        setAppContent {
            val state by model.uiState.collectAsStateWithLifecycle()
            val clipboard = LocalClipboardManager.current
            val toolbarColor = DesignTokens.Background.toArgb()
            androidx.compose.runtime.SideEffect {
                currentUrl = (state as? SignInUiState.Ready)?.verificationUrl
            }
            LaunchedEffect(state) {
                when (val current = state) {
                    SignInUiState.Success -> {
                        finishActivity(REQUEST_CUSTOM_TAB)
                        finish()
                    }
                    is SignInUiState.Ready -> {
                        clipboard.setText(AnnotatedString(current.userCode))
                        runCatching {
                            customTabsSession?.mayLaunchUrl(current.verificationUrl.toUri(), null, null)
                        }
                    }
                    else -> Unit
                }
            }
            BackHandler { finish() }
            Column(Modifier.fillMaxSize().background(DesignTokens.Background)
                .windowInsetsPadding(WindowInsets.safeDrawing).testTag("signin-screen")) {
                AppTopAppBar(title = { AppText(stringResource(R.string.ui_sign_in), size = 18, line = 24, weight = FontWeight.Medium) })
                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                    when (val current = state) {
                        SignInUiState.Loading -> StatusBlock(stringResource(R.string.ui_contacting_youtube), tag = "signin-loading")
                        SignInUiState.Completing -> StatusBlock(stringResource(R.string.ui_finishing_sign_in), tag = "signin-completing")
                        SignInUiState.Success -> StatusBlock(stringResource(R.string.ui_signed_in), tag = "signin-success", spinner = false)
                        is SignInUiState.Error -> ErrorBlock(current.message) { model.onAction(SignInAction.Retry) }
                        is SignInUiState.Ready -> ReadyBlock(current, toolbarColor)
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!fixtures) bindCustomTabs()
    }

    override fun onStop() {
        unbindCustomTabs()
        super.onStop()
    }

    private fun resolveCustomTabsPackage(): String? =
        CustomTabsClient.getPackageName(this, PREFERRED_BROWSER_PACKAGES, true)
            ?: CustomTabsClient.getPackageName(this, null)

    private fun bindCustomTabs() {
        if (customTabsBound) return
        val pkg = resolveCustomTabsPackage() ?: return
        customTabsPackage = pkg
        customTabsBound = runCatching {
            CustomTabsClient.bindCustomTabsService(this, pkg, customTabsConnection)
        }.getOrDefault(false)
    }

    private fun unbindCustomTabs() {
        if (!customTabsBound) return
        runCatching { unbindService(customTabsConnection) }
        customTabsBound = false
        customTabsClient = null
        customTabsSession = null
    }

    @Composable
    private fun StatusBlock(text: String, tag: String, spinner: Boolean = true) {
        Column(Modifier.fillMaxWidth().padding(top = 96.dp).testTag(tag),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (spinner) {
                CircularProgressIndicator(Modifier.size(32.dp), color = AppStyle.Action, strokeWidth = 3.dp)
                Spacer(Modifier.height(16.dp))
            }
            AppText(text, size = 15, line = 22, color = DesignTokens.Secondary)
        }
    }

    @Composable
    private fun ErrorBlock(message: String, onRetry: () -> Unit) {
        Column(Modifier.fillMaxWidth().padding(top = 96.dp).testTag("signin-error"),
            horizontalAlignment = Alignment.CenterHorizontally) {
            AppText(noticeText(message), size = 15, line = 22, color = DesignTokens.Ink)
            Spacer(Modifier.height(16.dp))
            AppTextButton(onClick = onRetry, modifier = Modifier.testTag("signin-retry")) {
                AppText(stringResource(R.string.ui_try_again), size = 14, line = 20, weight = FontWeight.Medium, color = AppStyle.Action)
            }
        }
    }

    @Composable
    private fun ReadyBlock(state: SignInUiState.Ready, toolbarColor: Int) {
        val clipboard = LocalClipboardManager.current
        Column(Modifier.fillMaxWidth().testTag("signin-ready")) {
            AppText(stringResource(R.string.ui_sign_in_with_your_google_account), size = 20, line = 26, weight = FontWeight.Medium)
            Spacer(Modifier.height(24.dp))
            StepRow(1, stringResource(R.string.ui_open_1_s_on_your_phone_or_computer, state.verificationUrl.toUri().host ?: state.verificationUrl))
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    clipboard.setText(AnnotatedString(state.userCode))
                    openBrowser(state.verificationUrl, toolbarColor)
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = AppStyle.Action),
                modifier = Modifier.testTag("signin-open"),
            ) {
                AppText(stringResource(R.string.ui_open_in_browser), size = 14, line = 20, weight = FontWeight.Medium,
                    color = androidx.compose.ui.graphics.Color.White)
            }
            Spacer(Modifier.height(24.dp))
            StepRow(2, stringResource(R.string.ui_enter_this_code))
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().background(DesignTokens.Surface, RoundedCornerShape(12.dp)).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                AppText(state.userCode, size = 28, line = 34, weight = FontWeight.Bold,
                    modifier = Modifier.testTag("signin-code"))
                Spacer(Modifier.height(4.dp))
                AppText(stringResource(R.string.ui_code_copied), size = 12, line = 16, color = DesignTokens.Secondary)
                AppTextButton(onClick = { clipboard.setText(AnnotatedString(state.userCode)) },
                    modifier = Modifier.testTag("signin-copy")) {
                    AppText(stringResource(R.string.ui_copy_code), size = 14, line = 20, weight = FontWeight.Medium, color = AppStyle.Action)
                }
            }
            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), color = AppStyle.Action, strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                StepRow(3, stringResource(R.string.ui_this_page_continues_on_its_own_once_you_confirm))
            }
        }
    }

    @Composable
    private fun StepRow(number: Int, text: String) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).background(DesignTokens.Surface, CircleShape), contentAlignment = Alignment.Center) {
                AppText(number.toString(), size = 13, line = 16, weight = FontWeight.Medium)
            }
            Spacer(Modifier.width(12.dp))
            AppText(text, size = 14, line = 20, color = DesignTokens.Ink)
        }
    }

    @Suppress("DEPRECATION")
    private fun openBrowser(url: String, toolbarColor: Int) {
        val pkg = customTabsPackage ?: resolveCustomTabsPackage()
        if (pkg != null) {
            val customTabsIntent = CustomTabsIntent.Builder(customTabsSession)
                .setColorScheme(CustomTabsIntent.COLOR_SCHEME_SYSTEM)
                .setDefaultColorSchemeParams(
                    CustomTabColorSchemeParams.Builder()
                        .setToolbarColor(toolbarColor)
                        .build()
                )
                .setShowTitle(true)
                .setUrlBarHidingEnabled(true)
                .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
                .build()
            customTabsIntent.intent.setPackage(pkg)
            customTabsIntent.intent.data = url.toUri()
            val launched = runCatching {
                startActivityForResult(customTabsIntent.intent, REQUEST_CUSTOM_TAB, customTabsIntent.startAnimationBundle)
            }
            if (launched.isSuccess) return
            AppLog.event(
                AppLog.Category.APP,
                "sign_in.custom_tab_launch_failed",
                mapOf("package" to pkg),
                failure = launched.exceptionOrNull(),
            )
        }

        val probe = Intent(Intent.ACTION_VIEW, "https://example.com".toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val browser = packageManager.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName?.takeUnless { it == packageName || it == "android" }
            ?: packageManager.queryIntentActivities(probe, 0).firstOrNull {
                it.activityInfo.packageName != packageName
            }?.activityInfo?.packageName
        val fallback = browser?.let {
            Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(it)
        }
        val launchedFallback = fallback?.let { runCatching { startActivity(it) } }
        if (launchedFallback == null || launchedFallback.isFailure) {
            AppLog.event(
                AppLog.Category.APP,
                "sign_in.browser_launch_failed",
                mapOf("package" to browser),
                failure = launchedFallback?.exceptionOrNull(),
            )
            android.widget.Toast.makeText(this, R.string.sign_in_no_browser,
                android.widget.Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        internal const val FIXTURE_CODE = "ABCD-EFGH"
        internal const val FIXTURE_URL = "https://www.youtube.com/activate"
        private const val REQUEST_CUSTOM_TAB = 4101
        private val PREFERRED_BROWSER_PACKAGES = listOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary",
        )
    }
}
