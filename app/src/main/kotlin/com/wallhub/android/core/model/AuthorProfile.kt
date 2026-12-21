package com.wallhub.android.core.model

/** 作者社区统计（关注者数）的可用状态；不可用时界面显示明确说明而非未知错误。 */
enum class AuthorFollowersStatus { LOADING, AVAILABLE, UNAVAILABLE, PRIVATE, RATE_LIMITED }

/** 一次作者社区页读取的结果：取不到关注者数时区分「主页私密」「被限流」与「暂时失败」。 */
data class AuthorFollowersOutcome(
    val followers: Long? = null,
    val privateProfile: Boolean = false,
    val rateLimited: Boolean = false,
)

/** 作者页头部的玩家资料：昵称与头像地址，任一来源取到即可展示。 */
data class AuthorPersona(
    val name: String,
    val avatarUrl: String? = null,
)

/** 作者收藏页签的状态：未登录、加载中、有数据、空、失败。 */
enum class AuthorFavoritesStatus { IDLE, LOADING, NEED_LOGIN, LOADED, EMPTY, FAILED }

/** 一次作者收藏读取的结果：未登录时仅带 needsLogin 标记。 */
data class AuthorFavoritesParsedResult(
    val items: List<WorkshopSummary> = emptyList(),
    val needsLogin: Boolean = false,
    val failed: Boolean = false,
)

data class AuthorFavoritesResult(
    val items: List<WorkshopSummary> = emptyList(),
    val needsLogin: Boolean = false,
    val failed: Boolean = false,
)