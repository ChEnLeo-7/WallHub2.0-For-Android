package com.wallhub.android.feature.discover

import com.wallhub.android.data.discover.DiscoverBackupQueryRepository
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopPage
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
            // Official fallback order: CM SDK -> backup proxy channel -> community HTML/Web API.
            // The backup channel ignores the creator itemid filter (measured), so its page
            // goes through the shared creator/exclusion gate before it reaches the rail.
            val loaded =
                recipe.collectionId?.let { collectionId ->
                    collectionResolver.browse(collectionId, page, pageSize)
                } ?: networkBudget.withPermit {
                    unifiedWorkshopRepository.browsePublic(query)
                } ?: networkBudget.withPermit {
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
                    backupPage?.copy(items = backupPage.items.filter(query::matchesSteamWallpaper))
                } ?: networkBudget.withPermit {
                    clientTagGroups = recipe.fallbackClientRequiredTagGroups
                    workshopRepository.browse(fallbackQuery)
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
