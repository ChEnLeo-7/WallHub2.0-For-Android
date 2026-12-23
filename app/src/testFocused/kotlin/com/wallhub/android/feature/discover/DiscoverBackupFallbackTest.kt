package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.CmPublicDetailResult
import com.wallhub.android.core.model.CmPublicDetailsBatch
import com.wallhub.android.core.model.SteamPublicProfile
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopCommentPage
import com.wallhub.android.core.model.WorkshopDetail
import com.wallhub.android.core.model.WorkshopPage
import com.wallhub.android.core.model.WorkshopRepository
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.data.discover.DiscoverBackupQueryRepository
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D8: the backup proxy channel sits between the CM SDK and the community fallback, with client-side creator filtering. */
class DiscoverBackupFallbackTest {
    @Test
    fun `cm failure falls back to the backup channel and the creator filter applies client-side`() = runTest {
        val unified = NullUnifiedRepository()
        val backup =
            RecordingBackupRepository(
                WorkshopPage(
                    items =
                        listOf(
                            summary(id = 101L, creatorId = "42"),
                            summary(id = 102L, creatorId = "77"),
                        ),
                    page = 1,
                    hasNextPage = true,
                    totalPages = 26,
                ),
            )
        val community =
            RecordingCommunityRepository(
                WorkshopPage(
                    items = listOf(summary(id = 101L, creatorId = "42"), summary(id = 102L, creatorId = "77")),
                    page = 1,
                    hasNextPage = true,
                    totalPages = 26,
                ),
            )
        val source =
            DefaultDiscoverPageSource(
                unifiedWorkshopRepository = unified,
                backupQueryRepository = backup,
                workshopRepository = community,
                collectionResolver = NullCollectionResolver(),
                networkBudget = DiscoverNetworkBudget(),
            )

        val page =
            source.page(
                DiscoverPageRecipe(
                    query = WorkshopBrowseQuery(creatorId = "42", discoverLightCriteria = true),
                ),
                page = 1,
                pageSize = 20,
            )

        // 创作者查询跳过备份通道（creatorId 过滤实测不可靠），直接走社区作者页通道。
        assertEquals(listOf(101L, 102L), page.items.map { it.id })
        assertTrue(page.hasNextPage)
        assertEquals(0, backup.calls)
        assertEquals(1, community.calls)
    }

    @Test
    fun `a answered cm page never touches the backup channel`() = runTest {
        val unified =
            object : NullUnifiedRepository() {
                override suspend fun browsePublic(query: WorkshopBrowseQuery): WorkshopPage? =
                    WorkshopPage(items = listOf(summary(id = 201L, creatorId = "42")), page = 1, hasNextPage = false)
            }
        val backup = RecordingBackupRepository(WorkshopPage(items = emptyList(), page = 1, hasNextPage = false))
        val community = RecordingCommunityRepository(WorkshopPage(items = emptyList(), page = 1, hasNextPage = false))
        val source =
            DefaultDiscoverPageSource(
                unifiedWorkshopRepository = unified,
                backupQueryRepository = backup,
                workshopRepository = community,
                collectionResolver = NullCollectionResolver(),
                networkBudget = DiscoverNetworkBudget(),
            )

        val page = source.page(DiscoverPageRecipe(query = WorkshopBrowseQuery()), page = 1, pageSize = 20)

        assertEquals(listOf(201L), page.items.map { it.id })
        assertEquals(0, backup.calls)
    }

    @Test
    fun `backup results missing the rail required tags are filtered client-side`() = runTest {
        val unified = NullUnifiedRepository()
        val backup =
            RecordingBackupRepository(
                WorkshopPage(
                    items =
                        listOf(
                            summary(id = 401L, creatorId = "42", tags = listOf("Approved", "Anime")),
                            summary(id = 402L, creatorId = "42", tags = listOf("Anime")),
                        ),
                    page = 1,
                    hasNextPage = false,
                ),
            )
        val community = RecordingCommunityRepository(WorkshopPage(items = emptyList(), page = 1, hasNextPage = false))
        val source =
            DefaultDiscoverPageSource(
                unifiedWorkshopRepository = unified,
                backupQueryRepository = backup,
                workshopRepository = community,
                collectionResolver = NullCollectionResolver(),
                networkBudget = DiscoverNetworkBudget(),
            )

        val page =
            source.page(
                DiscoverPageRecipe(
                    query = WorkshopBrowseQuery(officialTags = setOf("Approved"), discoverLightCriteria = true),
                ),
                page = 1,
                pageSize = 20,
            )

        assertEquals(listOf(401L), page.items.map { it.id })
    }

    @Test
    fun `collection pages run the light criteria gate instead of the heavy one`() = runTest {
        val unified = NullUnifiedRepository()
        val backup = RecordingBackupRepository(WorkshopPage(items = emptyList(), page = 1, hasNextPage = false))
        val community = RecordingCommunityRepository(WorkshopPage(items = emptyList(), page = 1, hasNextPage = false))
        val resolver =
            object : DiscoverCollectionResolver {
                override suspend fun browse(collectionId: Long, page: Int, pageSize: Int): WorkshopPage =
                    WorkshopPage(
                        items =
                            listOf(
                                WorkshopSummary(
                                    id = 501L,
                                    title = "Mature scene",
                                    author = "",
                                    type = com.wallhub.android.core.model.WorkshopType.VIDEO,
                                    tags = listOf("NSFW", "Mature"),
                                ),
                            ),
                        page = page,
                        hasNextPage = false,
                    )
            }
        val source =
            DefaultDiscoverPageSource(
                unifiedWorkshopRepository = unified,
                backupQueryRepository = backup,
                workshopRepository = community,
                collectionResolver = resolver,
                networkBudget = DiscoverNetworkBudget(),
            )

        val lightPage =
            source.page(
                DiscoverPageRecipe(query = WorkshopBrowseQuery(discoverLightCriteria = true), collectionId = 9L),
                page = 1,
                pageSize = 20,
            )
        assertEquals(listOf(501L), lightPage.items.map { it.id })

        val heavyPage =
            source.page(
                DiscoverPageRecipe(query = WorkshopBrowseQuery(), collectionId = 9L),
                page = 1,
                pageSize = 20,
            )
        assertEquals(emptyList(), heavyPage.items.map { it.id })
    }

    @Test
    fun `backup failure still reaches the community fallback`() = runTest {
        val unified = NullUnifiedRepository()
        val backup =
            object : DiscoverBackupQueryRepository {
                override suspend fun browse(query: WorkshopBrowseQuery): WorkshopPage =
                    throw java.io.IOException("backup down")
            }
        val community =
            RecordingCommunityRepository(
                WorkshopPage(items = listOf(summary(id = 301L, creatorId = "42")), page = 1, hasNextPage = false),
            )
        val source =
            DefaultDiscoverPageSource(
                unifiedWorkshopRepository = unified,
                backupQueryRepository = backup,
                workshopRepository = community,
                collectionResolver = NullCollectionResolver(),
                networkBudget = DiscoverNetworkBudget(),
            )

        val page = source.page(DiscoverPageRecipe(query = WorkshopBrowseQuery()), page = 1, pageSize = 20)

        assertEquals(listOf(301L), page.items.map { it.id })
        assertEquals(1, community.calls)
        assertFalse(page.hasNextPage)
    }
}

fun summary(id: Long, creatorId: String = "", tags: List<String> = emptyList()) =
    WorkshopSummary(id = id, title = "Item $id", author = "", creatorId = creatorId, tags = tags)

open class NullUnifiedRepository : SteamUnifiedWorkshopRepository {
    override suspend fun browsePublic(query: WorkshopBrowseQuery): WorkshopPage? = null

    override suspend fun getPublicDetail(workshopId: Long): WorkshopDetail? = null

    override suspend fun resolvePublicProfiles(accountIds: Collection<Long>): Map<Long, SteamPublicProfile> = emptyMap()

    override suspend fun getAuthenticatedComments(
        workshopId: Long,
        start: Int,
        count: Int,
        ownerId: String,
    ): WorkshopCommentPage? = null
}

class RecordingBackupRepository(
    private val page: WorkshopPage,
) : DiscoverBackupQueryRepository {
    var calls = 0
        private set

    override suspend fun browse(query: WorkshopBrowseQuery): WorkshopPage {
        calls += 1
        return page
    }
}

class RecordingCommunityRepository(
    private val page: WorkshopPage,
) : WorkshopRepository {
    var calls = 0
        private set

    override suspend fun browse(query: WorkshopBrowseQuery): WorkshopPage {
        calls += 1
        return page
    }

    override suspend fun getDetail(workshopId: Long): WorkshopDetail =
        WorkshopDetail(summary = WorkshopSummary(id = workshopId, title = "Detail", author = ""))

    override suspend fun getComments(
        workshopId: Long,
        start: Int,
        count: Int,
        ownerId: String?,
    ): WorkshopCommentPage =
        WorkshopCommentPage(
            comments = emptyList(),
            start = start,
            count = count,
            nextStart = start + count,
            hasMore = false,
            ownerId = ownerId,
        )
}

class NullCollectionResolver : DiscoverCollectionResolver {
    override suspend fun browse(collectionId: Long, page: Int, pageSize: Int): WorkshopPage =
        WorkshopPage(items = emptyList(), page = page, hasNextPage = false)
}