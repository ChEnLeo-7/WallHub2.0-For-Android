package com.wallhub.android.core.model

enum class SteamDohRegion {
    DOMESTIC,
    FOREIGN,
    CUSTOM,
}

enum class SteamDohProtocol {
    JSON,
    WIRE,
    JSON_AND_WIRE,
    AUTO,
}

data class SteamDohEndpoint(
    val provider: String,
    val url: String,
    val region: SteamDohRegion,
    val protocol: SteamDohProtocol,
    val bootstrapAddresses: List<String> = emptyList(),
)

object SteamDohCatalog {
    // Only endpoints verified on-device to answer with real Steam CDN ranges; every other candidate
    // (polluting domestic resolvers, unreachable foreign resolvers) was dropped after live probes.
    val foreign: List<SteamDohEndpoint> = emptyList()

    val domestic: List<SteamDohEndpoint> =
        listOf(
            domestic("Tencent DNSPod legacy", "https://1.12.12.12/resolve", SteamDohProtocol.JSON),
            domestic("Aliyun Public DNS", "https://dns.alidns.com/dns-query"),
        )

    val builtIn: List<SteamDohEndpoint> = foreign + domestic
    val byUrl: Map<String, SteamDohEndpoint> = builtIn.associateBy(SteamDohEndpoint::url)

    private val legacyUrlMigrations =
        mapOf(
            "https://dns.alidns.com/resolve" to "https://dns.alidns.com/dns-query",
            "https://doh.pub/resolve" to "https://sm2.doh.pub/dns-query",
        )

    fun migrateLegacyUrls(urls: List<String>): List<String> =
        urls.map { url -> legacyUrlMigrations[url] ?: url }.distinct()

    fun endpointFor(url: String): SteamDohEndpoint =
        byUrl[url] ?: SteamDohEndpoint(
            provider = runCatching { java.net.URI(url).host }.getOrNull().orEmpty().ifBlank { url },
            url = url,
            region = SteamDohRegion.CUSTOM,
            protocol = SteamDohProtocol.AUTO,
        )

    private fun endpoint(
        provider: String,
        url: String,
        protocol: SteamDohProtocol = SteamDohProtocol.WIRE,
    ) = SteamDohEndpoint(provider, url, SteamDohRegion.FOREIGN, protocol)

    private fun domestic(
        provider: String,
        url: String,
        protocol: SteamDohProtocol = SteamDohProtocol.WIRE,
        bootstrapAddresses: List<String> = emptyList(),
    ) = SteamDohEndpoint(provider, url, SteamDohRegion.DOMESTIC, protocol, bootstrapAddresses)
}

const val STEAM_ACCESS_DOH_BUILT_IN_LIMIT_PER_REGION = 5
const val STEAM_ACCESS_DOH_ENDPOINT_LIMIT = 64

val DEFAULT_STEAM_ACCESS_DOH_ENDPOINTS: List<String> = SteamDohCatalog.builtIn.map(SteamDohEndpoint::url)
