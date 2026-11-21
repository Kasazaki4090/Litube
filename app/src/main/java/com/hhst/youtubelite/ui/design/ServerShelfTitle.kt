package com.hhst.youtubelite.ui.design

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.hhst.youtubelite.R

/**
 * YouTube serves shelf/section headers ("All music", "New releases", …) already rendered in the
 * request language, and this app intentionally pins that language to English for stable parsing —
 * so those titles arrive untranslated while every other label follows the user's locale. This maps
 * the well-known English shelf names onto packaged string resources; an unknown title is left
 * verbatim because it is server content (a channel or playlist name) we must not rewrite.
 */
@get:StringRes
private val String.shelfTitleResource: Int?
    get() = when (trim().lowercase(java.util.Locale.ROOT)) {
        "all music" -> R.string.home_all_music
        "music charts", "charts" -> R.string.home_music_charts
        "new releases" -> R.string.home_new_releases
        "moods & genres", "moods and genres" -> R.string.home_moods_and_genres
        "live for you" -> R.string.home_live_for_you
        "listen again" -> R.string.home_listen_again
        "new to you" -> R.string.home_new_to_you
        "trending" -> R.string.ui_trending
        "popular" -> R.string.ui_popular
        "latest" -> R.string.ui_latest
        "music" -> R.string.ui_music
        "live" -> R.string.ui_live
        "gaming" -> R.string.ui_gaming
        "news" -> R.string.ui_news
        "sports" -> R.string.ui_sports
        else -> null
    }

/** The localized shelf header, or [title] unchanged when it is not a known server label. */
@Composable
fun serverShelfTitle(title: String): String {
    val resource = title.shelfTitleResource ?: return title
    return stringResource(resource)
}
