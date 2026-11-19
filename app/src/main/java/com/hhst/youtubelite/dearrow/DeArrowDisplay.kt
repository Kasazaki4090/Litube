package com.hhst.youtubelite.dearrow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.extractor.OEmbedTitleFetcher
import kotlinx.coroutines.flow.MutableStateFlow
import org.koin.core.context.GlobalContext

/**
 * Display-layer title & thumbnail decoration for video cards. Originals stay
 * canonical: these helpers return the original value until (and unless) a
 * DeArrow or oEmbed original-title replacement arrives, so item identity,
 * keys and persistence are untouched.
 */
@Composable
fun rememberDeArrowTitle(videoId: String?, original: String): String {
    if (videoId.isNullOrBlank()) return original
    val koin = remember { GlobalContext.getOrNull() }
    val service = remember(koin) { koin?.getOrNull<DeArrowService>() }
    val fetcher = remember(koin) { koin?.getOrNull<OEmbedTitleFetcher>() }
    val prefs = remember(koin) { koin?.getOrNull<ExtensionManager>() }
    val deArrowEnabled = service?.titlesEnabled?.collectAsState()?.value == true
    val useOriginalFlow = remember(prefs) {
        MutableStateFlow(prefs?.isEnabled(PreferenceKeys.USE_ORIGINAL_TITLE) == true)
    }
    DisposableEffect(prefs, useOriginalFlow) {
        if (prefs == null) return@DisposableEffect onDispose {}
        val listener: (String) -> Unit = { key ->
            if (key == "*" || key == PreferenceKeys.USE_ORIGINAL_TITLE) {
                useOriginalFlow.value = prefs.isEnabled(PreferenceKeys.USE_ORIGINAL_TITLE)
            }
        }
        prefs.addOnChangedListener(listener)
        useOriginalFlow.value = prefs.isEnabled(PreferenceKeys.USE_ORIGINAL_TITLE)
        onDispose { prefs.removeOnChangedListener(listener) }
    }
    val useOriginalTitle by useOriginalFlow.collectAsState()
    var deArrowTitle by remember(videoId, original) { mutableStateOf<String?>(null) }
    var originalTitle by remember(videoId, original) { mutableStateOf<String?>(null) }
    LaunchedEffect(videoId, original, deArrowEnabled) {
        deArrowTitle = null
        if (!deArrowEnabled) return@LaunchedEffect
        val branding = service.branding(videoId) ?: return@LaunchedEffect
        // The toggle may have flipped while the bucket was in flight.
        if (service.titlesEnabled.value) deArrowTitle = branding.title?.takeIf { it.isNotBlank() }
    }
    LaunchedEffect(videoId, original, useOriginalTitle, deArrowEnabled, deArrowTitle) {
        if (!useOriginalTitle || fetcher == null || (deArrowEnabled && deArrowTitle != null)) {
            if (!useOriginalTitle) originalTitle = null
            return@LaunchedEffect
        }
        val fetched = fetcher.originalTitle(videoId)?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (prefs?.isEnabled(PreferenceKeys.USE_ORIGINAL_TITLE) == true) {
            originalTitle = fetched
        }
    }
    return deArrowTitle ?: (if (useOriginalTitle) originalTitle else null) ?: original
}

@Composable
fun rememberDeArrowArtwork(videoId: String?, original: String): String {
    if (videoId.isNullOrBlank()) return original
    val service = remember { GlobalContext.getOrNull()?.getOrNull<DeArrowService>() } ?: return original
    val enabled by service.thumbnailsEnabled.collectAsState()
    var replaced by remember(videoId, original) { mutableStateOf<String?>(null) }
    LaunchedEffect(videoId, original, enabled) {
        replaced = null
        if (!enabled) return@LaunchedEffect
        val branding = service.branding(videoId) ?: return@LaunchedEffect
        if (service.thumbnailsEnabled.value) replaced = deArrowThumbnailUrl(videoId, branding.thumbTime)
    }
    return replaced ?: original
}

@Composable
fun VideoArtwork(videoId: String?, original: String, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
    val view = androidx.compose.ui.platform.LocalView.current
    val displayed = rememberDeArrowArtwork(videoId, original)
    var bounds by remember(videoId) { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    androidx.compose.runtime.SideEffect {
        bounds?.let { rect ->
            if (videoId != null) com.hhst.youtubelite.navigation.WatchTransition.artwork(view, videoId,
                rect)
        }
    }
    com.hhst.youtubelite.ui.design.Artwork(displayed,
        modifier.then(androidx.compose.ui.Modifier.onGloballyPositioned { coordinates ->
            bounds = coordinates.boundsInWindow()
        }), fallback = original)
}

fun deArrowThumbnailUrl(videoId: String, thumbTime: Double?): String? {
    val time = thumbTime ?: return null
    return "https://dearrow-thumb.ajay.app/api/v1/getThumbnail?videoID=$videoId&time=$time"
}
