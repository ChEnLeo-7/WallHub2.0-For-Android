package com.wallhub.android.data.discover

import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopSort
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** D8: the backup URL encodes the full official criteria contract; the response maps onto the app model. */
class BackupQueryWorkshopRepositoryTest {
    private val repository = BackupQueryWorkshopRepository()

    @Test
    fun `url carries the full light criteria with application force-excluded`() {
        val url =
            repository.backupUrl(
                WorkshopBrowseQuery(
                    searchText = "Rain",
                    tags = setOf("Anime"),
                    officialTags = setOf("Approved"),
                    excludedTags = setOf("Unspecified"),
                    sort = WorkshopSort.TOP_RATED,
                    discoverLightCriteria = true,
                    page = 3,
                    pageSize = 20,
                ),
            )
        assertTrue("?sort=top_rated" in url)
        assertTrue("&category=keyword" in url)
        assertTrue("&text=Rain" in url)
        assertTrue("&searchText=Rain" in url)
        assertTrue("&limit=20" in url)
        assertTrue("&page=3" in url)
        // Official flattening: Wallpaper + includetags + official tags + Everyone.
        assertTrue("&requiredTags[0]=Wallpaper" in url)
        assertTrue("&requiredTags[1]=Anime" in url)
        assertTrue("&requiredTags[2]=Approved" in url)
        assertTrue("&requiredTags[3]=Everyone" in url)
        // Application is force-appended first, curator exclusions follow.
        assertTrue("&excludedTags[0]=Application" in url)
        assertTrue("&excludedTags[1]=Unspecified" in url)
    }

    @Test
    fun `creator query keeps the itemid parameter and author text out of the keyword text`() {
        val url =
            repository.backupUrl(
                WorkshopBrowseQuery(
                    creatorId = "76561198836466609",
                    searchText = "author:76561198836466609",
                    discoverLightCriteria = true,
                ),
            )
        assertTrue("&category=creator" in url)
        assertTrue("&itemid=76561198836466609" in url)
        assertTrue("&text=" !in url || "&text=author:" !in url)
        assertTrue("&requiredTags[0]=Wallpaper" in url)
        assertTrue("&requiredTags[1]=Everyone" in url)
    }

    @Test
    fun `response fields map onto the app summary and totalpagecount drives pagination`() {
        val payload =
            """
            {"date":"2026-12-22T00:00:00.000Z","totalpagecount":26,"items":[
                {"i":3644240991,"t":"Rain Wallpaper","p":"https://cdn.example/preview.jpg","c":"76561198162314487","s":1234,"u":1734500000,"v":812,"tg":["Scene","Anime"]}
            ]}
            """.trimIndent()

        val page = repository.parsePage(payload, page = 1, pageSize = 6)

        assertTrue(page.hasNextPage)
        assertEquals(26, page.totalPages)
        val item = page.items.single()
        assertEquals(3644240991L, item.id)
        assertEquals("Rain Wallpaper", item.title)
        assertEquals("https://cdn.example/preview.jpg", item.previewUrl)
        assertEquals("76561198162314487", item.creatorId)
        assertEquals(812L, item.votes)
        assertEquals(1734500000L, item.updatedAt)
        assertEquals(listOf("Scene", "Anime"), item.tags)
        assertEquals(com.wallhub.android.core.model.WorkshopType.SCENE, item.type)
    }

    @Test
    fun `last page reports no further pages`() {
        val payload = """{"totalpagecount":3,"items":[{"i":1,"t":"x","tg":[]}]}"""
        val page = repository.parsePage(payload, page = 3, pageSize = 20)
        assertEquals(false, page.hasNextPage)
    }
}