package com.wallhub.android.data.workshop

import android.content.Context
import com.wallhub.android.core.model.AppPreferences
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamPublicProfile
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Regression cover for the author-page persona disk cache. The poisoning bug this locks down:
 * a name-only entry (written by the feed/detail fallbacks when no avatar source answered) used to
 * short-circuit the whole chain, so the author page could not resolve an avatar for the entire 30-day
 * TTL even after a working source came back. A name-only entry is now a last-resort fallback, while a
 * complete entry still serves the header with zero network attempts.
 */
@RunWith(RobolectricTestRunner::class)
class AuthorPersonaCacheTest {

    @Test
    fun `name-only cache entry no longer locks out a resolvable avatar`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        seedPersonaCache(context, STEAM_ID, name = "OldName", avatarUrl = "")
        val repository =
            repository(
                context = context,
                unified = sdkProfile("FreshName", "https://avatars.example/fresh.jpg"),
            )

        val persona = repository.fetchAuthorPersona(STEAM_ID)

        assertEquals("FreshName", persona?.name)
        assertEquals("https://avatars.example/fresh.jpg", persona?.avatarUrl)
    }

    @Test
    fun `complete cache entry serves the header without any network attempt`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        seedPersonaCache(
            context,
            STEAM_ID,
            name = "CachedName",
            avatarUrl = "https://avatars.example/cached.jpg",
        )
        var sdkCalls = 0
        val repository =
            repository(
                context = context,
                unified =
                    proxy<SteamUnifiedWorkshopRepository> { method ->
                        if (method.name == "resolvePublicProfiles") {
                            sdkCalls += 1
                            emptyMap<Long, SteamPublicProfile>()
                        } else {
                            null
                        }
                    },
            )

        val persona = repository.fetchAuthorPersona(STEAM_ID)

        assertEquals("CachedName", persona?.name)
        assertEquals("https://avatars.example/cached.jpg", persona?.avatarUrl)
        assertEquals(0, sdkCalls)
    }

    @Test
    fun `name-only cache yields to a fresher community xml name`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        seedPersonaCache(context, STEAM_ID, name = "OldName", avatarUrl = "")
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody("""<?xml version="1.0"?><profile><steamID>XmlName</steamID></profile>"""),
        )
        server.start()
        try {
            val repository = repository(context, emptySdk(), anonymousReadClient = reroutingClient(server))

            val persona = repository.fetchAuthorPersona(STEAM_ID)

            assertEquals("XmlName", persona?.name)
            assertNull(persona?.avatarUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `cached name survives when every network source fails`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        seedPersonaCache(context, STEAM_ID, name = "OldName", avatarUrl = "")
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(503))
        server.start()
        try {
            val repository = repository(context, emptySdk(), anonymousReadClient = reroutingClient(server))

            val persona = repository.fetchAuthorPersona(STEAM_ID)

            // The header must still render the cached name instead of going blank.
            assertEquals("OldName", persona?.name)
            assertNull(persona?.avatarUrl)
        } finally {
            server.shutdown()
        }
    }

    private fun sdkProfile(
        name: String,
        avatarUrl: String,
    ): SteamUnifiedWorkshopRepository =
        proxy { method ->
            if (method.name == "resolvePublicProfiles") {
                mapOf(STEAM_ID to SteamPublicProfile(name, avatarUrl))
            } else {
                null
            }
        }

    private fun emptySdk(): SteamUnifiedWorkshopRepository =
        proxy { method -> if (method.name == "resolvePublicProfiles") emptyMap<Long, SteamPublicProfile>() else null }

    private fun repository(
        context: Context,
        unified: SteamUnifiedWorkshopRepository,
        anonymousReadClient: OkHttpClient = OkHttpClient(),
    ): CommunityWorkshopRepository =
        CommunityWorkshopRepository(
            settingsRepository =
                proxy<SettingsRepository> { method ->
                    if (method.name == "getPreferences") MutableStateFlow(AppPreferences()) else null
                },
            unifiedWorkshopRepository = unified,
            client = OkHttpClient(),
            anonymousReadClient = anonymousReadClient,
            webCookieSource = null,
            personaCacheContext = context,
        )

    /** Reroutes the repository's hard-coded steamcommunity.com URL to the local mock server. */
    private fun reroutingClient(server: MockWebServer): OkHttpClient =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val original = chain.request().url
                val query = original.encodedQuery?.let { "?$it" }.orEmpty()
                chain.proceed(chain.request().newBuilder().url(server.url(original.encodedPath + query)).build())
            }
            .build()

    private fun seedPersonaCache(
        context: Context,
        steamId: Long,
        name: String,
        avatarUrl: String,
    ) {
        val file = File(context.filesDir, "author-persona-cache.json")
        val root = if (file.exists()) JSONObject(file.readText()) else JSONObject()
        root.put(
            steamId.toString(),
            JSONObject()
                .put("name", name)
                .put("avatarUrl", avatarUrl)
                .put("cachedAt", System.currentTimeMillis()),
        )
        file.writeText(root.toString())
    }

    private inline fun <reified T> proxy(noinline answer: (java.lang.reflect.Method) -> Any? = { null }): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            answer(method)
        } as T

    private companion object {
        const val STEAM_ID = 76_561_198_000_001_234L
    }
}