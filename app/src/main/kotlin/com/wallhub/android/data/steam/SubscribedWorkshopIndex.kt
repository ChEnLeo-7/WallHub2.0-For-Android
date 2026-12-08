package com.wallhub.android.data.steam

import android.os.SystemClock
import android.util.Log
import com.wallhub.android.core.model.AccountWorkshopCollection
import com.wallhub.android.core.model.AccountWorkshopQuery
import com.wallhub.android.core.model.AccountWorkshopRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Account-scoped cache of the signed-in account's subscribed Workshop IDs.
 *
 * Public browse pages never report personal subscription state, so home callers merge this index over
 * loaded items to learn whether the account already subscribed an item. The cache is keyed by account
 * name, built lazily on first use and refreshed after [SUBSCRIBED_INDEX_TTL_MS]; mutations confirmed
 * through the app are folded in locally so the index stays consistent until the next rebuild.
 */
@Singleton
class SubscribedWorkshopIndex
    @Inject
    constructor(
        private val accountWorkshopRepository: AccountWorkshopRepository,
    ) {
        private val buildMutex = Mutex()
        private var builtForAccount: String? = null
        private var ids: Set<Long> = emptySet()
        private var builtAtElapsedMs = 0L
        private var lastFailureAtElapsedMs = 0L

        /**
         * Returns the account's subscribed IDs, building the cache on first use. A failed build keeps the
         * previous snapshot and backs off retries briefly so feed loads never stampede the collection
         * reader.
         */
        suspend fun subscribedIds(accountName: String): Set<Long> {
            if (isCached(accountName)) return ids
            return buildMutex.withLock {
                if (isCached(accountName)) return@withLock ids
                val collected = linkedSetOf<Long>()
                var page = 1
                try {
                    while (page <= MAX_SUBSCRIBED_INDEX_PAGES) {
                        val result =
                            accountWorkshopRepository.browseCollection(
                                AccountWorkshopQuery(
                                    collection = AccountWorkshopCollection.SUBSCRIPTIONS,
                                    page = page,
                                    pageSize = SUBSCRIBED_INDEX_PAGE_SIZE,
                                ),
                            )
                        result.items.forEach { collected += it.id }
                        if (!result.hasNextPage) break
                        page += 1
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    lastFailureAtElapsedMs = SystemClock.elapsedRealtime()
                    Log.w(TAG, "subscribed index build failed account=$accountName page=$page", error)
                    return@withLock ids
                }
                builtForAccount = accountName
                ids = collected
                builtAtElapsedMs = SystemClock.elapsedRealtime()
                if (page > MAX_SUBSCRIBED_INDEX_PAGES) {
                    Log.i(TAG, "subscribed index capped at $MAX_SUBSCRIBED_INDEX_PAGES pages for account=$accountName")
                }
                ids
            }
        }

        /** Keeps a locally confirmed mutation visible while the cached snapshot is still fresh. */
        suspend fun noteMutation(
            accountName: String,
            workshopId: Long,
            subscribed: Boolean,
        ) {
            buildMutex.withLock {
                if (builtForAccount != accountName) return@withLock
                ids = if (subscribed) ids + workshopId else ids - workshopId
            }
        }

        private fun isCached(accountName: String): Boolean {
            if (builtForAccount != accountName) return false
            val now = SystemClock.elapsedRealtime()
            if (now - builtAtElapsedMs < SUBSCRIBED_INDEX_TTL_MS) return true
            // Expired, but a recent build failure means the collection reader is unhealthy: serve the
            // stale snapshot instead of retrying on every feed load.
            return now - lastFailureAtElapsedMs < SUBSCRIBED_INDEX_FAILURE_BACKOFF_MS
        }

        private companion object {
            const val TAG = "WallHubSubscribedIndex"
            const val SUBSCRIBED_INDEX_PAGE_SIZE = 50
            const val MAX_SUBSCRIBED_INDEX_PAGES = 200
            const val SUBSCRIBED_INDEX_TTL_MS = 30 * 60 * 1000L
            const val SUBSCRIBED_INDEX_FAILURE_BACKOFF_MS = 5 * 60 * 1000L
        }
    }