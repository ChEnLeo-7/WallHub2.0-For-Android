package com.wallhub.android.feature.discover

import com.wallhub.android.R
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.toResultsDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.unit.dp
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Regression cover for the live double-"焦点创作者" scene after the personal published
 * rail was removed from the Discover feed: the focus creator showcase rail (READY with
 * cards) keeps its fixed label, plain creator rails prefer a resolved trustworthy
 * nickname and fall back to the generic "创作者" label, and the Chinese strings never
 * collide. Titles resolve through the exact plan the home rail UI composable consumes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "zh-rCN")
class DiscoverTitleRoutingTest {

    private val context
        get() = RuntimeEnvironment.getApplication()

    /** Resolves through the exact plan the home rail UI composable consumes. */
    private fun titleOf(rail: DiscoverRailState): String {
        val plan = discoverRailTitlePlan(rail)
        plan.literal?.let { return it }
        return if (plan.args.isEmpty()) context.getString(plan.resId) else context.getString(plan.resId, *plan.args.toTypedArray())
    }

    private fun childSpec(index: Int) =
        DiscoverRailSpec(
            id = "curator:child-$index",
            category = DiscoverCategory.CREATOR,
            semantic = "creator",
            titleKind = DiscoverTitleKind.CREATOR,
            queryPlan =
                DiscoverQueryPlan(
                    descriptorId = "curator:child-$index",
                    semantic = "creator",
                    query = WorkshopBrowseQuery(discoverLightCriteria = true, language = 0, sort = WorkshopSort.MOST_RECENT),
                    fidelity = DiscoverQueryFidelity.EXACT,
                ),
            priority = 0f,
            weight = 1,
            sticky = false,
            source = DiscoverSpecSource.CURATOR_MANIFEST,
            drillDown = DiscoverDrillDown.CREATOR_RESULTS,
        )

    private fun focusShowcaseSpec(children: Int) =
        DiscoverRailSpec(
            id = "curator:focus-creators",
            category = DiscoverCategory.CREATOR_SHOWCASE,
            semantic = "creator_showcase",
            titleKind = DiscoverTitleKind.CREATOR,
            queryPlan =
                DiscoverQueryPlan(
                    descriptorId = "showcase",
                    semantic = "showcase",
                    query = null,
                    fidelity = DiscoverQueryFidelity.UNSUPPORTED,
                ),
            priority = 0.8f,
            weight = children,
            sticky = true,
            source = DiscoverSpecSource.CURATOR_MANIFEST,
            drillDown = DiscoverDrillDown.FULL_QUERY_RESULTS,
            children = List(children) { childSpec(it) },
        )

    private fun plainCreatorSpec(id: String) =
        DiscoverRailSpec(
            id = id,
            category = DiscoverCategory.CREATOR,
            semantic = "creator",
            titleKind = DiscoverTitleKind.CREATOR,
            queryPlan =
                DiscoverQueryPlan(
                    descriptorId = id,
                    semantic = "creator",
                    query = WorkshopBrowseQuery(discoverLightCriteria = true, language = 0, sort = WorkshopSort.MOST_RECENT),
                    fidelity = DiscoverQueryFidelity.EXACT,
                ),
            priority = 0f,
            weight = 1,
            sticky = false,
            source = DiscoverSpecSource.CURATOR_MANIFEST,
            drillDown = DiscoverDrillDown.CREATOR_RESULTS,
        )

    private fun summary(id: Long) =
        WorkshopSummary(id = id, title = "wall-$id", author = "author-$id", creatorId = "76561198000000000")

    @Test
    fun `focus showcase keeps its fixed label even with a resolved title`() {
        val state =
            DiscoverRailState(
                spec = focusShowcaseSpec(children = 3),
                loadState = DiscoverRailLoadState.READY,
                items = listOf(summary(1L), summary(2L), summary(3L)),
                resolvedTitle = "某创作者昵称",
            )
        assertEquals("焦点创作者", titleOf(state))
    }

    @Test
    fun `plain creator prefers resolved nickname over generic label`() {
        val withNickname =
            DiscoverRailState(
                spec = plainCreatorSpec("curator:plain-nick"),
                loadState = DiscoverRailLoadState.READY,
                items = listOf(summary(9L)),
                resolvedTitle = "LaxiB3",
            )
        assertEquals("LaxiB3", titleOf(withNickname))

        val blankNickname =
            DiscoverRailState(
                spec = plainCreatorSpec("curator:plain-blank"),
                loadState = DiscoverRailLoadState.EMPTY,
                resolvedTitle = "   ",
            )
        assertEquals("创作者", titleOf(blankNickname))

        val noNickname =
            DiscoverRailState(
                spec = plainCreatorSpec("curator:plain-none"),
                loadState = DiscoverRailLoadState.EMPTY,
            )
        assertEquals("创作者", titleOf(noNickname))
    }

    @Test
    fun `live scene focus rail and plain creator rail labels stay distinct`() {
        val focusState =
            DiscoverRailState(
                spec = focusShowcaseSpec(children = 3),
                loadState = DiscoverRailLoadState.READY,
                items = listOf(summary(1L), summary(2L), summary(3L)),
            )
        val plainState =
            DiscoverRailState(
                spec = plainCreatorSpec("curator:plain-live"),
                loadState = DiscoverRailLoadState.EMPTY,
            )
        assertNotEquals(focusState.spec.id, plainState.spec.id)
        assertEquals("焦点创作者", titleOf(focusState))
        assertEquals("创作者", titleOf(plainState))
        assertNotEquals(titleOf(focusState), titleOf(plainState))
    }

    @Test
    fun `chinese labels for focus creator and plain creator never collide`() {
        val focus = context.getString(R.string.discover_focus_creators)
        val plainCreator = context.getString(R.string.discover_rail_creator)
        assertEquals("焦点创作者", focus)
        assertEquals("创作者", plainCreator)
        assertTrue(focus != plainCreator)
    }

    @Test
    fun `rail frame geometry is stable per spec and matches the carousel it renders`() {
        // Focus showcase spec carries children from assembly: compact featured geometry.
        val focus = focusShowcaseSpec(children = 3)
        assertEquals(210.dp, discoverRailFrameHeight(focus))
        assertEquals(190.dp, discoverRailCardWidth(focus))
        // Plain spec: standard carousel geometry, identical before and after content arrives
        // because geometry derives only from the spec, never from mid-load featured state.
        val plain = plainCreatorSpec("curator:geom")
        assertEquals(236.dp, discoverRailFrameHeight(plain))
        assertEquals(220.dp, discoverRailCardWidth(plain))
    }

    @Test
    fun `results navigation carries the creator title kind and nickname argument`() {
        val destination = plainCreatorSpec("curator:plain-nav").toResultsDestination(resolvedTitle = "LaxiB3")
        assertEquals("curator:plain-nav", destination.railId)
        assertEquals(DiscoverTitleKind.CREATOR.name, destination.titleKind)
        assertEquals("LaxiB3", destination.titleArgument)
    }
}

@RunWith(RobolectricTestRunner::class)
class DiscoverTitleRoutingEnglishTest {

    private val context
        get() = RuntimeEnvironment.getApplication()

    @Test
    fun `english labels stay distinct`() {
        val focus = context.getString(R.string.discover_focus_creators)
        val plainCreator = context.getString(R.string.discover_rail_creator)
        assertEquals("Focus creators", focus)
        assertEquals("Creator", plainCreator)
        assertTrue(focus != plainCreator)
    }
}