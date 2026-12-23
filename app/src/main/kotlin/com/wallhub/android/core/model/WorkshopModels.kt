package com.wallhub.android.core.model

import java.util.Locale

const val WORKSHOP_COMMENT_MAX_LENGTH = 1_000

/** Wallpaper Engine's consumer app id: the App every Workshop read in this product is scoped to. */
const val WALLPAPER_ENGINE_APP_ID = 431_960

enum class WorkshopType {
    VIDEO,
    SCENE,
    WEB,
    UNKNOWN,
}

enum class WorkshopRating(
    val steamTag: String?,
) {
    ALL(null),
    EVERYONE("Everyone"),
    QUESTIONABLE("Questionable"),
    MATURE("Mature"),
}

enum class SubscriptionState {
    UNKNOWN,
    SUBSCRIBED,
    NOT_SUBSCRIBED,
}

enum class FavoriteState {
    UNKNOWN,
    FAVORITED,
    NOT_FAVORITED,
}

/** Lists owned by the signed-in Steam account rather than the public Workshop. */
enum class AccountWorkshopCollection {
    SUBSCRIPTIONS,
    FAVORITES,
}

/** Ordering for the signed-in account's subscriptions and favorites. */
enum class AccountWorkshopSort {
    RELATIONSHIP_DATE_DESC,
    TITLE_ASC,
    UPDATED_DESC,
    CREATED_DESC,
}

fun AccountWorkshopCollection.defaultSort(): AccountWorkshopSort =
    when (this) {
        AccountWorkshopCollection.SUBSCRIPTIONS -> AccountWorkshopSort.RELATIONSHIP_DATE_DESC
        AccountWorkshopCollection.FAVORITES -> AccountWorkshopSort.UPDATED_DESC
    }

enum class WorkshopSort {
    TRENDING,
    MOST_RECENT,
    TOP_RATED,
    MOST_VOTES,
    MOST_SUBSCRIBERS,
    FRIENDS_FAVORITES,
    FRIENDS_CREATED,
}

data class WorkshopBrowseQuery(
    val page: Int = 1,
    val pageSize: Int = 24,
    val searchText: String = "",
    val creatorId: String? = null,
    val type: WorkshopType? = null,
    val types: Set<WorkshopType> = emptySet(),
    val tags: Set<String> = emptySet(),
    val excludedTags: Set<String> = emptySet(),
    val requiredTagGroups: List<Set<String>> = emptyList(),
    val genres: Set<String> = emptySet(),
    val officialTags: Set<String> = emptySet(),
    val excludedOfficialTags: Set<String> = emptySet(),
    val resolutions: Set<String> = emptySet(),
    val ratings: Set<WorkshopRating> = setOf(WorkshopRating.EVERYONE),
    val days: Int = 30,
    val exactPhrase: Boolean = false,
    val sort: WorkshopSort = WorkshopSort.TRENDING,
    val allowNsfw: Boolean = false,
    val mobileCompatibleOnly: Boolean = false,
    val createdAfterEpochSeconds: Long? = null,
    val createdBeforeEpochSeconds: Long? = null,
    val language: Int = defaultSteamWorkshopLanguage(),
    // Discover-only light tag criteria: the official interface layer sends
    // includetags + Wallpaper + Everyone and nothing else. Home filters and result
    // drill-downs keep the heavy default vocabulary.
    val discoverLightCriteria: Boolean = false,
)

private fun defaultSteamWorkshopLanguage(): Int =
    if (Locale.getDefault().language == Locale.CHINESE.language) 6 else 0

data class AccountWorkshopQuery(
    val collection: AccountWorkshopCollection,
    val page: Int = 1,
    val pageSize: Int = 24,
    val searchText: String = "",
    val exactPhrase: Boolean = false,
    val resolveTotalCount: Boolean = false,
    val type: WorkshopType? = null,
    val types: Set<WorkshopType> = emptySet(),
    val tags: Set<String> = emptySet(),
    val ratings: Set<WorkshopRating> = emptySet(),
    val genres: Set<String> = emptySet(),
    val officialTags: Set<String> = emptySet(),
    val excludedOfficialTags: Set<String> = emptySet(),
    val resolutions: Set<String> = emptySet(),
    val sort: AccountWorkshopSort = collection.defaultSort(),
)

/** Favorites have no verified relationship-date ordering in the Steam provider. */
fun AccountWorkshopQuery.effectiveSort(): AccountWorkshopSort =
    if (collection == AccountWorkshopCollection.FAVORITES && sort == AccountWorkshopSort.RELATIONSHIP_DATE_DESC) {
        collection.defaultSort()
    } else {
        sort
    }

data class WorkshopPage(
    val items: List<WorkshopSummary>,
    val page: Int,
    val hasNextPage: Boolean,
    val totalCount: Int? = null,
    val totalPages: Int? = null,
    // 作者社区档案页判定为私密壳页（同源数字根路径+无工坊标识+私密标记）时为真，
    // 区别于普通无工坊内容的空页；默认 false 不影响既有调用方。
    val privateAuthor: Boolean = false,
)

data class WorkshopInteraction(
    val subscriptionState: SubscriptionState = SubscriptionState.UNKNOWN,
    val favoriteState: FavoriteState = FavoriteState.UNKNOWN,
)

/** Public Steam persona metadata used to enrich anonymous Workshop reads in bounded batches. */
data class SteamPublicProfile(
    val displayName: String,
    val avatarUrl: String? = null,
)

enum class WorkshopAuthorPlaceholder {
    NONE,
    USER,
    USER_WITH_ID,
    CREATOR,
}

data class WorkshopSummary(
    val id: Long,
    val title: String,
    val author: String,
    val creatorId: String? = null,
    val authorAvatarUrl: String? = null,
    val previewUrl: String? = null,
    val type: WorkshopType = WorkshopType.UNKNOWN,
    val tags: List<String> = emptyList(),
    val updatedAt: Long? = null,
    val subscriptions: Long? = null,
    val favorites: Long? = null,
    val views: Long? = null,
    // Published votes when a transport reports them (the backup query channel's `v`
    // field); null on transports that do not carry the number.
    val votes: Long? = null,
    val fileSizeBytes: Long? = null,
    val subscriptionState: SubscriptionState = SubscriptionState.UNKNOWN,
    val favoriteState: FavoriteState = FavoriteState.UNKNOWN,
    val isTitlePlaceholder: Boolean = false,
    val authorPlaceholder: WorkshopAuthorPlaceholder = WorkshopAuthorPlaceholder.NONE,
)

data class WorkshopContentIdentity(
    val consumerAppId: Long? = null,
    val depotId: Long? = null,
    val manifestId: Long? = null,
    val fileName: String? = null,
    val directUrl: String? = null,
)

data class WorkshopDetail(
    val summary: WorkshopSummary,
    val description: String = "",
    val fileSizeBytes: Long? = null,
    val previewMediaUrl: String? = null,
    val canPlay: Boolean = false,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
    val subscriptions: Long? = null,
    val creatorId: String? = null,
    val contentIdentity: WorkshopContentIdentity = WorkshopContentIdentity(),
)

data class WorkshopVideoOpenRequest(
    val workshopId: Long,
    val title: String = "",
    val expectedSizeBytes: Long? = null,
    val consumerAppId: Long? = null,
    val depotId: Long? = null,
    val manifestId: Long? = null,
    val fileName: String? = null,
    val directUrl: String? = null,
) {
    companion object {
        fun from(detail: WorkshopDetail): WorkshopVideoOpenRequest =
            WorkshopVideoOpenRequest(
                workshopId = detail.summary.id,
                title = detail.summary.title,
                expectedSizeBytes = detail.fileSizeBytes,
                consumerAppId = detail.contentIdentity.consumerAppId,
                depotId = detail.contentIdentity.depotId,
                manifestId = detail.contentIdentity.manifestId,
                fileName = detail.contentIdentity.fileName,
                directUrl = detail.contentIdentity.directUrl,
            )
    }
}

data class WorkshopComment(
    val author: String,
    val text: String,
    val authorId: String? = null,
    val avatarUrl: String? = null,
    val isCreator: Boolean = false,
    val timestamp: Long? = null,
    val dateLabel: String? = null,
    val isAuthorPlaceholder: Boolean = false,
)

data class WorkshopCommentPage(
    val comments: List<WorkshopComment>,
    val start: Int,
    val count: Int,
    val nextStart: Int,
    val total: Int? = null,
    val hasMore: Boolean = false,
    val ownerId: String? = null,
)

data class WorkshopResolutionGroup(
    val id: String,
    val options: List<String>,
)

object WorkshopFilterCatalog {
    val genres =
        listOf(
            "Abstract",
            "Animal",
            "Anime",
            "Cartoon",
            "CGI",
            "Cyberpunk",
            "Fantasy",
            "Game",
            "Girls",
            "Guys",
            "Landscape",
            "Medieval",
            "Memes",
            "MMD",
            "Music",
            "Nature",
            "Pixel art",
            "Relaxing",
            "Retro",
            "Sci-Fi",
            "Sports",
            "Technology",
            "Television",
            "Vehicle",
            "Unspecified",
        )

    val officialTags =
        listOf(
            "Approved",
            "Audio responsive",
            "3D",
            "Customizable",
            "Puppet Warp",
            "HDR",
            "Media Integration",
            "User Shortcut",
            "Video Texture",
            "Asset Pack",
        )

    val resolutionGroups =
        listOf(
            WorkshopResolutionGroup(
                "widescreen",
                listOf("Standard", "1280 x 720", "1366 x 768", "1920 x 1080", "2560 x 1440", "3840 x 2160"),
            ),
            WorkshopResolutionGroup("ultrawide", listOf("Ultrawide", "2560 x 1080", "3440 x 1440")),
            WorkshopResolutionGroup("dual", listOf("Dual monitor", "3840 x 1080", "5120 x 1440", "7680 x 2160")),
            WorkshopResolutionGroup("triple", listOf("Triple monitor", "4096 x 768", "5760 x 1080", "7680 x 1440", "11520 x 2160")),
            WorkshopResolutionGroup("portrait", listOf("Portrait", "720 x 1280", "1080 x 1920", "1440 x 2560", "2160 x 3840")),
            WorkshopResolutionGroup("other", listOf("Other resolution", "Dynamic resolution")),
        )

    val resolutions: List<String> = resolutionGroups.flatMap(WorkshopResolutionGroup::options)
}
