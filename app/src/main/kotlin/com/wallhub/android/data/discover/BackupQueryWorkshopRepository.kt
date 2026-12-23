package com.wallhub.android.data.discover

import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.core.model.WorkshopPage
import com.wallhub.android.core.model.WorkshopRepository
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import com.wallhub.android.core.model.steamTagCriteria
import com.wallhub.android.data.downloads.readBytesBounded
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The browse-only seam the Discover page source falls back to when the CM query fails. */
interface DiscoverBackupQueryRepository {
    suspend fun browse(query: WorkshopBrowseQuery): WorkshopPage
}

/**
 * The official backup query channel: the same backend the Wallpaper Engine interface layer
 * falls back to when the CM query fails. Parameters are flattened exactly like the official
 * template (`requiredTags[0]=Wallpaper&requiredTags[1]=Everyone&...`), Application is force
 * excluded, and `relevance` is rewritten to `top_rated` the way the backend does.
 *
 * Known backend defects carried into the client: the creator `itemid` filter is ignored
 * (the caller's creator filter applies client-side via the shared page gate). The
 * trend_month window does not narrow results server-side (trend_year does), so trend
 * sorts ride the year window here and the official month window is restored client-side
 * by date filtering below.
 */
@Singleton
class BackupQueryWorkshopRepository
    @Inject
    constructor() : DiscoverBackupQueryRepository, WorkshopRepository {
        private val client =
            OkHttpClient
                .Builder()
                .connectTimeout(3, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .callTimeout(6, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()

        // The backup channel is a browse-only proxy; the product's detail and comment
        // reads stay on their primary transports.
        override suspend fun getDetail(workshopId: Long): com.wallhub.android.core.model.WorkshopDetail =
            throw IOException("Backup query channel has no detail read for item $workshopId")

        override suspend fun getComments(
            workshopId: Long,
            start: Int,
            count: Int,
            ownerId: String?,
        ): com.wallhub.android.core.model.WorkshopCommentPage =
            com.wallhub.android.core.model.WorkshopCommentPage(
                comments = emptyList(),
                start = start.coerceAtLeast(0),
                count = count.coerceIn(1, 50),
                nextStart = start.coerceAtLeast(0) + count.coerceIn(1, 50),
                total = 0,
                hasMore = false,
                ownerId = ownerId,
            )

        override suspend fun browse(query: WorkshopBrowseQuery): WorkshopPage =
            withContext(Dispatchers.IO) {
                val request =
                    Request
                        .Builder()
                        .url(backupUrl(query))
                        .header("Accept", "application/json")
                        .header("User-Agent", USER_AGENT)
                        .get()
                        .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("Backup query failed: HTTP ${response.code}")
                    val payload =
                        response.body.byteStream().use { input ->
                            input.readBytesBounded(MAX_RESPONSE_BYTES).toString(Charsets.UTF_8)
                        }
                    val parsed = parsePage(payload, query.page, query.pageSize)
                    // The backend only honours the year trend window (measured), so a month-level
                    // trend query rides it and the official window is restored here. Items without
                    // a usable date are kept rather than dropped, to avoid false kills; the exact
                    // semantics of the transport's date field (created vs updated) is unverified.
                    // T6/T7: the backend only honours the year trend window (measured), so
                    // month-level trend queries ride it and the official window is restored
                    // client-side. top_rated rides the measured month-relevance equivalence,
                    // so it gets the same 31-day client cutoff. Items without a usable date
                    // are kept rather than dropped; the transport's date field semantics
                    // (created vs updated) remain unverified.
                    val cutoffDays =
                        when {
                            query.sort == WorkshopSort.TRENDING && query.days in 1..31 -> query.days
                            query.sort == WorkshopSort.TOP_RATED -> 31
                            else -> null
                        }
                    val items =
                        cutoffDays
                            ?.let { days -> System.currentTimeMillis() - days * 24L * 3600L * 1000L }
                            ?.let { cutoffMillis -> parsed.items.filter { it.updatedAt == null || it.updatedAt >= cutoffMillis } }
                            ?: parsed.items
                    parsed.copy(items = items)
                }
            }

        internal fun backupUrl(query: WorkshopBrowseQuery): String {
            val page = query.page.coerceAtLeast(1)
            val limit = query.pageSize.coerceIn(1, MAX_BACKUP_PAGE_SIZE)
            val sort = query.sort.backupSortWord()
            val builder = StringBuilder(BACKUP_QUERY_URL)
            builder.append("?sort=").append(sort)
            val creatorId = query.creatorId?.trim()?.takeIf(String::isNotBlank)
            val text = query.searchText.trim()
            when {
                creatorId != null -> {
                    builder.append("&category=creator&itemid=").append(creatorId)
                }
                text.isNotBlank() && !text.startsWith("author:") -> {
                    builder.append("&category=keyword&text=").append(urlEncode(text))
                }
                else -> builder.append("&category=keyword")
            }
            // The official interface layer flattens the full criteria: requiredTags[i] carries
            // the query's required tags (Wallpaper + includetags + official tags + Everyone),
            // excludedTags[i] carries the curator exclusions with Application force-appended.
            val criteria = query.steamTagCriteria()
            val required = criteria.requiredTags.filter(String::isNotBlank)
            required.forEachIndexed { index, tag ->
                builder.append("&requiredTags[").append(index).append("]=").append(urlEncode(tag))
            }
            val excluded = linkedSetOf("Application")
            excluded += criteria.excludedTags.filter(String::isNotBlank)
            excluded.forEachIndexed { index, tag ->
                builder.append("&excludedTags[").append(index).append("]=").append(urlEncode(tag))
            }
            builder
                .append("&limit=").append(limit)
                .append("&page=").append(page)
            text.takeIf(String::isNotBlank)?.let { builder.append("&searchText=").append(urlEncode(it)) }
            return builder.toString()
        }

        internal fun parsePage(payload: String, page: Int, pageSize: Int): WorkshopPage {
            val root = JSONObject(payload)
            val scope = root.optJSONObject("response") ?: root
            val itemsArray = scope.optJSONArray("items")
            val totalPages = scope.optInt("totalpagecount").takeIf { it > 0 }
            val items =
                buildList {
                    if (itemsArray != null) {
                        repeat(itemsArray.length()) { index ->
                            itemsArray.optJSONObject(index)?.toSummaryOrNull()?.let(::add)
                        }
                    }
                }
            return WorkshopPage(
                items = items,
                page = page.coerceAtLeast(1),
                hasNextPage = totalPages != null && page < totalPages,
                totalPages = totalPages,
            )
        }

        private fun JSONObject.toSummaryOrNull(): WorkshopSummary? {
            val id = optLong("i").takeIf { it > 0L } ?: return null
            val tags =
                optJSONArray("tg")
                    ?.let { array ->
                        buildList {
                            repeat(array.length()) { index ->
                                array.optString(index).trim().takeIf(String::isNotBlank)?.let(::add)
                            }
                        }
                    }
                    .orEmpty()
            return WorkshopSummary(
                id = id,
                title = optString("t").trim(),
                author = "",
                creatorId = optString("c").trim().takeIf(String::isNotBlank),
                previewUrl = optString("p").trim().takeIf(String::isNotBlank),
                type = tags.toBackupWorkshopType(),
                tags = tags,
                updatedAt = optLong("u").takeIf { it > 0L },
                subscriptions = optLong("s").takeIf { it > 0L },
                votes = optLong("v").takeIf { it > 0L },
                isTitlePlaceholder = optString("t").isBlank(),
            )
        }

        private fun WorkshopSort.backupSortWord(): String =
            when (this) {
                // The backup backend ignores the trend_month window (measured) but honours
                // trend_year, so trend sorts ride the year window here.
                WorkshopSort.TRENDING -> "trend_year"
                WorkshopSort.MOST_RECENT -> "published_desc"
                WorkshopSort.MOST_VOTES -> "published_votes"
                WorkshopSort.TOP_RATED -> "top_rated"
                WorkshopSort.MOST_SUBSCRIBERS -> "top_rated"
                WorkshopSort.FRIENDS_FAVORITES,
                WorkshopSort.FRIENDS_CREATED,
                -> "top_rated"
            }
    }

private fun List<String>.toBackupWorkshopType(): WorkshopType =
    when {
        any { it.equals("Video", ignoreCase = true) } -> WorkshopType.VIDEO
        any { it.equals("Scene", ignoreCase = true) } -> WorkshopType.SCENE
        any { it.equals("Web", ignoreCase = true) || it.equals("Website", ignoreCase = true) } -> WorkshopType.WEB
        else -> WorkshopType.UNKNOWN
    }

private fun urlEncode(value: String): String =
    java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

private const val BACKUP_QUERY_URL = "https://www.wallpaperengineapi.com/api/backupquery/v1"
private const val USER_AGENT = "WallHub-Android/Discover"
private const val MAX_RESPONSE_BYTES = 512 * 1024
private const val MAX_BACKUP_PAGE_SIZE = 50