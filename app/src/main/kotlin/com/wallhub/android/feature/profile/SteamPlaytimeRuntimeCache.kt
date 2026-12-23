package com.wallhub.android.feature.profile

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Holds the last successfully fetched Wallpaper Engine runtime hours for one Steam session identity.
 *
 * The profile page is recreated whenever the user switches top-level tabs, so a ViewModel-only cache
 * would render "--" until the next fetch finished. This holder lives with the process and is keyed by
 * account name plus authorization generation, so a value never leaks across accounts; sign-out clears
 * it and an account switch replaces it on the next successful fetch.
 */
@Singleton
class SteamPlaytimeRuntimeCache @Inject constructor() {
    private var cachedKey: String? = null
    private var cachedHours: Int? = null

    fun peek(key: String): Int? = cachedHours.takeIf { cachedKey == key }

    fun put(key: String, hours: Int) {
        cachedKey = key
        cachedHours = hours
    }

    fun clear() {
        cachedKey = null
        cachedHours = null
    }
}