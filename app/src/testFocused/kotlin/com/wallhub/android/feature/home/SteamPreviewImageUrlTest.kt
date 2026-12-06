package com.wallhub.android.feature.home

import org.junit.Assert.assertEquals
import org.junit.Test

class SteamPreviewImageUrlTest {
    @Test
    fun appendsSteamResizeQueryForGridThumbnail() {
        val url = "https://images.steamusercontent.com/ugc/1/ABC/"
        assertEquals(
            "$url?imw=128&imh=128&ima=fit&impolicy=Letterbox",
            steamPreviewImageUrl(url, targetPx = 96),
        )
    }

    @Test
    fun usesAmpersandWhenThePreviewUrlAlreadyHasAQuery() {
        val url = "https://images.steamusercontent.com/ugc/1/ABC/?foo=bar"
        assertEquals(
            "$url&imw=256&imh=256&ima=fit&impolicy=Letterbox",
            steamPreviewImageUrl(url, targetPx = 240),
        )
    }

    @Test
    fun keepsForeignHostsAndAlreadySizedUrlsUntouched() {
        assertEquals(
            "https://example.com/cover.gif",
            steamPreviewImageUrl("https://example.com/cover.gif", targetPx = 128),
        )
        val sized = "https://images.steamusercontent.com/ugc/1/ABC/?imw=128&imh=128"
        assertEquals(sized, steamPreviewImageUrl(sized, targetPx = 384))
    }
}
