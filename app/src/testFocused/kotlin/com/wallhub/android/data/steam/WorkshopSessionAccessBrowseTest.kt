package com.wallhub.android.data.steam

import com.wallhub.android.core.model.WorkshopSort
import org.junit.Test
import kotlin.test.assertEquals

/**
 * Locks the session access each browse route demands. An author's own published items are a public
 * read (the creator id only names whose profile is open, never a credential), so the author route
 * must not wait for the signed-in account session; only the friends routes are account-scoped.
 */
class WorkshopSessionAccessBrowseTest {

    @Test
    fun `author browse is public and never waits for the signed-in session`() {
        assertEquals(
            WorkshopSessionAccess.PUBLIC,
            workshopSessionAccessForBrowse(WorkshopSort.MOST_RECENT, "76561198281576431"),
        )
    }

    @Test
    fun `friends routes stay account scoped`() {
        assertEquals(
            WorkshopSessionAccess.AUTHENTICATED_ACCOUNT,
            workshopSessionAccessForBrowse(WorkshopSort.FRIENDS_FAVORITES, null),
        )
        assertEquals(
            WorkshopSessionAccess.AUTHENTICATED_ACCOUNT,
            workshopSessionAccessForBrowse(WorkshopSort.FRIENDS_CREATED, null),
        )
    }

    @Test
    fun `plain browse stays public`() {
        assertEquals(
            WorkshopSessionAccess.PUBLIC,
            workshopSessionAccessForBrowse(WorkshopSort.TRENDING, null),
        )
    }
}