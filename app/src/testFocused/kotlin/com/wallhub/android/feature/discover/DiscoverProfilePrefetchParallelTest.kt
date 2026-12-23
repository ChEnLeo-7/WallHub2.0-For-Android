package com.wallhub.android.feature.discover

import com.wallhub.android.core.model.SteamPublicProfile
import com.wallhub.android.core.model.WorkshopAuthorPlaceholder
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopCommentPage
import com.wallhub.android.core.model.WorkshopDetail
import com.wallhub.android.core.model.WorkshopPage
import com.wallhub.android.core.model.WorkshopSummary
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 焦点创作者轨发布关键路径回归：封面就绪即提交、作者名留空占位，核心不触发资料族
 * 解析；VM 作者补丁在轨道发布后独立异步解析并回填。resolveFeatured 预取表透传与
 * 内联跳过语义单独验证。
 */
private const val CREATOR_ID = 76561198000000001L

class DiscoverProfilePrefetchParallelTest {
    @Test
    fun `resolveFeatured resolves creator persona through sdk channel when no prefetch given`() =
        runTest {
            val unified =
                FakeUnifiedRepository(
                    profileDelayMs = 1500,
                    profiles = mapOf(CREATOR_ID to SteamPublicProfile("Curator Name")),
                )
            val resolver = DiscoverMetadataResolver(unified, FakeCommunityRepository())

            val featured = resolver.resolveFeatured(listOf(focusCandidate()))

            assertEquals("Curator Name", featured.single().cover.author)
            assertEquals(1, unified.profileCalls)
        }

    @Test
    fun `resolveFeatured skips inline profile channel when prefetched table covers the seed`() =
        runTest {
            val unified =
                FakeUnifiedRepository(
                    profileDelayMs = 1500,
                    profiles = mapOf(CREATOR_ID to SteamPublicProfile("Curator Name")),
                )
            val resolver = DiscoverMetadataResolver(unified, FakeCommunityRepository())

            val featured =
                resolver.resolveFeatured(
                    listOf(focusCandidate()),
                    prefetchedProfiles = mapOf(CREATOR_ID to SteamPublicProfile("Curator Name")),
                )

            assertEquals("Curator Name", featured.single().cover.author)
            assertEquals(0, unified.profileCalls)
        }
}

@RunWith(RobolectricTestRunner::class)
class DiscoverFocusRailCommitCoreTest {
    @Test
    fun `focus rail commits covers first and backfills author name after slow profile gate`() =
        runTest {
            val unified =
                FakeUnifiedRepository(
                    profileDelayMs = 3000,
                    detailDelayMs = 100,
                    profiles = mapOf(CREATOR_ID to SteamPublicProfile("Curator Name")),
                )
            val resolver = DiscoverMetadataResolver(unified, FakeCommunityRepository())
            val partialTimes = mutableListOf<Long>()
            val startedAt = System.currentTimeMillis()

            val result =
                DiscoverFeedCoordinator.discoverFeaturedRailCore(
                    spec = focusShowcaseSpec(),
                    generation = 1L,
                    startedAt = startedAt,
                    resolver = resolver,
                    onPartial = { _, _ -> partialTimes += System.currentTimeMillis() - startedAt },
                )

            // 封面链约 3*100=300ms 即提交；资料门 3000ms 不得阻塞发布关键路径。
            val durationMs = result.metrics.durationMillis ?: Long.MAX_VALUE
            assertTrue(
                durationMs < 1500,
                "焦点轨应在封面就绪后先行提交，不被资料链阻塞，实际=${durationMs}ms",
            )
            assertTrue(partialTimes.isNotEmpty() && partialTimes.first() < 1500)
            // 提交时作者名为空占位，核心不触发资料族解析。
            assertTrue(result.featuredItems.all { it.cover.author.isBlank() })
            assertEquals(0, unified.profileCalls)
        }

    @Test
    fun `focus rail core commits even with invalid creator seeds`() =
        runTest {
            val unified =
                FakeUnifiedRepository(
                    profileDelayMs = 3000,
                    detailDelayMs = 100,
                    profiles = emptyMap(),
                )
            val resolver = DiscoverMetadataResolver(unified, FakeCommunityRepository())
            val spec =
                focusShowcaseSpec().copy(
                    children =
                        listOf(
                            focusChild("0", coverId = 910L),
                            focusChild("-5", coverId = 911L),
                            focusChild(CREATOR_ID.toString(), coverId = 912L),
                        ),
                )

            val result =
                DiscoverFeedCoordinator.discoverFeaturedRailCore(
                    spec = spec,
                    generation = 1L,
                    startedAt = System.currentTimeMillis(),
                    resolver = resolver,
                )

            val durationMs = result.metrics.durationMillis ?: Long.MAX_VALUE
            assertTrue(durationMs < 1500)
            assertEquals(0, unified.profileCalls)
            assertTrue(result.featuredItems.isNotEmpty())
        }
}

private fun focusCandidate() =
    DiscoverFeaturedCandidate(
        spec = focusRailSpec(DiscoverCategory.CREATOR),
        cover =
            WorkshopSummary(
                id = 900L,
                title = "Cover Title",
                author = "",
                creatorId = CREATOR_ID.toString(),
                authorPlaceholder = WorkshopAuthorPlaceholder.CREATOR,
            ),
    )

private fun focusShowcaseSpec() =
    DiscoverRailSpec(
        id = "curator:focus-creators",
        category = DiscoverCategory.CREATOR_SHOWCASE,
        semantic = "focus_creators",
        titleKind = DiscoverTitleKind.CREATOR,
        queryPlan =
            DiscoverQueryPlan(
                descriptorId = "focus-creators",
                semantic = "focus_creators",
                query = WorkshopBrowseQuery(creatorId = CREATOR_ID.toString()),
                fidelity = DiscoverQueryFidelity.EXACT,
            ),
        priority = 0.8f,
        weight = 1,
        sticky = true,
        source = DiscoverSpecSource.CURATOR_MANIFEST,
        drillDown = DiscoverDrillDown.CREATOR_RESULTS,
        children =
            listOf(
                focusChild(CREATOR_ID.toString(), coverId = 900L),
                focusChild(CREATOR_ID.toString(), coverId = 901L),
                focusChild(CREATOR_ID.toString(), coverId = 902L),
            ),
    )

private fun focusChild(creatorId: String, coverId: Long) =
    DiscoverRailSpec(
        id = "child-$coverId",
        category = DiscoverCategory.CREATOR,
        semantic = "focus_child",
        titleKind = DiscoverTitleKind.CREATOR,
        titleArgument = "Child $coverId",
        queryPlan =
            DiscoverQueryPlan(
                descriptorId = "child-$coverId",
                semantic = "focus_child",
                query = WorkshopBrowseQuery(creatorId = creatorId),
                fidelity = DiscoverQueryFidelity.EXACT,
            ),
        priority = 0.5f,
        weight = 1,
        sticky = false,
        source = DiscoverSpecSource.CURATOR_MANIFEST,
        drillDown = DiscoverDrillDown.CREATOR_RESULTS,
        coverSubmission = coverId,
    )

private fun focusRailSpec(category: DiscoverCategory) =
    DiscoverRailSpec(
        id = "test:$category",
        category = category,
        semantic = "test",
        titleKind = DiscoverTitleKind.CREATOR,
        queryPlan =
            DiscoverQueryPlan(
                descriptorId = "test",
                semantic = "test",
                query = WorkshopBrowseQuery(creatorId = CREATOR_ID.toString()),
                fidelity = DiscoverQueryFidelity.EXACT,
            ),
        priority = 1f,
        weight = 1,
        sticky = false,
        source = DiscoverSpecSource.CURATOR_MANIFEST,
        drillDown = DiscoverDrillDown.CREATOR_RESULTS,
    )

private class FakeUnifiedRepository(
    private val profileDelayMs: Long,
    private val profiles: Map<Long, SteamPublicProfile>,
    private val detailDelayMs: Long = 0,
) : com.wallhub.android.core.model.SteamUnifiedWorkshopRepository {
    var profileCalls = 0

    override suspend fun browsePublic(query: WorkshopBrowseQuery): WorkshopPage? = null

    override suspend fun getPublicDetail(workshopId: Long): WorkshopDetail {
        kotlinx.coroutines.delay(detailDelayMs)
        return WorkshopDetail(
            summary =
                WorkshopSummary(
                    id = workshopId,
                    title = "Cover $workshopId",
                    author = "",
                    authorPlaceholder = WorkshopAuthorPlaceholder.NONE,
                ),
        )
    }

    override suspend fun resolvePublicProfiles(
        accountIds: Collection<Long>,
    ): Map<Long, SteamPublicProfile> {
        profileCalls++
        kotlinx.coroutines.delay(profileDelayMs)
        return profiles.filterKeys { it in accountIds.toSet() }
    }

    override suspend fun getAuthenticatedComments(
        workshopId: Long,
        start: Int,
        count: Int,
        ownerId: String,
    ): WorkshopCommentPage? = null
}

private class FakeCommunityRepository : com.wallhub.android.core.model.WorkshopRepository {
    override suspend fun browse(query: WorkshopBrowseQuery): WorkshopPage = WorkshopPage(emptyList(), 1, false)

    override suspend fun getDetail(workshopId: Long): WorkshopDetail = error("unused")

    override suspend fun getComments(
        workshopId: Long,
        start: Int,
        count: Int,
        ownerId: String?,
    ): WorkshopCommentPage = error("unused")
}