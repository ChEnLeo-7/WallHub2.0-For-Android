package com.wallhub.prototype.mpkg

import org.json.JSONArray
import org.json.JSONObject

/**
 * Optional compatibility fix for WE Android, which composites composition-layer render targets with an inverted
 * vertical orientation (the official mpkg reproduces it). Only the outermost, visible, effect-bearing composition
 * layers are mirrored; unrotated groups keep their origin and therefore their position.
 */
internal object CompositionLayerFlip {
    private const val CONTAINER_PREFIX = "models/util/composelayer"
    private const val MAX_Z_ROTATION_DEGREES = 0.5

    data class Result(
        val json: String,
        val modified: List<String>,
    )

    @Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")
    fun apply(sceneJson: String): Result {
        val root = runCatching { JSONObject(sceneJson) }.getOrNull() ?: return Result(sceneJson, emptyList())
        val objects = root.optJSONArray("objects") ?: return Result(sceneJson, emptyList())
        val byId = LinkedHashMap<Long, JSONObject>()
        for (index in 0 until objects.length()) {
            val obj = objects.optJSONObject(index) ?: continue
            val id = obj.optLong("id", Long.MIN_VALUE)
            if (id != Long.MIN_VALUE) byId[id] = obj
        }
        val parents = HashMap<Long, Long>()
        for ((id, obj) in byId) {
            val parent = obj.optLong("parent", Long.MIN_VALUE)
            if (parent != Long.MIN_VALUE) parents[id] = parent
        }
        val children = HashMap<Long, Int>()
        for ((id, parent) in parents) {
            children[parent] = (children[parent] ?: 0) + 1
            @Suppress("UNUSED_VARIABLE")
            val unused = id
        }
        val modified = ArrayList<String>()
        for ((id, obj) in byId) {
            if (!isContainer(obj)) continue
            if ((children[id] ?: 0) == 0) continue
            if ((obj.optJSONArray("effects")?.length() ?: 0) == 0) continue
            if (hasContainerAncestor(id, parents, byId)) continue
            if (!isScreenAligned(obj)) continue
            val scale = obj.opt("scale")
            when (scale) {
                null -> obj.put("scale", "1.00000 -1.00000 1.00000")
                is String -> {
                    val parts = scale.trim().split(Regex("\\s+")).toMutableList()
                    if (parts.size < 2) continue
                    val y = parts[1].toDoubleOrNull() ?: continue
                    parts[1] = format(-y)
                    obj.put("scale", parts.joinToString(" "))
                }
                else -> continue
            }
            modified += "composition_layer:${obj.optString("id")}"
        }
        if (modified.isEmpty()) return Result(sceneJson, emptyList())
        return Result(root.toString(), modified)
    }

    private fun isContainer(obj: JSONObject): Boolean {
        val image = obj.optString("image")
        return image.startsWith(CONTAINER_PREFIX, ignoreCase = true)
    }

    private fun hasContainerAncestor(
        id: Long,
        parents: Map<Long, Long>,
        byId: Map<Long, JSONObject>,
    ): Boolean {
        var current = parents[id]
        var guard = 0
        while (current != null && guard++ < 64) {
            val parent = byId[current] ?: return false
            if (isContainer(parent)) return true
            current = parents[current]
        }
        return false
    }

    private fun isScreenAligned(obj: JSONObject): Boolean {
        val angles = obj.opt("angles") ?: return true
        if (angles !is String) return false
        val parts = angles.trim().split(Regex("\\s+"))
        if (parts.size < 2) return true
        val x = parts[0].toDoubleOrNull() ?: return false
        val y = parts[1].toDoubleOrNull() ?: return false
        val z = parts.getOrNull(2)?.toDoubleOrNull() ?: 0.0
        return kotlin.math.abs(x) < 1e-3 &&
            kotlin.math.abs(y) < 1e-3 &&
            kotlin.math.abs(z) <= MAX_Z_ROTATION_DEGREES
    }

    private fun format(value: Double): String = String.format(java.util.Locale.US, "%.5f", value)
}
