package com.wallhub.android.feature.home

import com.wallhub.android.core.model.WorkshopRating
import com.wallhub.android.core.model.WorkshopSort
import com.wallhub.android.core.model.WorkshopType
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Encodes the applied home filters into the single preference string used by "筛选栏标签记忆".
 *
 * It is a positional, URL-encoded format rather than JSON: every free-form value is escaped, so a genre or
 * tag label that happens to contain the separators cannot corrupt the snapshot, and the decoder can reject a
 * snapshot written by an older build without guessing.
 */
internal object HomeFilterMemory {
    private const val FIELD = "|"

    fun encode(
        selection: HomeFilterSelection,
        exactPhrase: Boolean,
    ): String =
        listOf(
            selection.sort.name,
            selection.days.toString(),
            encodeValues(selection.types.map { it.name }),
            encodeValues(selection.ratings.map { it.name }),
            encodeValues(selection.genres),
            encodeValues(selection.officialTags),
            encodeValues(selection.excludedOfficialTags),
            encodeValues(selection.resolutions),
            if (exactPhrase) "1" else "0",
        ).joinToString(FIELD)

    fun decode(raw: String): Pair<HomeFilterSelection, Boolean>? {
        if (raw.isBlank()) return null
        val parts = raw.split(FIELD, limit = 9)
        if (parts.size != 9) return null
        return runCatching {
            val exactPhrase = parts[8] == "1"
            HomeFilterSelection(
                sort = WorkshopSort.valueOf(parts[0]),
                days = parts[1].toInt(),
                types = decodeValues(parts[2]).mapNotNullTo(mutableSetOf()) { name ->
                    runCatching { WorkshopType.valueOf(name) }.getOrNull()
                },
                ratings = decodeValues(parts[3]).mapNotNullTo(mutableSetOf()) { name ->
                    runCatching { WorkshopRating.valueOf(name) }.getOrNull()
                },
                genres = decodeValues(parts[4]),
                officialTags = decodeValues(parts[5]),
                excludedOfficialTags = decodeValues(parts[6]),
                resolutions = decodeValues(parts[7]),
            ) to exactPhrase
        }.getOrNull()
    }

    private fun encodeValues(values: Collection<String>): String =
        values
            .sorted()
            .joinToString(",") { value -> URLEncoder.encode(value, "UTF-8") }

    private fun decodeValues(raw: String): Set<String> =
        if (raw.isEmpty()) {
            emptySet()
        } else {
            raw.split(",").mapNotNullTo(mutableSetOf()) { value ->
                runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull()
            }
        }
}
