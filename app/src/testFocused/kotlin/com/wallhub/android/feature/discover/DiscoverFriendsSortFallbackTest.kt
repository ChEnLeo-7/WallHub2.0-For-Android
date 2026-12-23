package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopPage
import com.wallhub.android.core.model.WorkshopSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** 好友排序目标不得降级到备份通道的 top_rated 热门冒充好友数据。 */
class DiscoverFriendsSortFallbackTest {
    private fun source(backup: RecordingBackupRepository, community: RecordingCommunityRepository) =
        DefaultDiscoverPageSource(
            unifiedWorkshopRepository = NullUnifiedRepository(),
            backupQueryRepository = backup,
            workshopRepository = community,
            collectionResolver = NullCollectionResolver(),
            networkBudget = DiscoverNetworkBudget(),
        )

    @Test
    fun `friends favorites sort skips backup top rated and uses community channel`() =
        runTest {
            val backup = RecordingBackupRepository(WorkshopPage(items = listOf(summary(id = 1L)), page = 1, hasNextPage = false))
            val community = RecordingCommunityRepository(WorkshopPage(items = listOf(summary(id = 2L)), page = 1, hasNextPage = false))
            val result =
                source(backup, community).page(
                    DiscoverPageRecipe(query = WorkshopBrowseQuery(sort = WorkshopSort.FRIENDS_FAVORITES)),
                    page = 1,
                    pageSize = 50,
                )
            assertEquals(listOf(2L), result.items.map { it.id })
            assertEquals(0, backup.calls, "好友排序不得走备份 top_rated 通道")
            assertEquals(1, community.calls)
        }

    @Test
    fun `friends created sort also skips backup top rated`() =
        runTest {
            val backup = RecordingBackupRepository(WorkshopPage(items = listOf(summary(id = 1L)), page = 1, hasNextPage = false))
            val community = RecordingCommunityRepository(WorkshopPage(items = listOf(summary(id = 2L)), page = 1, hasNextPage = false))
            val result =
                source(backup, community).page(
                    DiscoverPageRecipe(query = WorkshopBrowseQuery(sort = WorkshopSort.FRIENDS_CREATED)),
                    page = 1,
                    pageSize = 50,
                )
            assertEquals(listOf(2L), result.items.map { it.id })
            assertFalse(backup.calls > 0)
        }

    @Test
    fun `creator sdk empty page fails over to community author channel`() =
        runTest {
            val unified =
                object : com.wallhub.android.core.model.SteamUnifiedWorkshopRepository {
                    override suspend fun browsePublic(query: com.wallhub.android.core.model.WorkshopBrowseQuery): WorkshopPage =
                        WorkshopPage(items = emptyList(), page = query.page, hasNextPage = true, totalCount = 0, totalPages = 5)
                    override suspend fun getPublicDetail(workshopId: Long): com.wallhub.android.core.model.WorkshopDetail? = null
                    override suspend fun resolvePublicProfiles(accountIds: Collection<Long>): Map<Long, com.wallhub.android.core.model.SteamPublicProfile> = emptyMap()
                    override suspend fun getAuthenticatedComments(workshopId: Long, start: Int, count: Int, ownerId: String): com.wallhub.android.core.model.WorkshopCommentPage? = null
                }
            val backup = RecordingBackupRepository(WorkshopPage(items = listOf(summary(id = 9L)), page = 1, hasNextPage = false))
            val community = RecordingCommunityRepository(WorkshopPage(items = listOf(summary(id = 7L)), page = 1, hasNextPage = false))
            val source =
                DefaultDiscoverPageSource(
                    unifiedWorkshopRepository = unified,
                    backupQueryRepository = backup,
                    workshopRepository = community,
                    collectionResolver = NullCollectionResolver(),
                    networkBudget = DiscoverNetworkBudget(),
                )
            val result =
                source.page(
                    DiscoverPageRecipe(query = WorkshopBrowseQuery(creatorId = "76561198000000001", sort = WorkshopSort.MOST_RECENT, discoverLightCriteria = true)),
                    page = 1,
                    pageSize = 50,
                )
            assertEquals(listOf(7L), result.items.map { it.id }, "SDK 创作者空页须失败转移到社区作者通道")
            assertEquals(0, backup.calls, "创作者查询跳过备份通道")
            assertEquals(1, community.calls)
        }

    @Test
    fun `non friends sort still falls back to backup when sdk unavailable`() =
        runTest {
            val backup = RecordingBackupRepository(WorkshopPage(items = listOf(summary(id = 1L)), page = 1, hasNextPage = false))
            val community = RecordingCommunityRepository(WorkshopPage(items = listOf(summary(id = 2L)), page = 1, hasNextPage = false))
            val result =
                source(backup, community).page(
                    DiscoverPageRecipe(query = WorkshopBrowseQuery(sort = WorkshopSort.TRENDING)),
                    page = 1,
                    pageSize = 50,
                )
            assertEquals(listOf(1L), result.items.map { it.id })
            assertTrue(backup.calls > 0)
        }
}