package com.hhst.youtubelite.account

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hhst.youtubelite.R
import com.hhst.youtubelite.account.data.MediaSignInService
import com.hhst.youtubelite.account.domain.SignInAction
import com.hhst.youtubelite.account.domain.SignInUiState
import com.hhst.youtubelite.account.presentation.SignInViewModel
import com.hhst.youtubelite.core.Constants
import com.hhst.youtubelite.core.WebViewTimerOccupancy
import com.hhst.youtubelite.core.WebViewTimerOwner
import com.hhst.youtubelite.data.media.ContentRepositories
import com.hhst.youtubelite.data.media.PreferencesAuthStore
import com.hhst.youtubelite.ui.components.AppTextButton
import com.hhst.youtubelite.ui.components.AppTopAppBar
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens
import com.hhst.youtubelite.ui.design.setAppContent
import com.hhst.youtubelite.ui.noticeText
import com.hhst.youtubelite.ui.theme.AppStyle
import org.json.JSONObject

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
class SignInActivity : com.hhst.youtubelite.ui.NativeActivity() {

    /** The page the user must open; exposed for instrumentation. */
    var currentUrl: String? = null
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fixtures = ContentRepositories.fixtures(intent)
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
            var webViewRef by remember { mutableStateOf<WebView?>(null) }
            androidx.compose.runtime.SideEffect {
                currentUrl = (state as? SignInUiState.Ready)?.verificationUrl
            }
            LaunchedEffect(state) {
                if (state == SignInUiState.Success) finish()
                val ready = state as? SignInUiState.Ready
                if (ready != null) {
                    clipboard.setText(AnnotatedString(ready.userCode))
                }
            }
            BackHandler {
                val web = webViewRef
                if (web != null && web.canGoBack()) {
                    web.goBack()
                } else {
                    finish()
                }
            }
            Column(Modifier.fillMaxSize().background(DesignTokens.Background)
                .windowInsetsPadding(WindowInsets.safeDrawing).testTag("signin-screen")) {
                AppTopAppBar(title = { AppText(stringResource(R.string.ui_sign_in), size = 18, line = 24, weight = FontWeight.Medium) })
                when (val current = state) {
                    SignInUiState.Loading -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                        StatusBlock(stringResource(R.string.ui_contacting_youtube), tag = "signin-loading")
                    }
                    SignInUiState.Completing -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                        StatusBlock(stringResource(R.string.ui_finishing_sign_in), tag = "signin-completing")
                    }
                    SignInUiState.Success -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                        StatusBlock(stringResource(R.string.ui_signed_in), tag = "signin-success", spinner = false)
                    }
                    is SignInUiState.Error -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                        ErrorBlock(current.message) { model.onAction(SignInAction.Retry) }
                    }
                    is SignInUiState.Ready -> {
                        if (fixtures) {
                            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.TopCenter) {
                                ReadyBlock(current)
                            }
                        } else {
                            EmbeddedWebSignInBlock(
                                state = current,
                                onWebViewChanged = { webViewRef = it },
                            )
                        }
                    }
                }
            }
        }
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

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun EmbeddedWebSignInBlock(
        state: SignInUiState.Ready,
        onWebViewChanged: (WebView?) -> Unit,
    ) {
        val clipboard = LocalClipboardManager.current
        var progress by remember { mutableIntStateOf(0) }
        val timers = remember {
            runCatching { org.koin.java.KoinJavaComponent.getKoin().get<WebViewTimerOccupancy>() }
                .getOrElse { WebViewTimerOccupancy.NOOP }
        }
        val webView = remember {
            WebView(this).apply {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    userAgentString = Constants.userAgent().replace("; wv", "").replace("Version/4.0 ", "")
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        progress = newProgress
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        !isSafeAuthUrl(request.url.toString())

                    @Suppress("OverridingDeprecatedMember")
                    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                        !isSafeAuthUrl(url)

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        view?.evaluateJavascript(autoFillCodeScript(state.userCode), null)
                    }
                }
            }
        }

        DisposableEffect(webView) {
            onWebViewChanged(webView)
            timers.attach(webView)
            val handle = timers.acquire(WebViewTimerOwner.BROWSER)
            webView.loadUrl(state.verificationUrl)
            onDispose {
                handle.release()
                onWebViewChanged(null)
                webView.stopLoading()
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.destroy()
            }
        }

        Column(Modifier.fillMaxSize().testTag("signin-ready")) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(DesignTokens.Surface)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        AppText(
                            state.userCode,
                            size = 20,
                            line = 26,
                            weight = FontWeight.Bold,
                            modifier = Modifier.testTag("signin-code"),
                        )
                        AppText(
                            stringResource(R.string.ui_code_copied),
                            size = 12,
                            line = 16,
                            color = DesignTokens.Secondary,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppTextButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(state.userCode))
                                webView.evaluateJavascript(autoFillCodeScript(state.userCode), null)
                            },
                        ) {
                            AppText(stringResource(R.string.ui_fill_code), size = 13, line = 18, weight = FontWeight.Medium, color = AppStyle.Action)
                        }
                        AppTextButton(
                            onClick = { clipboard.setText(AnnotatedString(state.userCode)) },
                            modifier = Modifier.testTag("signin-copy"),
                        ) {
                            AppText(stringResource(R.string.ui_copy_code), size = 13, line = 18, weight = FontWeight.Medium, color = AppStyle.Action)
                        }
                        AppTextButton(
                            onClick = { openBrowser(state.verificationUrl) },
                            modifier = Modifier.testTag("signin-open"),
                        ) {
                            AppText(stringResource(R.string.ui_open_in_browser), size = 13, line = 18, weight = FontWeight.Medium, color = AppStyle.Action)
                        }
                    }
                }
            }
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = AppStyle.Action,
                )
            }
            AndroidView(
                factory = { webView },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }

    private fun autoFillCodeScript(code: String): String {
        val quoted = JSONObject.quote(code)
        return """
            (function() {
                var code = $quoted;
                var selectors = [
                    'input[name="user_code"]',
                    'input#code',
                    'input[autocomplete="one-time-code"]',
                    'input[aria-label*="code" i]',
                    'input[aria-label*="代码" i]',
                    'input[type="text"]'
                ];
                for (var i = 0; i < selectors.length; i++) {
                    var el = document.querySelector(selectors[i]);
                    if (el && !el.disabled && !el.readOnly && !el.value) {
                        var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                        if (setter) setter.call(el, code); else el.value = code;
                        el.dispatchEvent(new Event('input', { bubbles: true }));
                        el.dispatchEvent(new Event('change', { bubbles: true }));
                        return true;
                    }
                }
                return false;
            })();
        """.trimIndent()
    }

    private fun isSafeAuthUrl(url: String): Boolean {
        val uri = url.toUri()
        return uri.scheme == "https" && uri.userInfo == null
    }

    @Composable
    private fun ReadyBlock(state: SignInUiState.Ready) {
        val clipboard = LocalClipboardManager.current
        Column(Modifier.fillMaxWidth().testTag("signin-ready")) {
            AppText(stringResource(R.string.ui_sign_in_with_your_google_account), size = 20, line = 26, weight = FontWeight.Medium)
            Spacer(Modifier.height(24.dp))
            StepRow(1, stringResource(R.string.ui_open_1_s_on_your_phone_or_computer , state.verificationUrl.toUri().host ?: state.verificationUrl))
            Spacer(Modifier.height(8.dp))
            Button(onClick = { openBrowser(state.verificationUrl) },
                shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = AppStyle.Action),
                modifier = Modifier.testTag("signin-open")) {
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

    companion object {
        internal const val FIXTURE_CODE = "ABCD-EFGH"
        internal const val FIXTURE_URL = "https://www.youtube.com/activate"
    }

    private fun openBrowser(url: String) {
        val probe = Intent(Intent.ACTION_VIEW, "https://example.com".toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val browser = packageManager.resolveActivity(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName?.takeUnless { it == packageName || it == "android" }
            ?: packageManager.queryIntentActivities(probe, 0).firstOrNull {
                it.activityInfo.packageName != packageName
            }?.activityInfo?.packageName
        val intent = browser?.let {
            Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(it)
        }
        if (intent == null || runCatching { startActivity(intent) }.isFailure) {
            android.widget.Toast.makeText(this, R.string.sign_in_no_browser,
                android.widget.Toast.LENGTH_LONG).show()
        }
    }
}
