package com.hhst.youtubelite.subscriptions.domain

import com.hhst.youtubelite.home.domain.FeedItem

data class SubscriptionsPage(
    val items: List<FeedItem.Video>,
    val channels: List<SubscribedChannel>,
    val nextKey: String? = null,
)

data class SubscribedChannel(
    val channelId: String,
    val name: String,
    val avatar: String,
    val metadata: String,
    val hasNewContent: Boolean = false,
    /** The server's FEsubscriptions channel filter, independent of channel-home navigation. */
    val subscriptionParams: String? = null,
)

data class ChannelDirectoryPage(val channels: List<SubscribedChannel>, val nextKey: String? = null)

sealed interface SubscriptionsContent {
    data object Loading : SubscriptionsContent
    data class SignedOut(val prompt: com.hhst.youtubelite.library.domain.SignInPrompt) : SubscriptionsContent
    /**
     * A filtered page can be empty while the server still has more; [emptyAutoLoads]
     * bounds the automatic continuations — past the bound the screen offers Load more.
     */
    data class Feed(
        val page: SubscriptionsPage,
        val append: com.hhst.youtubelite.home.domain.AppendState = com.hhst.youtubelite.home.domain.AppendState.Idle,
        val emptyAutoLoads: Int = 0,
    ) : SubscriptionsContent
    data object Failed : SubscriptionsContent
}

/** The subscribed-channel list is its own read: it loads and fails independently of the feed. */
sealed interface SubscriptionsChannels {
    data object Loading : SubscriptionsChannels
    data class Ready(
        val channels: List<SubscribedChannel>,
        /** Continuation for the directory; null when every subscribed channel is present. */
        val nextKey: String? = null,
        val append: com.hhst.youtubelite.home.domain.AppendState = com.hhst.youtubelite.home.domain.AppendState.Idle,
    ) : SubscriptionsChannels
    data object Failed : SubscriptionsChannels
}

sealed interface SubscriptionsOverlay {
    data object None : SubscriptionsOverlay
    data object Search : SubscriptionsOverlay
    data object Channels : SubscriptionsOverlay
    data class Menu(val videoId: String) : SubscriptionsOverlay
}

data class SubscriptionsUiState(
    val signedIn: Boolean = false,
    val content: SubscriptionsContent = SubscriptionsContent.Loading,
    /** Subscribed channels for the overlay and the phone avatar strip; separate from the feed read. */
    val channels: SubscriptionsChannels = SubscriptionsChannels.Loading,
    val overlay: SubscriptionsOverlay = SubscriptionsOverlay.None,
    val query: String = "",
    val selectedChip: SubscriptionsChip = SubscriptionsChip.All,
    val selectedChannel: SubscribedChannel? = null,
    /** Chips the backend can serve; production hides the lanes the server rejects. */
    val chips: List<SubscriptionsChip> = SubscriptionsChip.entries,
    /** Production mode: the item menu writes through the save sheet and feedback rows hide. */
    val live: Boolean = false,
    /** Set while the open menu's deferred get_panel read is in flight. */
    val menuLoading: Boolean = false,
    /** Set when that read failed; the sheet offers one retry row. */
    val menuFailed: Boolean = false,
    /** Set when a read came back as a `/sorry` traffic challenge; loaded rows stay visible. */
    val verification: com.hhst.youtubelite.core.VerificationRequired? = null,
)

enum class SubscriptionsChip(val label: String) {
    All("All"), Latest("Latest"), Today("Today"), ContinueWatching("Continue watching"),
    Unwatched("Unwatched"), Live("Live"), Posts("Posts");
}

object SubscriptionsSort {
    private val NUMBER_UNIT = Regex(
        """(\d+)\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?|days?|weeks?|wks?|months?|mos?|years?|yrs?|秒钟?|分钟?|小时|小時|天|日|周|週|星期|个月|個月|年|時間|日間|週間|か月|ヶ月)""",
        RegexOption.IGNORE_CASE,
    )
    private val ISO_DATE = Regex("""(\d{4})-(\d{2})-(\d{2})""")

    fun sortByLatest(items: List<FeedItem.Video>): List<FeedItem.Video> =
        items.sortedWith(compareBy { publishedAgeSeconds(it) })

    fun publishedAgeSeconds(video: FeedItem.Video): Long {
        if (video.live) return 0L
        val raw = video.age?.takeIf { it.isNotBlank() }
            ?: video.metadata.substringAfterLast('·', "").trim()
        if (raw.isBlank()) return Long.MAX_VALUE
        val lower = raw.lowercase()
        if ("just now" in lower || "刚刚" in lower || "剛剛" in lower || "いま" in lower) return 1L
        if ("today" in lower || "今天" in lower || "今日" in lower) return 12L * 3600L
        if ("yesterday" in lower || "昨天" in lower || "昨日" in lower) return 24L * 3600L

        NUMBER_UNIT.find(lower)?.let { match ->
            val value = match.groupValues[1].toLongOrNull() ?: return@let
            val unit = match.groupValues[2].lowercase()
            val multiplier = when {
                unit.startsWith("sec") || unit.startsWith("秒") -> 1L
                unit.startsWith("min") || unit.startsWith("分") -> 60L
                unit.startsWith("hour") || unit.startsWith("hr") || unit.startsWith("小时") || unit.startsWith("小時") || unit.startsWith("時間") -> 3600L
                unit.startsWith("day") || unit == "天" || unit == "日" || unit == "日間" -> 86400L
                unit.startsWith("week") || unit.startsWith("wk") || unit == "周" || unit == "週" || unit == "星期" || unit == "週間" -> 604800L
                unit.startsWith("month") || unit.startsWith("mo") || unit.contains("月") -> 2592000L
                unit.startsWith("year") || unit.startsWith("yr") || unit == "年" -> 31536000L
                else -> 1L
            }
            return (value * multiplier).coerceAtLeast(1L)
        }

        ISO_DATE.find(lower)?.let { match ->
            val y = match.groupValues[1].toLongOrNull() ?: return@let
            val m = match.groupValues[2].toLongOrNull() ?: return@let
            val d = match.groupValues[3].toLongOrNull() ?: return@let
            // Descending date -> smaller age value
            val dayOrdinal = y * 366L + m * 31L + d
            return (1_000_000_000L - dayOrdinal).coerceAtLeast(1L)
        }

        return Long.MAX_VALUE
    }
}

sealed interface SubscriptionsNavigationRequest {
    data class Watch(val videoId: String) : SubscriptionsNavigationRequest
    data class Channel(val channelId: String) : SubscriptionsNavigationRequest
    data class Search(val query: String) : SubscriptionsNavigationRequest
    data class MenuAction(val videoId: String, val action: com.hhst.youtubelite.home.domain.FeedMenuAction) : SubscriptionsNavigationRequest
    data class Destination(val tab: com.hhst.youtubelite.ui.components.MainTab) : SubscriptionsNavigationRequest
    data class OpenVerification(val challengeUrl: String) : SubscriptionsNavigationRequest
    data object Manage : SubscriptionsNavigationRequest
    data object SignIn : SubscriptionsNavigationRequest
    data object VoiceSearch : SubscriptionsNavigationRequest
}

sealed interface SubscriptionsAction {
    data object Retry : SubscriptionsAction
    data object LoadNext : SubscriptionsAction
    data object OpenSearch : SubscriptionsAction
    data object CloseOverlay : SubscriptionsAction
    data class QueryChanged(val query: String) : SubscriptionsAction
    data class SubmitSearch(val query: String) : SubscriptionsAction
    data class SelectChip(val chip: SubscriptionsChip) : SubscriptionsAction
    data object ShowChannels : SubscriptionsAction
    data object CloseChannels : SubscriptionsAction
    data object RetryChannels : SubscriptionsAction
    data object LoadMoreChannels : SubscriptionsAction
    data class OpenVideo(val videoId: String) : SubscriptionsAction
    data class OpenChannel(val channelId: String) : SubscriptionsAction
    /** null returns to the combined subscriptions feed. */
    data class SelectChannel(val channelId: String?) : SubscriptionsAction
    data class OpenMenu(val videoId: String) : SubscriptionsAction
    data class MenuSelected(val action: com.hhst.youtubelite.home.domain.FeedMenuAction) : SubscriptionsAction
    data class Destination(val tab: com.hhst.youtubelite.ui.components.MainTab) : SubscriptionsAction
    data object SignIn : SubscriptionsAction
    data object Manage : SubscriptionsAction
    data object VoiceSearch : SubscriptionsAction
    data object DismissVerification : SubscriptionsAction
    data class OpenVerification(val challengeUrl: String) : SubscriptionsAction
}

object SubscriptionsLayout {
    fun columns(width: Float): Int = when {
        width < 528f -> 1
        width < 994f -> 2
        width < 1320f -> 3
        width < 1646f -> 4
        width < 1972f -> 5
        else -> 6
    }
    fun outerPadding(width: Float): Float = if (width < 528f) 0f else 16f
}
