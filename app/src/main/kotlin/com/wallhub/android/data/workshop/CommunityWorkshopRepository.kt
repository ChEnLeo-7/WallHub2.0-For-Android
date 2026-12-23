package com.wallhub.android.data.workshop

import android.content.Context
import android.net.Uri
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import com.wallhub.android.core.model.AuthorFavoritesResult
import com.wallhub.android.core.model.AuthorFavoritesParsedResult
import com.wallhub.android.core.model.AuthorPersona
import com.wallhub.android.core.model.AuthorFollowersOutcome
import com.wallhub.android.core.model.CmPublicDetailResult
import com.wallhub.android.core.model.FavoriteState
import com.wallhub.android.core.model.SettingsRepository
import com.wallhub.android.core.model.SteamUnifiedWorkshopRepository
import com.wallhub.android.core.model.SubscriptionState
import com.wallhub.android.core.model.SteamWorkshopDataSource
import com.wallhub.android.core.model.WorkshopAuthorPlaceholder
import com.wallhub.android.core.model.WorkshopBrowseQuery
import com.wallhub.android.data.steam.AuthorWorkshopPageReader
import com.wallhub.android.core.model.WALLPAPER_ENGINE_APP_ID
import com.wallhub.android.data.steam.AuthorAttributionViolationException
import com.wallhub.android.core.model.WorkshopComment
import com.wallhub.android.core.model.WorkshopCommentPage
import com.wallhub.android.core.model.WorkshopDetail
import com.wallhub.android.core.model.WorkshopPage
import com.wallhub.android.core.model.WorkshopRepository
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.core.model.steamSearchText
import com.wallhub.android.core.model.WorkshopFilterCatalog
import com.wallhub.android.core.model.WorkshopRating
import com.wallhub.android.core.model.WorkshopSummary
import com.wallhub.android.core.model.WorkshopType
import com.wallhub.android.core.model.matchesSteamWallpaper
import com.wallhub.android.core.model.workshopSearchIdOrNull
import com.wallhub.android.core.model.workshopAuthorSearchOrNull
import com.wallhub.android.data.downloads.readBytesBounded
import com.wallhub.android.data.steam.SteamWebCookieSource
import com.wallhub.android.data.steamaccess.SteamHttpClientFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CommunityWorkshopRepository internal constructor(
    private val settingsRepository: SettingsRepository,
    private val unifiedWorkshopRepository: SteamUnifiedWorkshopRepository,
    private val client: OkHttpClient,
    private val anonymousReadClient: OkHttpClient = client,
    detailCallTimeoutMs: Long = COMMUNITY_DETAIL_CALL_TIMEOUT_MS,
    private val webCookieSource: SteamWebCookieSource? = null,
    private val personaCacheContext: Context? = null,
    // Production stays pinned to the real Community host; the seam exists only so plain-JVM
    // regressions can exercise the author fallback against a local mock origin.
    private val communityBaseUrl: String = "https://steamcommunity.com",
) : WorkshopRepository {
    @Inject
    constructor(
        settingsRepository: SettingsRepository,
        unifiedWorkshopRepository: SteamUnifiedWorkshopRepository,
        clientFactory: SteamHttpClientFactory,
        webCookieSource: SteamWebCookieSource,
        @ApplicationContext personaCacheContext: Context,
    ) : this(
        settingsRepository = settingsRepository,
        unifiedWorkshopRepository = unifiedWorkshopRepository,
        client =
            clientFactory
                .newBuilder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(45, TimeUnit.SECONDS)
                .build(),
        anonymousReadClient =
            clientFactory
                .newAnonymousReadBuilder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(45, TimeUnit.SECONDS)
                .build(),
        webCookieSource = webCookieSource,
        personaCacheContext = personaCacheContext,
    )

        private val commentsClient =
            anonymousReadClient.newBuilder()
                .callTimeout(COMMUNITY_COMMENT_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build()
        private val communityDetailClient =
            anonymousReadClient.newBuilder()
                .callTimeout(detailCallTimeoutMs, TimeUnit.MILLISECONDS)
                .build()
        private val publicDetailClient =
            anonymousReadClient.newBuilder()
                .callTimeout(detailCallTimeoutMs, TimeUnit.MILLISECONDS)
                .build()
        private val steamProfiles =
            BoundedExpiringCache<SteamProfileCacheKey, SteamWebProfile>(
                maxEntries = MAX_STEAM_PROFILE_ENTRIES,
                positiveTtlMs = STEAM_PROFILE_POSITIVE_TTL_MS,
                negativeTtlMs = STEAM_PROFILE_NEGATIVE_TTL_MS,
            )
        private val steamProfileGeneration = AtomicLong()
        @Volatile private var activeSteamApiKey: String? = null
        private val detailSeeds = ConcurrentHashMap<DetailSeedKey, DetailSeed>()
        private val dataSourceEpoch = AtomicLong()
        @Volatile private var activeDataSource: SteamWorkshopDataSource? = null

        override suspend fun primeDetailSeed(detail: WorkshopDetail) {
            require(detail.summary.id > 0L) { "Invalid Workshop item ID" }
            val source = settingsRepository.preferences.first().steamWorkshopDataSource
            val epoch = selectDataSource(source)
            val existing = peekDetailSeed(detail.summary.id)
            rememberDetail(source, epoch, existing?.let { mergeFreshDetailWithSeed(it, detail) } ?: detail)
        }

        override fun peekDetailSeed(workshopId: Long): WorkshopDetail? {
            val source = activeDataSource ?: return null
            val key = DetailSeedKey(dataSourceEpoch.get(), source, workshopId)
            return detailSeeds[key]
                ?.takeIf { System.nanoTime() - it.storedAtNanos <= DETAIL_SEED_TTL_NANOS }
                ?.detail
        }

        override suspend fun invalidateDiscoverCache() {
            steamProfileGeneration.incrementAndGet()
            dataSourceEpoch.incrementAndGet()
            steamProfiles.clear()
            detailSeeds.clear()
        }

        private fun selectDataSource(source: SteamWorkshopDataSource): Long = synchronized(detailSeeds) {
            if (activeDataSource != source) {
                activeDataSource = source
                dataSourceEpoch.incrementAndGet()
                steamProfileGeneration.incrementAndGet()
                steamProfiles.clear()
                detailSeeds.clear()
            }
            dataSourceEpoch.get()
        }

        private fun selectSteamApiKey(steamApiKey: String) = synchronized(steamProfiles) {
            if (activeSteamApiKey != steamApiKey) {
                activeSteamApiKey = steamApiKey
                steamProfileGeneration.incrementAndGet()
                steamProfiles.clear()
            }
        }

        private fun rememberDetail(source: SteamWorkshopDataSource, epoch: Long, detail: WorkshopDetail) {
            if (activeDataSource != source || dataSourceEpoch.get() != epoch) return
            detailSeeds[DetailSeedKey(epoch, source, detail.summary.id)] = DetailSeed(detail, System.nanoTime())
            if (detailSeeds.size > MAX_DETAIL_SEEDS) {
                detailSeeds.entries.minByOrNull { it.value.storedAtNanos }?.let { detailSeeds.remove(it.key, it.value) }
            }
        }

        private fun rememberPage(source: SteamWorkshopDataSource, epoch: Long, page: WorkshopPage) {
            page.items.forEach { summary ->
                rememberDetail(
                    source,
                    epoch,
                    WorkshopDetail(
                        summary = summary,
                        fileSizeBytes = summary.fileSizeBytes,
                        updatedAt = summary.updatedAt,
                    ),
                )
            }
        }

        override suspend fun fetchAuthorFollowers(steamId: Long): AuthorFollowersOutcome =
            withContext(Dispatchers.IO) {
                // Same single page read as the persona: the follower number comes from the
                // author's workshop-files page, never from a second endpoint.
                val page = AuthorWorkshopPageReader.fetch(anonymousReadClient, steamId)
                when {
                    page.privateProfile -> AuthorFollowersOutcome(privateProfile = true)
                    page.followers != null -> AuthorFollowersOutcome(followers = page.followers)
                    page.rateLimited -> AuthorFollowersOutcome(rateLimited = true)
                    else -> AuthorFollowersOutcome()
                }
            }

        /** 作者收藏是公开匿名读：收藏过滤页在作者公开收藏时任何访客可读；带会话 cookie 反而
         *  失去已验证的 web 别名资格（设备证据 0.9.80：aliases=0 只在被投毒的原主机答案上竞争，
         *  最终连接超时），因此此处故意不带 cookie。 */
        override suspend fun fetchAuthorFavorites(steamId: Long): AuthorFavoritesResult {
            val parsed = fetchAuthorFavoritesParsed(steamId)
            if (parsed.needsLogin || parsed.failed || parsed.items.isEmpty()) return AuthorFavoritesResult(items = parsed.items, needsLogin = parsed.needsLogin, failed = parsed.failed)
            return AuthorFavoritesResult(items = enrichAuthorFavorites(parsed.items))
        }

        /** Card-only read: network plus parse, without the detail enrichment batches. */
        override suspend fun fetchAuthorFavoritesParsed(steamId: Long): AuthorFavoritesParsedResult =
            withContext(Dispatchers.IO) {
                runCatching {
                    val html =
                        get(
                            "$communityBaseUrl/profiles/$steamId/myworkshopfiles/?appid=431960&browsesort=myfavorites&browsefilter=myfavorites&p=1&numperpage=100",
                            anonymousReadClient,
                        )
                    // The applied-favorites filter marker proves the response is the favorites view.
                    // Without it Steam served the author's public items (private favorites) or a
                    // shell, and those rows must never be published as favorites.
                    if (!html.contains(FAVORITES_FILTER_APPLIED_MARKER)) {
                        return@runCatching AuthorFavoritesParsedResult(failed = true)
                    }
                    AuthorFavoritesParsedResult(items = parseAuthorFavorites(html, steamId))
                }.getOrElse { AuthorFavoritesParsedResult(failed = true) }
            }

        /** Detail enrichment merged by id; order of the incoming cards is preserved by the caller. */
        override suspend fun enrichAuthorFavorites(items: List<WorkshopSummary>): List<WorkshopSummary> =
            withContext(Dispatchers.IO) {
                val steamApiKey = settingsRepository.preferences.first().steamApiKey.trim()
                // The bounded public-detail client caps a dead api lane at its short call deadline:
                // the page-gating enrichment must not hold the loader for the main client's 45s.
                enrichFavorites(items, steamApiKey, publicDetailClient)
            }

        /** 头部玩家资料：先走带缓存的 Web API 玩家摘要，取不到名字再回退社区主页名。 */
        override suspend fun fetchAuthorPersona(steamId: Long): AuthorPersona? =
            withContext(Dispatchers.IO) {
                val cached = readCachedAuthorPersona(steamId)
                // Only an entry that already carries the avatar short-circuits the chain: a name-only
                // entry (written by the feed/detail fallbacks) stays a last-resort fallback instead of
                // locking the avatar out for the whole cache TTL.
                if (cached != null && !cached.avatarUrl.isNullOrBlank()) return@withContext cached
                // Unified author-page read: one myworkshopfiles request feeds name+avatar+followers.
                // Per product decision the three author-header fields come ONLY from this page; a
                // failed page read degrades to the disk cache (or renders unavailable), never to
                // other sources.
                val page = AuthorWorkshopPageReader.fetch(anonymousReadClient, steamId)
                val resolved = page.name?.takeIf(String::isNotBlank)?.let { AuthorPersona(it, page.avatarUrl) }
                runCatching {
                    // Logging must never break the read; unit-test JVMs lack the native Log binding.
                    Log.i(
                        LOG_TAG,
                        "author persona steamId=$steamId cacheHit=${cached != null} " +
                            "source=page resolved=${resolved != null} avatar=${resolved?.avatarUrl != null}",
                    )
                }
                if (resolved != null) cacheAuthorPersona(steamId, resolved)
                // Page read failed: keep serving the cached name so the header still renders.
                resolved ?: cached
            }

        /** 玩家资料落盘缓存：详情/行内富化已解析出的名字与头像在此复用，作者页零请求首显；长 TTL 覆盖重启与限流窗口。 */
        private fun readCachedAuthorPersona(steamId: Long): AuthorPersona? {
            val context = personaCacheContext ?: return null
            return runCatching {
                val file = File(context.filesDir, AUTHOR_PERSONA_CACHE_FILE)
                if (!file.exists()) return@runCatching null
                val entry = JSONObject(file.readText()).optJSONObject(steamId.toString()) ?: return@runCatching null
                val name = entry.optString("name")
                if (name.isBlank()) return@runCatching null
                if (System.currentTimeMillis() - entry.optLong("cachedAt") > AUTHOR_PERSONA_CACHE_TTL_MILLIS) {
                    return@runCatching null
                }
                AuthorPersona(name, entry.optString("avatarUrl").takeIf { it.isNotBlank() })
            }.getOrNull()
        }

        private fun cacheAuthorPersona(steamId: Long, persona: AuthorPersona) {
            val context = personaCacheContext ?: return
            if (steamId <= 0L || persona.name.isBlank()) return
            runCatching {
                val file = File(context.filesDir, AUTHOR_PERSONA_CACHE_FILE)
                val root = if (file.exists()) JSONObject(file.readText()) else JSONObject()
                val previous = root.optJSONObject(steamId.toString())
                val avatarUrl = persona.avatarUrl ?: previous?.optString("avatarUrl")?.takeIf { it.isNotBlank() }
                root.put(
                    steamId.toString(),
                    JSONObject().apply {
                        put("name", persona.name)
                        put("avatarUrl", avatarUrl.orEmpty())
                        put("cachedAt", System.currentTimeMillis())
                    },
                )
                file.writeText(root.toString())
            }
        }

        /** 收藏过滤页卡片不含统计：复用首页补全所用的批量详情通道填订阅/收藏/体积与规范封面。 */
        private fun enrichFavorites(
            items: List<WorkshopSummary>,
            steamApiKey: String,
            requestClient: OkHttpClient = client,
        ): List<WorkshopSummary> {
            if (items.isEmpty()) return items
            // The legacy detail endpoint is keyless: a blank key still gets the batches, with the
            // key header attached only when one is configured, so cards never stay stat-less for
            // the lack of a key.
            val details =
                items
                    .map { it.id }
                    .chunked(25)
                    .flatMap { batch ->
                        runCatching { getPublishedFileDetails(batch, steamApiKey, requestClient) }.getOrDefault(emptyList())
                    }
            if (details.isEmpty()) return items
            val byId = details.associateBy { it.summary.id }
            return items.map { item ->
                val summary = byId[item.id]?.summary ?: return@map item
                item.copy(
                    subscriptions = summary.subscriptions ?: item.subscriptions,
                    favorites = summary.favorites ?: item.favorites,
                    fileSizeBytes = summary.fileSizeBytes ?: item.fileSizeBytes,
                    previewUrl = summary.previewUrl ?: item.previewUrl,
                    updatedAt = summary.updatedAt ?: item.updatedAt,
                    type = if (summary.type != WorkshopType.UNKNOWN) summary.type else item.type,
                )
            }
        }

        private fun parseAuthorFavorites(
            html: String,
            steamId: Long,
            limit: Int = 100,
        ): List<WorkshopSummary> {
            // Card-scoped single pass: one scan of the id occurrences, then each card is resolved
            // inside its own window (up to the next id occurrence). This keeps document order and
            // de-duplication, never leaks a cover across card boundaries (a card without a preview
            // image yields no cover instead of the next card's), and stays faithful to the real
            // legacy markup (attribute order inside each matched pattern follows the corpus).
            val idRegex = Regex("data-publishedfileid=\"(\\d+)\"")
            // The title pattern keeps the id equality from the legacy contract: a row whose
            // item_link id disagrees with its data-publishedfileid yields no title (and is
            // skipped), exactly as the repeated-scan parser did.
            val titlePattern = Regex("filedetails/\\?id=(\\d+)\" class=\"item_link\"><div class=\"workshopItemTitle[^>]*>([^<]+)<").toPattern()
            val coverPattern = Regex("workshopItemPreviewImage[^>]*src=\"([^\"]+)\"").toPattern()
            val seen = HashSet<Long>()
            val occurrences = ArrayList<Pair<Long, Int>>()
            val cards = ArrayList<Pair<Long, Int>>()
            idRegex.findAll(html).forEach { match ->
                val id = match.groupValues[1].toLong()
                occurrences += id to match.range.first
                if (seen.add(id) && cards.size < limit) cards += id to match.range.first
            }
            val rows = ArrayList<WorkshopSummary>(cards.size)
            var occurrenceCursor = 0
            for (index in cards.indices) {
                val (id, start) = cards[index]
                while (occurrenceCursor < occurrences.size && occurrences[occurrenceCursor].second <= start) {
                    occurrenceCursor++
                }
                val end = occurrences.getOrNull(occurrenceCursor)?.second ?: html.length
                // Region-bounded matchers keep the scan inside the card window itself.
                val titleMatcher = titlePattern.matcher(html).region(start, end)
                // Duplicate or unrelated id occurrences (a stray marker outside a row) leave the
                // window title-less; fall back to the id-equal title elsewhere so such rows are
                // not lost, while a genuinely id-mismatched row still yields no title and is
                // skipped exactly as the legacy contract did.
                var foundStart = -1
                var foundTitle: String? = null
                var inWindowTitle = false
                while (titleMatcher.find()) {
                    if (titleMatcher.group(1) == id.toString()) {
                        inWindowTitle = true
                        foundStart = titleMatcher.start()
                        foundTitle = titleMatcher.group(2)
                        break
                    }
                }
                if (!inWindowTitle) {
                    val fallback = titlePattern.matcher(html)
                    while (fallback.find()) {
                        if (fallback.group(1) == id.toString()) {
                            foundStart = fallback.start()
                            foundTitle = fallback.group(2)
                            break
                        }
                    }
                }
                val title = foundTitle?.trim().orEmpty()
                if (title.isBlank()) continue
                val coverWindowEnd =
                    if (!inWindowTitle && foundTitle != null) {
                        occurrences.firstOrNull { it.second > foundStart }?.second ?: html.length
                    } else {
                        end
                    }
                val coverWindowStart =
                    if (!inWindowTitle && foundTitle != null) {
                        occurrences.lastOrNull { it.second < foundStart }?.second ?: start
                    } else {
                        start
                    }
                val coverMatcher = coverPattern.matcher(html).region(coverWindowStart, coverWindowEnd)
                val cover = if (coverMatcher.find()) coverMatcher.group(1) else null
                rows += WorkshopSummary(
                    id = id,
                    title = title,
                    previewUrl = cover,
                    author = "",
                    creatorId = steamId.toString(),
                )
            }
            return rows
        }

        /**
         * The author page cannot express partial genre/resolution narrowing. The home layer
         * states a full selection as the empty set, so empty and the literal full catalog both
         * mean "no narrowing" and pass; anything partial fails closed. The check runs on the
         * pre-normalization selection because normalization can drop unknown tags and mask a
         * narrowing as an empty selection.
         */
        private fun requireExpressibleContentSelection(query: WorkshopBrowseQuery) {
            val fullGenres = WorkshopFilterCatalog.genres.toSet()
            val fullResolutions = WorkshopFilterCatalog.resolutions.toSet()
            val genresNoNarrowing = query.genres.isEmpty() || query.genres == fullGenres
            val resolutionsNoNarrowing =
                query.resolutions.isEmpty() || query.resolutions == fullResolutions
            if (!genresNoNarrowing || !resolutionsNoNarrowing) {
                error("author workshop fallback does not support the requested content filters")
            }
        }

        /**
         * Community fallback for the author-attribution mismatch route: the author's own
         * myworkshopfiles page, parsed with the existing legacy row parser. Rows stay tied to the
         * owner page (the request URL carries the SteamID and the response must still carry the
         * ":: Workshop Items" title marker), item ids come only from the row's own
         * data-publishedfileid/item_link pair, and pagination follows the pagebtn marker. Content
         * filters other than paging are not expressible on this page and stay unapplied here.
         */
        private suspend fun browseAuthorFilesViaCommunity(
            normalizedQuery: WorkshopBrowseQuery,
            steamId: Long,
        ): WorkshopPage {
            // The violation carries the SteamID the SDK was asked about; it must be the same one
            // the query names, otherwise the route is not this author's mismatch at all.
            val queryCreatorId = normalizedQuery.creatorId?.toLongOrNull()
            if (queryCreatorId == null || queryCreatorId != steamId) {
                error("author workshop fallback target does not match the query creator")
            }
            // 作者页自身仅按创建时间排序（sortmethod=creationorder）；非最近发布排序在客户端
            // 用公开详情批次携带的票数/订阅数重排，数据来源同一作者页行，不冒充其他通道排序。
            val authorSort = normalizedQuery.sort
            // Content policy: the anonymous legacy markup carries no per-row content-rating
            // metadata, but the page's own filter form states its rating dimension as required
            // tags (the filter selects offer the rating tag names under requiredtags[]), so a
            // single rating selection is enforced server-side by passing that tag, and "allow
            // all" passes nothing. Any other selection cannot be expressed and fails closed
            // instead of silently bypassing the safety gate.
            val ratingParameter =
                when (normalizedQuery.ratings) {
                    setOf(WorkshopRating.ALL) -> null
                    setOf(WorkshopRating.EVERYONE) -> "Everyone"
                    setOf(WorkshopRating.QUESTIONABLE) -> "Questionable"
                    setOf(WorkshopRating.MATURE) -> "Mature"
                    // 创作者轻量准则ratings为空集：分级维度已由requiredTags中的Everyone表达，
                    // 空集视为无额外分级过滤，不再失败关闭。
                    emptySet<WorkshopRating>() -> null
                    else -> error("author workshop fallback cannot enforce the content rating selection")
                }
            // The author's page carries no other content-filter dimension: full genre/resolution
            // selections mean "no narrowing" and pass, any narrowing or explicit narrowing filter
            // fails closed instead of silently serving the unfiltered page. Days and language are
            // not content-omitting dimensions here (the SDK author read ignores both as well).
            // The home layer represents a full genre/resolution selection as the empty set (no
            // narrowing), so both the empty set and the literal full catalog mean "no narrowing"
            // and pass; any partial narrowing still fails closed.
            val fullGenres = WorkshopFilterCatalog.genres.toSet()
            val fullResolutions = WorkshopFilterCatalog.resolutions.toSet()
            val genresNoNarrowing =
                normalizedQuery.genres.isEmpty() || normalizedQuery.genres == fullGenres
            val resolutionsNoNarrowing =
                normalizedQuery.resolutions.isEmpty() || normalizedQuery.resolutions == fullResolutions
            val unsupportedFilter =
                normalizedQuery.steamSearchText().isNotBlank() ||
                    normalizedQuery.type != null ||
                    normalizedQuery.types.isNotEmpty() ||
                    normalizedQuery.excludedTags.isNotEmpty() ||
                    normalizedQuery.officialTags.isNotEmpty() ||
                    normalizedQuery.excludedOfficialTags.isNotEmpty() ||
                    normalizedQuery.requiredTagGroups.isNotEmpty() ||
                    !genresNoNarrowing ||
                    !resolutionsNoNarrowing ||
                    normalizedQuery.createdAfterEpochSeconds != null ||
                    normalizedQuery.createdBeforeEpochSeconds != null ||
                    normalizedQuery.mobileCompatibleOnly
            if (unsupportedFilter) {
                error("author workshop fallback does not support the requested content filters")
            }
            // 创作者轻量准则标签经页面自身的 requiredtags[] 过滤维度服务端表达，
            // 与官方焦点创作者查询的 includetags+Wallpaper+Everyone 语义一致。
            val requiredTags =
                (normalizedQuery.tags.map { "&requiredtags[]=${java.net.URLEncoder.encode(it, "UTF-8")}" } +
                    ratingParameter?.let { "&requiredtags[]=$it" }).orEmpty().joinToString("")
            // 作者回退通道显式携带页大小，与全量加载模式请求页大小对齐，避免 HTML 解析默认页
            // 与 SDK/社区主通道 50 条页大小不一致导致翻页计数错位。
            val numperPage = normalizedQuery.pageSize.coerceIn(1, MAX_PAGE_SIZE)
            val url =
                "$communityBaseUrl/profiles/$steamId/myworkshopfiles/?appid=$WALLPAPER_ENGINE_APP_ID&p=${normalizedQuery.page}&numperpage=$numperPage&sortmethod=creationorder$requiredTags"
            // The author's own workshop-files page is a public anonymous read: attaching the session
            // cookie would make the request credential-carrying, which the alias-upstream gate
            // deliberately refuses (device evidence 0.9.79: the credential-carrying author browse
            // lost alias eligibility and was raced on poisoned original-host answers only, ending in
            // a silently closed connection). Owner proof is unchanged: final-URL numeric path plus
            // the vanity profile's embedded steamid.
            // A single fresh-call retry on a lane IOException (device evidence 0.9.87: both
            // pre-response attempts died inside one shared Call deadline — a 4s connect timeout on
            // one alias plus a silent close on the other). A second Call gets a fresh deadline and
            // the bridge's failed-address feedback picks the remaining candidates.
            val (body, finalUrl) =
                try {
                    getWithFinalUrl(url, anonymousReadClient)
                } catch (error: IOException) {
                    getWithFinalUrl(url, anonymousReadClient)
                }
            // 作者页请求级诊断：路径与页标识布尔值，无凭据无标题明文。
            runCatching {
                Log.i(
                    LOG_TAG,
                    "author fetch path=${runCatching { java.net.URI(url).path }.getOrNull()} " +
                        "finalPath=${runCatching { java.net.URI(finalUrl).path }.getOrNull()} " +
                        "redirect=${finalUrl != url} " +
                        "bodyLen=${body.length} " +
                        "markerTitle=${body.contains(":: Workshop Items")} " +
                        "markerBrowse=${body.contains("workshopBrowseItems")} " +
                        "markerRow=${body.contains("data-publishedfileid=")}",
                )
            }
            // Owner proof: the retained anonymous workshop-files markup embeds no SteamID anywhere
            // (only the page title names the owner), so the numeric profile segment is proven by the
            // final response URL, plus the workshop-files title marker proving the response is that
            // page and not a redirect or error shell. A vanity redirect is proven by the public author
            // profile's embedded owner steamid (same-origin, credential-free, query-free fetch);
            // anything else fails closed.
            val overallStart = System.currentTimeMillis()
            val parseStart = System.currentTimeMillis()
            val parsedRows =
                parseAuthorFavorites(body, steamId, limit = Int.MAX_VALUE)
                    .map { it.copy(title = unescapeHtmlEntities(it.title)) }
            val parseMs = System.currentTimeMillis() - parseStart
            val pageMarker =
                body.contains(":: Workshop Items") ||
                    body.contains("workshopBrowseItems") ||
                    body.contains("data-publishedfileid=")
            // 数字档案根路径同源即证明作者身份：Steam 对无工坊内容/壳页作者把
            // myworkshopfiles 重定向到 /profiles/<id>，此时如实返回空页而非错误态。
            val numericRootVerified =
                runCatching { java.net.URI(finalUrl) }.getOrNull()?.let { finalUri ->
                    runCatching { java.net.URI(url) }.getOrNull()?.let { requestUri ->
                        sameOriginUri(finalUri, requestUri) &&
                            (finalUri.path == "/profiles/$steamId" || finalUri.path == "/profiles/$steamId/")
                    }
                } ?: false
            // 私密作者壳页识别：同源数字根路径+无工坊标识+既有私密标记，返回明确私密状态
            // 而非普通空页；标记口径与档案读取器一致（profile_private / private profile）。
            val privateAuthorShell =
                numericRootVerified &&
                    !pageMarker &&
                    (body.contains("profile_private", ignoreCase = true) ||
                        body.contains("private profile", ignoreCase = true))
            if (privateAuthorShell) {
                runCatching {
                    Log.i(LOG_TAG, "author private shell detected markers=false")
                }
            }
            // 结构化并发：详情补充批次与作者身份验证档案请求在同一 coroutineScope 内并发，
            // owner 校验失败或调用方取消时详情任务自动级联取消，不泄露请求；
            // owner 强校验仍先于任何结果发布。
            val ownerVerifiedResult =
                coroutineScope {
                    val detailDeferred =
                        async(Dispatchers.IO) {
                            val enrichStart = System.currentTimeMillis()
                            val enriched =
                                enrichFavorites(
                                    parsedRows,
                                    steamApiKey = "",
                                    requestClient = publicDetailClient,
                                )
                            enriched to (System.currentTimeMillis() - enrichStart)
                        }
                    val ownerProofStart = System.currentTimeMillis()
                    val profileHtml = vanityProfileHtml(finalUrl, url, anonymousReadClient)
                    val ownerProofMs = System.currentTimeMillis() - ownerProofStart
                    val numericPathVerified = authorFilesOwnerUrlVerified(finalUrl, url, steamId)
                    val vanityPath =
                        VANITY_WORKSHOP_PATH.matches(
                            runCatching { java.net.URI(finalUrl).path }.getOrNull().orEmpty(),
                        )
                    val ownerMatch = profileHtml != null && profileOwnerSteamId(profileHtml) == steamId
                    val ownerVerified =
                        (authorOwnerVerified(finalUrl, url, steamId, profileHtml) && pageMarker) || numericRootVerified
                    if (!ownerVerified) {
                        runCatching {
                            Log.w(
                                LOG_TAG,
                                "author owner check id=$steamId numericPath=$numericPathVerified " +
                                    "vanityPath=$vanityPath profileHtml=${profileHtml != null} " +
                                    "ownerMatch=$ownerMatch pageMarker=$pageMarker",
                            )
                        }
                        error("author workshop fallback unavailable: page owner unverified")
                    }
                    val (items, enrichDurationMs) = detailDeferred.await()
                    val overallMs = System.currentTimeMillis() - overallStart
                    runCatching {
                        Log.i(
                            LOG_TAG,
                            "author phases parseMs=$parseMs ownerProofMs=$ownerProofMs " +
                                "enrichDurationMs=$enrichDurationMs overallMs=$overallMs " +
                                "rows=${parsedRows.size} items=${items.size}",
                        )
                    }
                    items
                }
            val items = ownerVerifiedResult
            val hasNextPage =
                Regex("href=\"[^\"]*[?&]p=${normalizedQuery.page + 1}\"").containsMatchIn(body)
            val sortedItems =
                if (authorSort == WorkshopSort.MOST_RECENT) {
                    items
                } else {
                    items.sortedByDescending { it.votes ?: Long.MIN_VALUE }
                }
            return WorkshopPage(
                items = sortedItems,
                page = normalizedQuery.page,
                hasNextPage = hasNextPage,
                totalCount = null,
                totalPages = null,
                privateAuthor = privateAuthorShell,
            )
        }

        private fun unescapeHtmlEntities(text: String): String =
            text
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")

        override suspend fun browse(query: WorkshopBrowseQuery): WorkshopPage =
            withContext(Dispatchers.IO) {
                val normalizedQuery = query.normalized()
                val preferences = settingsRepository.preferences.first()
                val source = preferences.steamWorkshopDataSource
                val epoch = selectDataSource(source)
                if (
                    normalizedQuery.creatorId != null ||
                    normalizedQuery.sort == WorkshopSort.FRIENDS_FAVORITES ||
                    normalizedQuery.sort == WorkshopSort.FRIENDS_CREATED
                ) {
                    // Authoritative narrowing gate on the pre-normalization selection: the home
                    // layer states a full genre/resolution selection as the empty set, so empty
                    // and the literal full catalog mean "no narrowing"; any partial narrowing is
                    // not expressible on the author page and fails closed. The normalized check
                    // inside the fallback stays as defense.
                    if (normalizedQuery.creatorId != null) requireExpressibleContentSelection(query)
                    val sdkPage =
                        try {
                            unifiedWorkshopRepository.browsePublic(normalizedQuery)
                        } catch (violation: AuthorAttributionViolationException) {
                            // Author-attribution mismatch only: fall back to the author's own
                            // myworkshopfiles page (same SteamID, anonymous read). Login errors and
                            // friends/other listings never reach this branch.
                            if (normalizedQuery.creatorId == null) throw violation
                            browseAuthorFilesViaCommunity(normalizedQuery, violation.authorSteamId)
                        }
                    // SDK 创作者通道返回空页时不再重复同一查询，直接走作者社区页通道取真实作品。
                    if (sdkPage != null && sdkPage.items.isNotEmpty()) return@withContext sdkPage
                    if (sdkPage != null && normalizedQuery.creatorId != null) {
                        return@withContext browseAuthorFilesViaCommunity(normalizedQuery, normalizedQuery.creatorId.toLong())
                    }
                    if (sdkPage != null) return@withContext sdkPage
                    // Null means the CM lane could not serve this query at all (no session, RPC or
                    // operation unavailable — device evidence 0.9.79: the SDK build cannot serve
                    // author item reads at all). An author's public list does not need that lane:
                    // the author's own page answers the same read anonymously, so the same
                    // fallback serves it. Friends listings genuinely require the signed-in session
                    // and keep the login error.
                    if (normalizedQuery.creatorId == null) {
                        error("A signed-in Steam session is required for this Workshop query")
                    }
                    return@withContext browseAuthorFilesViaCommunity(
                        normalizedQuery,
                        normalizedQuery.creatorId.toLong(),
                    )
                }
                require(
                    preferences.steamWorkshopDataSource != SteamWorkshopDataSource.COMMUNITY_HTML ||
                        (normalizedQuery.createdAfterEpochSeconds == null &&
                            normalizedQuery.createdBeforeEpochSeconds == null),
                ) {
                    "Community HTML does not support created-date Workshop queries"
                }
                val steamApiKey = preferences.steamApiKey.trim()
                val page = when (source) {
                    SteamWorkshopDataSource.COMMUNITY_HTML -> browseViaCommunity(normalizedQuery)
                    SteamWorkshopDataSource.WEB_API -> {
                        val workshopId = normalizedQuery.searchText.workshopSearchIdOrNull()
                        require(steamApiKey.isNotEmpty()) {
                            "The Steam Web API data source requires an API key"
                        }
                        if (workshopId != null) {
                            val detail = getPublishedFileDetails(listOf(workshopId), steamApiKey).firstOrNull()
                                ?: error("Steam Web API did not return this Workshop item")
                            WorkshopPage(
                                items = listOf(enrichDetailAuthor(detail, steamApiKey).summary),
                                page = normalizedQuery.page,
                                hasNextPage = false,
                                totalCount = 1,
                                totalPages = 1,
                            )
                        } else {
                            enrichPageAuthors(
                                if (normalizedQuery.creatorId != null) {
                                    browseViaSteamApiAuthor(normalizedQuery, steamApiKey)
                                } else {
                                    browseViaSteamApi(normalizedQuery, steamApiKey)
                                },
                                steamApiKey,
                            )
                        }
                    }

                    SteamWorkshopDataSource.CM_WEBSOCKET ->
                        unifiedWorkshopRepository.browsePublic(normalizedQuery)
                            ?: error("Failed to establish a Steam CM WebSocket session")
                }
                rememberPage(source, epoch, page)
                page
            }

        override suspend fun getDetail(workshopId: Long): WorkshopDetail =
            withContext(Dispatchers.IO) {
                require(workshopId > 0L) { "Invalid Workshop item ID" }
                val startedAt = System.nanoTime()
                val preferences = settingsRepository.preferences.first()
                val source = preferences.steamWorkshopDataSource
                val epoch = selectDataSource(source)
                val seed = peekDetailSeed(workshopId)
                Log.d(LOG_TAG, "detail begin id=$workshopId source=$source seed=${seed != null}")
                if (seed != null) {
                    Log.d(LOG_TAG, "detail seed id=$workshopId ms=${elapsedMs(startedAt)}")
                }
                val steamApiKey = preferences.steamApiKey.trim()
                val freshDetail = when (source) {
                    SteamWorkshopDataSource.COMMUNITY_HTML ->
                        enrichDetailAuthor(getCommunityDetail(workshopId), steamApiKey)

                    SteamWorkshopDataSource.WEB_API -> {
                        val loaded =
                            getPublishedFileDetails(listOf(workshopId), steamApiKey).firstOrNull()
                                ?: error("Steam Web API did not return this Workshop item")
                        enrichDetailAuthor(loaded, steamApiKey)
                    }

                    SteamWorkshopDataSource.CM_WEBSOCKET ->
                        when (val outcome = unifiedWorkshopRepository.getPublicDetailResult(workshopId)) {
                            is CmPublicDetailResult.Available -> outcome.detail
                            CmPublicDetailResult.NotFound ->
                                error("Steam CM reports this Workshop item was not found or is not publicly accessible")
                            is CmPublicDetailResult.Unavailable ->
                                error("Steam CM is temporarily unavailable; retry this item")
                        }
                }
                val detail = seed?.let { mergeFreshDetailWithSeed(freshDetail, it) } ?: freshDetail
                rememberDetail(source, epoch, detail)
                Log.d(LOG_TAG, "detail fresh id=$workshopId ms=${elapsedMs(startedAt)}")
                detail
            }

        override suspend fun getComments(
            workshopId: Long,
            start: Int,
            count: Int,
            ownerId: String?,
        ): WorkshopCommentPage =
            withContext(Dispatchers.IO) {
                require(workshopId > 0L) { "Invalid Workshop item ID" }
                val safeStart = start.coerceAtLeast(0)
                val safeCount = count.coerceIn(1, MAX_COMMENT_PAGE_SIZE)
                val preferences = settingsRepository.preferences.first()
                val steamApiKey = preferences.steamApiKey.trim()
                val safeOwnerId =
                    ownerId.orEmpty().filter(Char::isDigit).takeIf(String::isNotBlank)
                        ?: resolveWorkshopOwnerId(workshopId, preferences.steamWorkshopDataSource, steamApiKey)
                when (preferences.steamWorkshopDataSource) {
                    SteamWorkshopDataSource.COMMUNITY_HTML ->
                        requestCommunityCommentsPage(
                            workshopId = workshopId,
                            start = safeStart,
                            count = safeCount,
                            ownerId = safeOwnerId,
                        )

                    SteamWorkshopDataSource.WEB_API ->
                        enrichCommentAuthors(
                            page =
                                requestPublicCommentsPage(
                                    workshopId = workshopId,
                                    start = safeStart,
                                    count = safeCount,
                                    ownerId = safeOwnerId,
                                ),
                            steamApiKey = steamApiKey,
                        )

                    SteamWorkshopDataSource.CM_WEBSOCKET ->
                        unifiedWorkshopRepository
                            .getAuthenticatedComments(
                                workshopId = workshopId,
                                start = safeStart,
                                count = safeCount,
                                ownerId = safeOwnerId,
                            )
                            ?: error("Steam CM comments require a Steam login")
                }
            }

        override suspend fun getDetails(workshopIds: List<Long>): List<WorkshopDetail> =
            withContext(Dispatchers.IO) {
                val ids = workshopIds.filter { it > 0L }.distinct()
                if (ids.isEmpty()) return@withContext emptyList()
                val preferences = settingsRepository.preferences.first()
                val source = preferences.steamWorkshopDataSource
                val epoch = selectDataSource(source)
                val steamApiKey = preferences.steamApiKey.trim()
                val details = when (source) {
                    SteamWorkshopDataSource.COMMUNITY_HTML -> ids.map { getCommunityDetail(it) }
                    SteamWorkshopDataSource.WEB_API -> getPublishedFileDetails(ids, steamApiKey).map { enrichDetailAuthor(it, steamApiKey) }
                    SteamWorkshopDataSource.CM_WEBSOCKET -> {
                        val batch = unifiedWorkshopRepository.getPublicDetailsResult(ids)
                        if (batch.missingCount > 0) {
                            Log.w(LOG_TAG, "Steam CM batch returned partial details missing=${batch.missingCount}")
                        }
                        batch.available
                    }
                }
                details.forEach { rememberDetail(source, epoch, it) }
                details
            }

        private suspend fun resolveWorkshopOwnerId(
            workshopId: Long,
            source: SteamWorkshopDataSource,
            steamApiKey: String,
        ): String {
            val creatorId =
                when (source) {
                    SteamWorkshopDataSource.CM_WEBSOCKET ->
                        unifiedWorkshopRepository
                            .getPublicDetail(workshopId)
                            ?.creatorId
                    SteamWorkshopDataSource.COMMUNITY_HTML -> getCommunityDetail(workshopId).creatorId
                    SteamWorkshopDataSource.WEB_API ->
                        getPublishedFileDetails(listOf(workshopId), steamApiKey).firstOrNull()?.creatorId
                }
            return creatorId?.filter(Char::isDigit)?.takeIf(String::isNotBlank)
                ?: error("Failed to determine the author of this Workshop item")
        }

        private suspend fun requestCommunityCommentsPage(
            workshopId: Long,
            start: Int,
            count: Int,
            ownerId: String,
        ): WorkshopCommentPage = coroutineScope {
            suspend fun request(routeOwnerId: String, url: String): WorkshopCommentPage =
                requestCommunityCommentsRoute(
                    url = url,
                    workshopId = workshopId,
                    start = start,
                    count = count,
                    ownerId = routeOwnerId,
                    creatorId = ownerId,
                ) ?: throw IOException("Steam Community returned no comment data")

            suspend fun attempt(block: suspend () -> WorkshopCommentPage): Result<WorkshopCommentPage> =
                try {
                    Result.success(block())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    Result.failure(error)
                }

            val primary = async {
                attempt {
                    request(ownerId, "$COMMUNITY_COMMENTS_HTML_URL/$ownerId/$workshopId/")
                }
            }
            delay(COMMUNITY_COMMENT_HEDGE_DELAY_MS)
            if (primary.isCompleted) {
                primary.await().getOrNull()?.let { return@coroutineScope it }
            }
            val backup = async {
                attempt {
                    request("", "$COMMUNITY_COMMENTS_HTML_URL/$workshopId/-1/")
                }
            }
            if (primary.isCompleted) return@coroutineScope backup.await().getOrThrow()

            val first = select<Pair<Boolean, Result<WorkshopCommentPage>>> {
                primary.onAwait { true to it }
                backup.onAwait { false to it }
            }
            first.second.getOrNull()?.let { page ->
                if (first.first) backup.cancel() else primary.cancel()
                return@coroutineScope page
            }
            if (first.first) backup.await().getOrThrow() else primary.await().getOrThrow()
        }

        private suspend fun requestCommunityCommentsRoute(
            url: String,
            workshopId: Long,
            start: Int,
            count: Int,
            ownerId: String,
            creatorId: String,
        ): WorkshopCommentPage? {
            val form =
                FormBody
                    .Builder()
                    .add("start", start.toString())
                    .add("count", count.toString())
                    .add("feature2", "-1")
                    .add("l", "schinese")
                    .add("userreview_offset", "-1")
                    .build()
            val request =
                Request
                    .Builder()
                    .url(url)
                    .post(form)
                    .header("Accept", "application/json,text/javascript,*/*;q=0.01")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.7")
                    .header("Origin", "https://steamcommunity.com")
                    .header("Referer", buildDetailUrl(workshopId))
                    .header("User-Agent", USER_AGENT)
                    .header("X-Requested-With", "XMLHttpRequest")
                    .build()
            val body =
                commentsClient.newCall(request).awaitBoundedBody(
                    failureMessage = "Steam Community comment request failed",
                    maxBytes = MAX_COMMUNITY_COMMENT_BYTES,
                )
            val payload = JSONObject(body)
            val html =
                sequenceOf("comments_html", "html", "comments")
                    .map(payload::optString)
                    .firstOrNull(String::isNotBlank)
                    .orEmpty()
            val comments = CommunityWorkshopParser.parseComments(html, count, creatorId)
            val success = payload.opt("success")
            val failed = isRefusal(success)
            val total =
                sequenceOf("total_count", "total", "comment_count")
                    .mapNotNull { key -> payload.opt(key)?.toString()?.toIntOrNull() }
                    .firstOrNull()
                    ?.coerceAtLeast(0)
            // What Steam actually answered is the only way to tell an empty thread from a refused one.
            Log.d(
                LOG_TAG,
                "comments route url=$url bytes=${body.length} success=$success " +
                    "total=${total ?: -1} html=${html.length} rows=${comments.size}" +
                    if (body.length <= 512) " body=${body.take(200)}" else "",
            )
            when (classifyCommentAnswer(comments.size, failed, total)) {
                // An empty thread and a refused thread both answer success=false. Only a positive total proves
                // Steam had rows we could not read, so zero stays an empty page instead of an error.
                CommentAnswer.EMPTY_THREAD ->
                    return WorkshopCommentPage(
                        comments = emptyList(),
                        start = start,
                        count = count,
                        nextStart = start,
                        total = 0,
                        hasMore = false,
                        ownerId = ownerId.ifBlank { null },
                    )

                CommentAnswer.REFUSED -> {
                    Log.w(LOG_TAG, "comments route refused url=$url success=$success total=${total ?: -1}")
                    // Steam's text is generic ("此个人资料是私密的。" even for a login-gated item), so it is
                    // carried for the log rather than shown. Retrying the same request cannot succeed.
                    throw WorkshopCommentsUnavailableException(
                        payload.optString("error").takeIf(String::isNotBlank),
                    )
                }

                CommentAnswer.CONTENT -> Unit
            }
            if (comments.isEmpty() && total != 0) {
                throw IOException("Steam Community comments schema returned no rows for total=${total ?: "unknown"}")
            }
            val nextStart = start + maxOf(comments.size, count)
            return WorkshopCommentPage(
                comments = comments,
                start = start,
                count = count,
                nextStart = nextStart,
                total = total,
                hasMore = if (total != null) nextStart < total else comments.size >= count,
                ownerId = ownerId.ifBlank { null },
            )
        }

        private fun requestPublicCommentsPage(
            workshopId: Long,
            start: Int,
            count: Int,
            ownerId: String,
        ): WorkshopCommentPage {
            val input =
                JSONObject()
                    .put("steamid", ownerId)
                    .put("comment_thread_type", PUBLISHED_FILE_PUBLIC_COMMENT_THREAD)
                    .put("gidfeature", workshopId.toString())
                    .put("start", start)
                    .put("count", count)
            val request =
                Request
                    .Builder()
                    .url(COMMUNITY_COMMENTS_API_URL)
                    .header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT)
                    .post(FormBody.Builder().add("input_json", input.toString()).build())
                    .build()
            val payload =
                commentsClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Steam public comment request failed: HTTP ${response.code}")
                    }
                    val result = response.header("X-EResult")?.toIntOrNull()
                    val body = response.body.string()
                    if (result != null && result != RESULT_OK) {
                        throw IOException("Steam public comment request failed: EResult $result")
                    }
                    JSONObject(body).optJSONObject("response") ?: JSONObject()
                }
            return parsePublicCommentsPage(payload, start, count, ownerId)
        }

        private fun enrichPageAuthors(
            page: WorkshopPage,
            steamApiKey: String,
        ): WorkshopPage {
            val profiles =
                loadSteamProfiles(
                    steamIds = page.items.mapNotNull(WorkshopSummary::creatorId).toSet(),
                    steamApiKey = steamApiKey,
                )
            var communityLookups = 0
            return page.copy(
                items =
                    page.items.map { item ->
                        val profile = item.creatorId?.let(profiles::get)
                        if (profile != null) {
                            return@map item.copy(
                                author = profile.displayName,
                                authorAvatarUrl = profile.avatarUrl,
                                authorPlaceholder = WorkshopAuthorPlaceholder.NONE,
                            )
                        }
                        if (item.authorPlaceholder == WorkshopAuthorPlaceholder.NONE ||
                            communityLookups >= MAX_COMMUNITY_AUTHOR_LOOKUPS
                        ) {
                            return@map item
                        }
                        communityLookups += 1
                        val name = item.creatorId?.toLongOrNull()?.let(::loadCommunityAuthorName)
                        if (name.isNullOrBlank()) {
                            item
                        } else {
                            val authorId = item.creatorId?.toLongOrNull() ?: 0L
                            cacheAuthorPersona(authorId, AuthorPersona(name, null))
                            item.copy(author = name, authorPlaceholder = WorkshopAuthorPlaceholder.NONE)
                        }
                    },
            )
        }

        private fun enrichDetailAuthor(
            detail: WorkshopDetail,
            steamApiKey: String,
        ): WorkshopDetail {
            if (detail.summary.authorPlaceholder == WorkshopAuthorPlaceholder.NONE) return detail
            val creatorId = detail.creatorId ?: detail.summary.creatorId ?: return detail
            val profile = loadSteamProfiles(setOf(creatorId), steamApiKey)[creatorId]
            // The item page of a restricted Workshop entry answers with a login wall, so the creators block
            // never arrives. The author's own profile XML still answers anonymously and needs no API key, so
            // the name comes from the same source the item came from.
            val name = profile?.displayName ?: loadCommunityAuthorName(creatorId.toLongOrNull() ?: 0L)
            if (name.isNullOrBlank()) return detail
            cacheAuthorPersona(creatorId.toLongOrNull() ?: 0L, AuthorPersona(name, profile?.avatarUrl))
            return detail.copy(
                summary =
                    detail.summary.copy(
                        author = name,
                        authorAvatarUrl = profile?.avatarUrl ?: detail.summary.authorAvatarUrl,
                        authorPlaceholder = WorkshopAuthorPlaceholder.NONE,
                    ),
            )
        }

        /** Reads the persona name from the public profile XML, which answers without a session or key. */
        private fun loadCommunityAuthorName(creatorId: Long): String? {
            if (creatorId <= 0L) return null
            val request =
                Request
                    .Builder()
                    .url("$COMMUNITY_PROFILE_URL/$creatorId/?xml=1")
                    .header("User-Agent", USER_AGENT)
                    .build()
            return runCatching {
                communityDetailClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body =
                        response.body.byteStream().use { input ->
                            input.readBytesBounded(MAX_COMMUNITY_PROFILE_BYTES).toString(Charsets.UTF_8)
                        }
                    val raw = COMMUNITY_PROFILE_NAME.find(body)?.groupValues?.get(1) ?: return@use null
                    raw
                        .trim()
                        .removePrefix("<![CDATA[")
                        .removeSuffix("]]>")
                        .trim()
                        .takeIf(String::isNotEmpty)
                }
            }.getOrNull()
        }

        private fun enrichCommentAuthors(
            page: WorkshopCommentPage,
            steamApiKey: String,
        ): WorkshopCommentPage {
            val profiles =
                loadSteamProfiles(
                    steamIds = page.comments.mapNotNull(WorkshopComment::authorId).toSet(),
                    steamApiKey = steamApiKey,
                )
            if (profiles.isEmpty()) return page
            return page.copy(
                comments =
                    page.comments.map { comment ->
                        val profile = comment.authorId?.let(profiles::get) ?: return@map comment
                        comment.copy(
                            author = profile.displayName,
                            avatarUrl = profile.avatarUrl,
                            isAuthorPlaceholder = false,
                        )
                    },
            )
        }

        private fun loadSteamProfiles(
            steamIds: Set<String>,
            steamApiKey: String,
        ): Map<String, SteamWebProfile> {
            val validIds =
                steamIds
                    .mapNotNull { value ->
                        value.filter(Char::isDigit).takeIf(String::isNotBlank)
                    }.toSet()
            if (validIds.isEmpty() || steamApiKey.isBlank()) return emptyMap()
            selectSteamApiKey(steamApiKey)
            val generation = steamProfileGeneration.get()
            val keys = validIds.associateWith { steamId -> SteamProfileCacheKey(generation, steamId) }
            val cachedProfiles = mutableMapOf<String, SteamWebProfile>()
            val missing =
                validIds.filter { steamId ->
                    when (val cached = steamProfiles.get(keys.getValue(steamId))) {
                        is CacheLookup.Present -> {
                            cachedProfiles[steamId] = cached.value
                            false
                        }
                        CacheLookup.Negative -> false
                        CacheLookup.Missing -> true
                    }
                }
            missing.chunked(MAX_STEAM_PROFILE_BATCH_SIZE).forEach { batch ->
                val url =
                    Uri
                        .Builder()
                        .scheme("https")
                        .authority("api.steampowered.com")
                        .appendPath("ISteamUser")
                        .appendPath("GetPlayerSummaries")
                        .appendPath("v2")
                        .appendQueryParameter("key", steamApiKey)
                        .appendQueryParameter("steamids", batch.joinToString(","))
                        .build()
                        .toString()
                val request =
                    Request
                        .Builder()
                        .url(url)
                        .header("Accept", "application/json")
                        .header("User-Agent", USER_AGENT)
                        .build()
                runCatching {
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@use
                        val players =
                            JSONObject(response.body.string())
                                .optJSONObject("response")
                                ?.optJSONArray("players")
                                ?: JSONArray()
                        val loaded = mutableMapOf<String, SteamWebProfile>()
                        for (index in 0 until players.length()) {
                            val player = players.optJSONObject(index) ?: continue
                            val steamId = player.optString("steamid").takeIf(String::isNotBlank) ?: continue
                            val displayName = player.optString("personaname").trim()
                            if (displayName.isBlank()) continue
                            loaded[steamId] =
                                SteamWebProfile(
                                    displayName = displayName,
                                    avatarUrl = player.optString("avatarfull").takeIf(String::isNotBlank),
                                )
                        }
                        if (generation == steamProfileGeneration.get()) {
                            batch.forEach { steamId ->
                                val profile = loaded[steamId]
                                steamProfiles.put(SteamProfileCacheKey(generation, steamId), profile)
                                profile?.let { cachedProfiles[steamId] = it }
                            }
                        }
                    }
                }
            }
            return cachedProfiles
        }

        private fun browseViaCommunity(normalizedQuery: WorkshopBrowseQuery): WorkshopPage {
            // Public listings stay credential-free unless the query opts into mature content, which
            // Steam serves only behind the signed-in web session. A session cookie also disqualifies
            // the read from the authority-separated anti-blocking route - the only egress that works
            // on networks that poison the community origin - so attaching it to an ordinary listing
            // silently removes the working route and races the read on polluted addresses only
            // (device evidence 0.9.80). Null keeps every ordinary read anonymous.
            val webCookie =
                communityBrowseSessionCookie(webCookieSource?.currentSteamLoginSecure(), normalizedQuery.allowNsfw)
            return parseCommunityHtmlBrowse(
                get(buildBrowseUrl(normalizedQuery), anonymousReadClient, webCookie),
                normalizedQuery,
            )
        }

        private fun browseViaSteamApi(
            normalizedQuery: WorkshopBrowseQuery,
            steamApiKey: String,
        ): WorkshopPage {
            val body = getSteamApi(buildSteamApiBrowseUrl(normalizedQuery, steamApiKey), steamApiKey)
            val details = CommunityWorkshopParser.parseDetails(body)
            val items =
                details
                    .filter { item -> normalizedQuery.matchesSteamWallpaper(item.summary) }
                    .take(normalizedQuery.pageSize)
            val total =
                JSONObject(body)
                    .optJSONObject("response")
                    ?.opt("total")
                    ?.toString()
                    ?.toLongOrNull()
                    ?.coerceAtMost(Int.MAX_VALUE.toLong())
                    ?.toInt()
            val totalPages = total?.toMaximumPage(normalizedQuery.pageSize)
            val page = WorkshopPage(
                items = items.map(WorkshopDetail::summary),
                page = normalizedQuery.page,
                hasNextPage =
                    details.size >= normalizedQuery.pageSize &&
                        (totalPages == null || normalizedQuery.page < totalPages),
                totalCount = total,
                totalPages = totalPages,
            )
            return page
        }

        private fun browseViaSteamApiAuthor(
            normalizedQuery: WorkshopBrowseQuery,
            steamApiKey: String,
        ): WorkshopPage {
            val body = getSteamApi(buildSteamApiAuthorBrowseUrl(normalizedQuery, steamApiKey), steamApiKey)
            val details = CommunityWorkshopParser.parseDetails(body)
            val response = JSONObject(body).optJSONObject("response")
            val total = response?.optInt("total", 0)?.takeIf { it > 0 }
            return WorkshopPage(
                items = details.filter { normalizedQuery.matchesSteamWallpaper(it.summary) }.take(normalizedQuery.pageSize).map(WorkshopDetail::summary),
                page = normalizedQuery.page,
                hasNextPage = details.size >= normalizedQuery.pageSize,
                totalCount = total,
                totalPages = total?.toMaximumPage(normalizedQuery.pageSize),
            )
        }

        private fun Int.toMaximumPage(pageSize: Int): Int {
            val safePageSize = pageSize.coerceAtLeast(1).toLong()
            return ((coerceAtLeast(0).toLong() + safePageSize - 1L) / safePageSize)
                .coerceIn(1L, MAX_DIRECT_BROWSE_PAGE.toLong())
                .toInt()
        }

        private fun getPublishedFileDetails(
            ids: List<Long>,
            steamApiKey: String = "",
            requestClient: OkHttpClient = client,
        ): List<WorkshopDetail> {
            val form =
                FormBody
                    .Builder()
                    .add("itemcount", ids.size.toString())
                    .add("includetags", "true")
                    .add("short_description", "true")
                    .apply {
                        ids.forEachIndexed { index, id -> add("publishedfileids[$index]", id.toString()) }
                    }.build()
            val request =
                Request
                    .Builder()
                    .url(PUBLISHED_FILE_DETAILS_URL)
                    .post(form)
                    .header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT)
                    .apply {
                        steamApiKey.takeIf(String::isNotBlank)?.let { header("x-webapi-key", it) }
                    }.build()
            val body =
                requestClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Steam public details request failed: HTTP ${response.code}")
                    }
                    response.body.byteStream().use { input ->
                        input.readBytesBounded(MAX_PUBLIC_DETAILS_BYTES).toString(Charsets.UTF_8)
                    }
                }
            return CommunityWorkshopParser.parseDetails(body)
        }

        private suspend fun getCommunityDetail(workshopId: Long): WorkshopDetail =
            loadCommunityDetailBranches(
                loadHtml = {
                    timedDetailBranch(workshopId, "html") { requestCommunityHtmlDetail(workshopId) }
                },
                loadJson = {
                    timedDetailBranch(workshopId, "json") { requestPublicJsonDetail(workshopId) }
                },
            )

        private suspend fun requestCommunityHtmlDetail(workshopId: Long): WorkshopDetail {
            val request =
                Request
                    .Builder()
                    .url(buildDetailUrl(workshopId))
                    .header("Accept", "text/html,application/xhtml+xml")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.7")
                    .header("User-Agent", USER_AGENT)
                    .build()
            val body = communityDetailClient.newCall(request).awaitBoundedBody(
                failureMessage = "Steam Community detail request failed",
                maxBytes = MAX_COMMUNITY_HTML_BYTES,
            )
            return parseCommunityHtmlDetail(body, workshopId)
        }

        private suspend fun requestPublicJsonDetail(workshopId: Long): WorkshopDetail {
            val form =
                FormBody
                    .Builder()
                    .add("itemcount", "1")
                    .add("includetags", "true")
                    .add("short_description", "true")
                    .add("publishedfileids[0]", workshopId.toString())
                    .build()
            val request =
                Request
                    .Builder()
                    .url(PUBLISHED_FILE_DETAILS_URL)
                    .post(form)
                    .header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT)
                    .build()
            val body = publicDetailClient.newCall(request).awaitBoundedBody(
                failureMessage = "Steam public details request failed",
                maxBytes = MAX_PUBLIC_DETAILS_BYTES,
            )
            return CommunityWorkshopParser.parseDetails(body).firstOrNull()
                ?: throw IOException("Steam public details returned no usable detail")
        }

        private suspend inline fun <T> timedDetailBranch(
            workshopId: Long,
            branch: String,
            crossinline request: suspend () -> T,
        ): Result<T> {
            val startedAt = System.nanoTime()
            return try {
                request().also {
                    Log.d(LOG_TAG, "detail $branch id=$workshopId ms=${elapsedMs(startedAt)} outcome=success")
                }.let(Result.Companion::success)
            } catch (error: CancellationException) {
                Log.d(LOG_TAG, "detail $branch id=$workshopId ms=${elapsedMs(startedAt)} outcome=cancelled")
                throw error
            } catch (error: Throwable) {
                Log.w(
                    LOG_TAG,
                    "detail $branch id=$workshopId ms=${elapsedMs(startedAt)} " +
                        "outcome=failure error=${error.javaClass.simpleName}: ${error.message?.take(200)}",
                )
                Result.failure(error)
            }
        }

        private fun get(
            url: String,
            requestClient: OkHttpClient = client,
            webCookie: String? = null,
        ): String = getWithFinalUrl(url, requestClient, webCookie).first

        /** Same anonymous read as [get], but also reports the final response URL after redirects. */
        private fun getWithFinalUrl(
            url: String,
            requestClient: OkHttpClient = client,
            webCookie: String? = null,
        ): Pair<String, String> {
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("Accept", "text/html,application/xhtml+xml")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.7")
                    .header("User-Agent", USER_AGENT)
                    .also { builder ->
                        webCookie?.let { builder.header("Cookie", "steamLoginSecure=$it") }
                    }
                    .build()
            return requestClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Steam Workshop browse request failed: HTTP ${response.code}")
                }
                val finalUrl = response.request.url.toString()
                val body =
                    response.body.byteStream().use { input ->
                        input.readBytesBounded(MAX_COMMUNITY_HTML_BYTES).toString(Charsets.UTF_8)
                    }
                body to finalUrl
            }
        }

        private fun getSteamApi(
            url: String,
            steamApiKey: String,
        ): String {
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", USER_AGENT)
                    .header("x-webapi-key", steamApiKey)
                    .build()
            return client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Steam Web API query failed: HTTP ${response.code}")
                }
                response.body.string()
            }
        }
    }

private suspend fun Call.awaitBoundedBody(
    failureMessage: String,
    maxBytes: Int,
): String =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(
                    call: Call,
                    error: IOException,
                ) {
                    if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                }

                override fun onResponse(
                    call: Call,
                    response: Response,
                ) {
                    try {
                        response.use {
                            if (!it.isSuccessful) {
                                throw IOException("$failureMessage: HTTP ${it.code}")
                            }
                            val body =
                                it.body.byteStream().use { input ->
                                    input.readBytesBounded(maxBytes).toString(Charsets.UTF_8)
                                }
                            if (continuation.isActive) {
                                continuation.resumeWith(Result.success(body))
                            }
                        }
                    } catch (error: Throwable) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                    }
                }
            },
        )
    }

internal fun mergeFreshDetailWithSeed(
    fresh: WorkshopDetail,
    seed: WorkshopDetail,
): WorkshopDetail {
    require(fresh.summary.id == seed.summary.id) { "Workshop detail IDs do not match" }
    val freshSummary = fresh.summary
    val seedSummary = seed.summary
    val freshIdentity = fresh.contentIdentity
    val seedIdentity = seed.contentIdentity
    return fresh.copy(
        summary =
            freshSummary.copy(
                title = freshSummary.title.ifBlank { seedSummary.title },
                author = freshSummary.author.ifBlank { seedSummary.author },
                creatorId = freshSummary.creatorId ?: seedSummary.creatorId,
                authorAvatarUrl = freshSummary.authorAvatarUrl ?: seedSummary.authorAvatarUrl,
                previewUrl = freshSummary.previewUrl ?: seedSummary.previewUrl,
                type =
                    if (freshSummary.type != com.wallhub.android.core.model.WorkshopType.UNKNOWN) {
                        freshSummary.type
                    } else {
                        seedSummary.type
                    },
                tags = freshSummary.tags.ifEmpty { seedSummary.tags },
                subscriptions = freshSummary.subscriptions ?: seedSummary.subscriptions,
                favorites = freshSummary.favorites ?: seedSummary.favorites,
                views = freshSummary.views ?: seedSummary.views,
                fileSizeBytes = freshSummary.fileSizeBytes ?: seedSummary.fileSizeBytes,
                updatedAt = freshSummary.updatedAt ?: seedSummary.updatedAt,
                subscriptionState =
                    freshSummary.subscriptionState.takeUnless { it == SubscriptionState.UNKNOWN }
                        ?: seedSummary.subscriptionState,
                favoriteState =
                    freshSummary.favoriteState.takeUnless { it == FavoriteState.UNKNOWN }
                        ?: seedSummary.favoriteState,
                isTitlePlaceholder =
                    if (freshSummary.title.isNotBlank()) {
                        freshSummary.isTitlePlaceholder
                    } else {
                        seedSummary.isTitlePlaceholder
                    },
                authorPlaceholder =
                    if (freshSummary.author.isNotBlank()) {
                        freshSummary.authorPlaceholder
                    } else {
                        seedSummary.authorPlaceholder
                    },
            ),
        description = fresh.description.ifBlank { seed.description },
        fileSizeBytes = fresh.fileSizeBytes ?: seed.fileSizeBytes,
        previewMediaUrl = fresh.previewMediaUrl ?: seed.previewMediaUrl,
        canPlay = fresh.canPlay || seed.canPlay,
        createdAt = fresh.createdAt ?: seed.createdAt,
        updatedAt = fresh.updatedAt ?: seed.updatedAt,
        subscriptions = fresh.subscriptions ?: seed.subscriptions,
        creatorId = fresh.creatorId ?: seed.creatorId,
        contentIdentity =
            freshIdentity.copy(
                consumerAppId = freshIdentity.consumerAppId ?: seedIdentity.consumerAppId,
                depotId = freshIdentity.depotId ?: seedIdentity.depotId,
                manifestId = freshIdentity.manifestId ?: seedIdentity.manifestId,
                fileName = freshIdentity.fileName ?: seedIdentity.fileName,
                directUrl = freshIdentity.directUrl ?: seedIdentity.directUrl,
            ),
    )
}

internal fun mergeCommunityDetail(html: WorkshopDetail, json: WorkshopDetail): WorkshopDetail {
    require(html.summary.id == json.summary.id) { "Workshop detail IDs do not match" }
    val fileSize = json.fileSizeBytes ?: json.summary.fileSizeBytes ?: html.fileSizeBytes ?: html.summary.fileSizeBytes
    val preview = json.previewMediaUrl ?: json.summary.previewUrl ?: html.previewMediaUrl ?: html.summary.previewUrl
    val htmlSummary = html.summary
    val jsonSummary = json.summary
    return json.copy(
        summary = jsonSummary.copy(
            title = htmlSummary.title.ifBlank { jsonSummary.title },
            author = htmlSummary.author.ifBlank { jsonSummary.author },
            creatorId = htmlSummary.creatorId ?: jsonSummary.creatorId,
            authorAvatarUrl = htmlSummary.authorAvatarUrl ?: jsonSummary.authorAvatarUrl,
            previewUrl = preview,
            type = if (htmlSummary.type != com.wallhub.android.core.model.WorkshopType.UNKNOWN) htmlSummary.type else jsonSummary.type,
            tags = htmlSummary.tags.ifEmpty { jsonSummary.tags },
            fileSizeBytes = fileSize,
            isTitlePlaceholder = htmlSummary.title.isBlank() && jsonSummary.isTitlePlaceholder,
            authorPlaceholder = if (htmlSummary.author.isNotBlank()) htmlSummary.authorPlaceholder else jsonSummary.authorPlaceholder,
        ),
        description = html.description.ifBlank { json.description },
        fileSizeBytes = fileSize,
        previewMediaUrl = preview,
        creatorId = html.creatorId ?: json.creatorId,
    )
}

private fun elapsedMs(startedAtNanos: Long): Long =
    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos)

private data class DetailSeedKey(
    val epoch: Long,
    val source: SteamWorkshopDataSource,
    val workshopId: Long,
)

private data class DetailSeed(
    val detail: WorkshopDetail,
    val storedAtNanos: Long,
)

private data class SteamProfileCacheKey(
    val generation: Long,
    val steamId: String,
)

private const val MAX_PUBLIC_DETAILS_BYTES = 1024 * 1024
private const val MAX_COMMUNITY_COMMENT_BYTES = 2 * 1024 * 1024
private const val COMMUNITY_COMMENT_HEDGE_DELAY_MS = 400L
private const val COMMUNITY_COMMENT_CALL_TIMEOUT_MS = 6_000L
private const val COMMUNITY_DETAIL_CALL_TIMEOUT_MS = 6_000L

private const val AUTHOR_PERSONA_CACHE_FILE = "author-persona-cache.json"

private const val AUTHOR_PERSONA_CACHE_TTL_MILLIS = 30L * 24 * 60 * 60 * 1000
private const val MAX_DETAIL_SEEDS = 256
private const val MAX_STEAM_PROFILE_ENTRIES = 512
private const val STEAM_PROFILE_POSITIVE_TTL_MS = 20L * 60L * 1_000L
private const val STEAM_PROFILE_NEGATIVE_TTL_MS = 90L * 1_000L
private val DETAIL_SEED_TTL_NANOS = TimeUnit.MINUTES.toNanos(30)
private const val LOG_TAG = "WallHubWorkshop"
private const val COMMUNITY_PROFILE_URL = "https://steamcommunity.com/profiles"
private const val MAX_COMMUNITY_PROFILE_BYTES = 64 * 1024
private const val MAX_COMMUNITY_AUTHOR_LOOKUPS = 8

// The applied-favorites view marker of the community browse page (class list order as Steam emits).
private const val FAVORITES_FILTER_APPLIED_MARKER = "browseOption selected myfavorites"
private val COMMUNITY_PROFILE_NAME =
    Regex("""<steamID>(.*?)</steamID>""", setOf(RegexOption.DOT_MATCHES_ALL))

/** How a comment request should read Steam's answer. */
private enum class CommentAnswer {
    CONTENT,
    EMPTY_THREAD,
    REFUSED,
}

private fun isRefusal(success: Any?): Boolean =
    when (success) {
        false -> true
        is Number -> success.toInt() == 0
        is String -> success == "0" || success.equals("false", ignoreCase = true)
        else -> false
    }

private fun classifyCommentAnswer(
    rows: Int,
    refused: Boolean,
    total: Int?,
): CommentAnswer =
    when {
        rows > 0 -> CommentAnswer.CONTENT
        !refused -> CommentAnswer.CONTENT
        total == 0 -> CommentAnswer.EMPTY_THREAD
        else -> CommentAnswer.REFUSED
    }

/**
 * Steam refused the comment thread for a reason another request cannot change, such as a private author
 * profile. The message is Steam's own text, kept for diagnostics rather than shown verbatim.
 */
internal class WorkshopCommentsUnavailableException(
    val serverMessage: String?,
) : IOException(serverMessage ?: "Steam Community refused the comment thread")

/**
 * Strict owner proof for the author-attribution fallback: the final response URL must keep the
 * request's own scheme and host (in production that is https on steamcommunity.com, the origin
 * the request constant pins) and carry exactly the requested numeric author's myworkshopfiles
 * path, optionally with a trailing slash. A regex anywhere in the string would let a foreign
 * host or a query string masquerade as the owner page, which this parse rejects.
 */
internal fun authorFilesOwnerUrlVerified(
    finalUrl: String,
    requestUrl: String,
    steamId: Long,
): Boolean {
    val finalUri = runCatching { java.net.URI(finalUrl) }.getOrNull() ?: return false
    val requestUri = runCatching { java.net.URI(requestUrl) }.getOrNull() ?: return false
    if (!sameOriginUri(finalUri, requestUri)) return false
    val expectedPath = "/profiles/$steamId/myworkshopfiles"
    return finalUri.path == expectedPath || finalUri.path == "$expectedPath/"
}

/** Same scheme, host and effective port: a non-default port or another scheme is a different origin
 *  even when the textual host looks identical. */
private fun sameOriginUri(a: java.net.URI, b: java.net.URI): Boolean =
    a.scheme == b.scheme &&
        a.host == b.host &&
        effectivePort(a) == effectivePort(b)

private fun effectivePort(uri: java.net.URI): Int =
    uri.port.takeIf { it in 1..65535 } ?: if (uri.scheme == "https") 443 else 80

/** The exact vanity workshop-files path: `/id/<vanity>/myworkshopfiles`, trailing slash optional.
 *  A looser prefix would let any vanity subpath masquerade as the author works page. */
private val VANITY_WORKSHOP_PATH = Regex("^/id/([^/]+)/myworkshopfiles/?$")

/** Owner locator bound to the page-owner blob assignment: only the JSON object assigned to
 *  `g_rgProfileData` on this page proves ownership, and only its direct `steamid` field counts.
 *  A whole-text adjacency regex is not a proof — it also matches viewer blobs, comment text and
 *  quoted fragments — and it misses owner blobs whose field order differs. */
private val PROFILE_OWNER_BLOB = Regex("\\bg_rgProfileData\\s*=\\s*\\{")

internal fun profileOwnerSteamId(html: String): Long? {
    val open = PROFILE_OWNER_BLOB.find(html)?.range?.last ?: return null
    val close = jsonObjectEnd(html, open) ?: return null
    val steamId =
        runCatching { org.json.JSONObject(html.substring(open, close + 1)).optString("steamid").trim() }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
    return steamId.toLongOrNull()
}

/** Index of the `}` closing the JSON object that opens at [open], honoring strings and escapes. */
private fun jsonObjectEnd(html: String, open: Int): Int? {
    var depth = 0
    var inString = false
    var escaped = false
    for (i in open until html.length) {
        val c = html[i]
        when {
            escaped -> escaped = false
            inString && c == '\\' -> escaped = true
            c == '"' -> inString = !inString
            !inString && c == '{' -> depth++
            !inString && c == '}' -> {
                depth--
                if (depth == 0) return i
            }
        }
    }
    return null
}

/**
 * Owner proof for the author-works fallback. The numeric profile path is accepted directly. A vanity
 * redirect is accepted only when the public author profile's embedded owner steamid equals the
 * requested SteamID; the profile fetch is same-origin, credential-free and query-free, and the
 * workshop page itself must stay same-origin. Anything else fails closed.
 */
internal fun authorOwnerVerified(
    finalUrl: String,
    requestUrl: String,
    steamId: Long,
    profileHtml: String?,
): Boolean {
    if (authorFilesOwnerUrlVerified(finalUrl, requestUrl, steamId)) return true
    val finalUri = runCatching { java.net.URI(finalUrl) }.getOrNull() ?: return false
    val requestUri = runCatching { java.net.URI(requestUrl) }.getOrNull() ?: return false
    if (!sameOriginUri(finalUri, requestUri)) return false
    val vanity = VANITY_WORKSHOP_PATH.matchEntire(finalUri.path)?.groupValues?.get(1) ?: return false
    if (vanity.isEmpty()) return false
    val html = profileHtml ?: return false
    return profileOwnerSteamId(html) == steamId
}

private fun vanityProfileHtml(finalUrl: String, requestUrl: String, client: OkHttpClient): String? {
    val finalUri = runCatching { java.net.URI(finalUrl) }.getOrNull() ?: return null
    val requestUri = runCatching { java.net.URI(requestUrl) }.getOrNull() ?: return null
    if (!sameOriginUri(finalUri, requestUri)) return null
    val vanity = VANITY_WORKSHOP_PATH.matchEntire(finalUri.path)?.groupValues?.get(1) ?: return null
    if (vanity.isEmpty()) return null
    // Keep an explicit port of the redirected URL: the proof must stay same-origin (scheme, host
    // and effective port) with the URL the redirect actually landed on.
    val profileUrl =
        buildString {
            append("${finalUri.scheme}://${finalUri.host}")
            finalUri.port.takeIf { it != -1 }?.let { append(':').append(it) }
            append("/id/$vanity")
        }
    return runCatching { fetchProfileHtml(client, profileUrl, vanity) }.getOrNull()
}

/** Credential-free public profile read for the vanity proof. The response is accepted only when
 *  redirects landed on the same origin and the same vanity root (trailing slash optional): a
 *  redirect onto another vanity, another host or a non-default port proves nothing and fails closed. */
private fun fetchProfileHtml(client: OkHttpClient, url: String, vanity: String): String? =
    client
        .newCall(Request.Builder().url(url).header("User-Agent", USER_AGENT).build())
        .execute()
        .use { response ->
            if (!response.isSuccessful) return null
            val finalUri = runCatching { java.net.URI(response.request.url.toString()) }.getOrNull() ?: return null
            val requestUri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
            if (!sameOriginUri(finalUri, requestUri)) return null
            if (finalUri.path != "/id/$vanity" && finalUri.path != "/id/$vanity/") return null
            response.body.byteStream().use { input ->
                input.readBytesBounded(MAX_COMMUNITY_HTML_BYTES).toString(Charsets.UTF_8)
            }
        }

/**
 * The signed-in web session may ride a community listing only when the listing opts into mature
 * content, which Steam serves behind that session. Every other listing stays credential-free: a
 * session cookie disqualifies the read from the authority-separated anti-blocking route - the only
 * egress that works on networks that poison the community origin - so attaching it silently removes
 * the working route and races the read on polluted addresses only (device evidence 0.9.80).
 */
internal fun communityBrowseSessionCookie(
    cookie: String?,
    allowNsfw: Boolean,
): String? = allowNsfw.takeIf { it }?.let { cookie }
