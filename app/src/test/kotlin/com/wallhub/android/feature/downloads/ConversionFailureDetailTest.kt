package com.wallhub.android.feature.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversionFailureDetailTest {
    @Test
    fun `failure report detail is decoded for copy action`() {
        assertEquals(
            "IllegalStateException: decoder detail",
            "{\"version\":2,\"result\":\"failed\",\"reasonCode\":\"project_invalid\",\"detail\":\"IllegalStateException: decoder detail\"}"
                .decodeConversionFailureDetail(),
        )
    }

    @Test
    fun `legacy and malformed reports do not expose a copy action`() {
        assertNull("{\"version\":1,\"result\":\"failed\"}".decodeConversionFailureDetail())
        assertNull("not-json".decodeConversionFailureDetail())
        assertNull("{\"version\":2,\"result\":\"completed\",\"detail\":\"ignored\"}".decodeConversionFailureDetail())
    }
}
