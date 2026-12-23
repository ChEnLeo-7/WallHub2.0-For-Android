package com.wallhub.android.feature.discover

import android.util.Log
import com.wallhub.android.data.discover.DiscoverBackupQueryRepository
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopPage
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.core.model.WorkshopRepository
import com.wallhub.android.core.model.matchesSteamWallpaper
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/** Canonical, feature-owned recipe for one Discover page, shared by rails and result screens. */
data class DiscoverPageRecipe(
    val query: WorkshopBrowseQuery,
    val fallbackQuery: WorkshopBrowseQuery = query,
    val collectionId: Long? = null,
    val clientRequiredTagGroups: List<Set<String>> = emptyList(),
    val fallbackClientRequiredTagGroups: List<Set<String>> = clientRequiredTagGroups,
)

private const val PAGE_TAG = "DiscoverPage"

/** Hides collection/query dispatch and Discover-only post-filtering behind one page seam. */
interface DiscoverPageSource {
    suspend fun page(
        recipe: DiscoverPageRecipe,
        page: Int,
        pageSize: Int,
    ): WorkshopPage
}

@Singleton
class DefaultDiscoverPageSource
    @Inject
    constructor(
        private val unifiedWorkshopRepository: SteamUnifiedWorkshopRepository,
        private val backupQueryRepository: DiscoverBackupQueryRepository,
        private val workshopRepository: WorkshopRepository,
        private val collectionResolver: DiscoverCollectionResolver,
        private val networkBudget: DiscoverNetworkBudget,
    ) : DiscoverPageSource {
        override suspend fun page(
            recipe: DiscoverPageRecipe,
            page: Int,
            pageSize: Int,
        ): WorkshopPage {
            val query = recipe.query.copy(page = page, pageSize = pageSize)
            val fallbackQuery = recipe.fallbackQuery.copy(page = page, pageSize = pageSize)
            var clientTagGroups = recipe.clientRequiredTagGroups
            var channel = "unknown"
            // Official fallback order: CM SDK -> backup proxy channel -> community HTML/Web API.
            // The backup channel ignores the creator itemid filter (measured), so its page
            // goes through the shared creator/exclusion gate before it reaches the rail.
            val sdkPage =
                networkBudget.withPermit {
                    unifiedWorkshopRepository.browsePublic(query)?.also { channel = "cm-sdk" }
                }
            // 创作者查询 SDK 通道返回空页（实测 items=0 且 hasNext=true 无限链式空转）时，
            // 视为该通道无法服务，继续社区作者页通道取真实作者作品，而非把空页当最终结果。
            val sdkEmptyCreator = sdkPage != null && query.creatorId != null && sdkPage.items.isEmpty()
            val loaded =
                recipe.collectionId?.let { collectionId ->
                    channel = "collection"
                    collectionResolver.browse(collectionId, page, pageSize)
                } ?: sdkPage?.takeUnless { sdkEmptyCreator } ?: networkBudget.withPermit {
                    // 好友排序目标跳过备份通道：备份后端把 FRIENDS_FAVORITES/FRIENDS_CREATED
                    // 一律重写为 top_rated，降级即冒充好友数据。创作者查询备份通道 creatorId
                    // 过滤实测不可靠，同样跳过，直接走社区作者页。社区也失败则异常上抛。
                    if (query.sort.isFriendsActivitySort() || query.creatorId != null) {
                        null
                    } else {
                        // The backup backend soft-filters required tags (measured), so the full
                        // criteria runs client-side as the floor: required tags, curator exclusions
                        // and the creator filter all apply here.
                        val backupPage =
                            try {
                                backupQueryRepository.browse(query)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                null
                            }
                        if (backupPage != null) channel = "backup"
                        backupPage?.copy(items = backupPage.items.filter(query::matchesSteamWallpaper))
                    }
                } ?: networkBudget.withPermit {
                    channel = "community"
                    clientTagGroups = recipe.fallbackClientRequiredTagGroups
                    workshopRepository.browse(fallbackQuery)
                }
            // Page-response evidence: the exact query parameters the rail sent and what the
            // channel answered, so trend-window behaviour can be verified against raw responses.
            // Swallowed: page source also runs in plain JVM tests without the log native impl.
            runCatching {
                Log.i(
                    PAGE_TAG,
                    "page-response channel=$channel days=${query.days} " +
                        "createdAfter=${query.createdAfterEpochSeconds} createdBefore=${query.createdBeforeEpochSeconds} " +
                        "sort=${query.sort} items=${loaded.items.size} hasNext=${loaded.hasNextPage}",
                )
            }
            val filtered =
                loaded.items
                    .filter { item ->
                        clientTagGroups.all { group ->
                            group.any { required -> item.tags.any { tag -> tag.equals(required, ignoreCase = true) } }
                        }
                    }.let { items ->
                        if (recipe.collectionId == null) items else items.filter(query::matchesSteamWallpaper)
                    }
            return loaded.copy(items = filtered)
        }
    }

/** 好友活动排序：备份通道对其一律重写为 top_rated，不可作为等价降级。 */
private fun WorkshopSort.isFriendsActivitySort(): Boolean =
    this == WorkshopSort.FRIENDS_FAVORITES || this == WorkshopSort.FRIENDS_CREATED
