package com.wallhub.android.data.discover

import com.wallhub.android.feature.discover.model.DiscoverCuratorCategory
import org.junit.Test
import kotlin.test.assertEquals

/** D4 + D5: the legacy explore whitelist consumes every official category and reads coversubmission. */
class LegacyExploreCategoryConsumptionTest {
    @Test
    fun `genre misc and highlight items are consumed without rejection`() {
        val json =
            """
            {"response":{"items":[
                {"category":"genre","tags":["Anime"],"includetags":["Anime"],"querytypes":["top_rated"]},
                {"category":"misc","querytypes":["trend_year"]},
                {"category":"highlight","itemid":"76561198836466609","querytypes":["published_votes"],"coversubmission":"1884277090"},
                {"category":"keyword","tags":["Rain"]}
            ]}}
            """.trimIndent()

        val parsed = LegacyExploreCuratorParser.parse(json)

        // The keyword item without a keyword is still dropped; everything else lands.
        assertEquals(3, parsed.descriptors.size)
        assertEquals(1, parsed.rejectedItemCount)
        assertEquals(
            listOf(DiscoverCuratorCategory.GENRE, DiscoverCuratorCategory.MISC, DiscoverCuratorCategory.HIGHLIGHT),
            parsed.descriptors.map { it.category },
        )
        val highlight = parsed.descriptors.last()
        assertEquals("76561198836466609", highlight.itemId)
        assertEquals("1884277090", highlight.coverSubmission)
        assertEquals(listOf("published_votes"), highlight.queryTypes)
    }

    @Test
    fun `genre subject falls back to the first include tag`() {
        val json =
            """
            {"response":{"items":[
                {"category":"genre","tags":["Nature","Abstract"],"includetags":["Nature"],"querytypes":["top_rated"]}
            ]}}
            """.trimIndent()
        val parsed = LegacyExploreCuratorParser.parse(json)
        assertEquals("Nature", parsed.descriptors.single().includeTags.first())
        assertEquals(listOf("Nature"), parsed.descriptors.single().includeTags)
    }

    @Test
    fun `manifest sections pass coversubmission through to the legacy pipeline`() {
        val json =
            """
            {"schemaVersion":1,"revision":"rev-1","sections":[
                {"id":"season-summer","category":"collection","itemId":"1884277844","tags":["Curated"],"coversubmission":"1884277844","coverPolicy":"auto","sticky":true}
            ]}
            """.trimIndent()
        val parsed = DiscoverCuratorManifestParser.parse(json)
        val descriptor = parsed.descriptors.single()
        assertEquals(DiscoverCuratorCategory.COLLECTION, descriptor.category)
        assertEquals("1884277844", descriptor.coverSubmission)
        assertEquals("auto", descriptor.coverPolicy)
    }
}