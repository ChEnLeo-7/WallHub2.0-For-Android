package com.wallhub.android.core.model

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D6: Discover rails run the official light criteria; home and drill-down keep the heavy vocabulary. */
class WorkshopLightCriteriaTest {
    @Test
    fun `light criteria carries only the official vocabulary`() {
        val query =
            WorkshopBrowseQuery(
                tags = setOf("Anime"),
                officialTags = setOf("Approved"),
                excludedTags = setOf("Unspecified"),
                discoverLightCriteria = true,
            )
        val criteria = query.steamTagCriteria()
        assertTrue("Wallpaper" in criteria.requiredTags)
        assertTrue("Everyone" in criteria.requiredTags)
        assertTrue("Anime" in criteria.requiredTags)
        assertTrue("Approved" in criteria.requiredTags)
        assertFalse("Preset" in criteria.excludedTags)
        assertTrue("Unspecified" in criteria.excludedTags)
        // No type/rating/genre/resolution complement creeps in.
        assertFalse(criteria.excludedTags.any { it in STEAM_CONTENT_RATING_TAGS || it in STEAM_WORKSHOP_TYPE_TAGS })
    }

    @Test
    fun `default criteria keeps the heavy home vocabulary untouched`() {
        val criteria = WorkshopBrowseQuery().steamTagCriteria()
        assertTrue("Preset" in criteria.excludedTags)
        assertTrue("Wallpaper" in criteria.requiredTags)
    }

    @Test
    fun `light criteria post-filter skips the type gate and the nsfw blocklist`() {
        val lightQuery =
            WorkshopBrowseQuery(
                creatorId = "42",
                excludedTags = setOf("Unspecified"),
                discoverLightCriteria = true,
            )
        val nsfwTyped =
            WorkshopSummary(
                id = 1L,
                title = "NSFW scene",
                author = "",
                creatorId = "42",
                type = WorkshopType.SCENE,
                tags = listOf("NSFW", "Anime"),
            )
        assertTrue(lightQuery.matchesSteamWallpaperPage(nsfwTyped))

        val heavyQuery = lightQuery.copy(discoverLightCriteria = false)
        assertFalse(heavyQuery.matchesSteamWallpaperPage(nsfwTyped))
    }

    @Test
    fun `light criteria creator filter still applies on the backup channel`() {
        val lightQuery = WorkshopBrowseQuery(creatorId = "42", discoverLightCriteria = true)
        val otherCreator = WorkshopSummary(id = 2L, title = "Other", author = "", creatorId = "77")
        val ownCreator = WorkshopSummary(id = 3L, title = "Own", author = "", creatorId = "42")
        assertFalse(lightQuery.matchesSteamWallpaperPage(otherCreator))
        assertTrue(lightQuery.matchesSteamWallpaperPage(ownCreator))
    }
}