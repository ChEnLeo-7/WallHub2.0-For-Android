package com.wallhub.prototype.mpkg

/**
 * Repairs the desktop-only shader dialect for GLSL ES.
 *
 * A real audio-visualizer effect proved the cost of shipping these constructs blind: the pass failed to
 * compile on the device, Wallpaper Engine dropped it, and the solid layer underneath rendered as an opaque
 * white block. Each rewrite below was compiled with the device GLES driver before it was packaged, and the
 * compile gate in [ShaderCompileVerifier] still runs afterwards, so an unrepairable shader is stubbed rather
 * than shipped broken.
 */
internal object ShaderDialectRepair {
    fun repair(source: String): String {
        var output = source.replace(Regex("(?m)^([ \\t]*#[ \\t]*(?:if|elif)\\b[^\\n;]*);[ \\t]*$"), "$1")
        val vectorNames =
            Regex(
                "(?<![A-Za-z0-9_])(?:uniform[ \\t]+|attribute[ \\t]+|varying[ \\t]+)?vec[234][ \\t]+([A-Za-z_][A-Za-z0-9_]*)",
            ).findAll(output).map { it.groupValues[1] }.toSet()
        if (vectorNames.isNotEmpty()) {
            val names = vectorNames.joinToString("|") { Regex.escape(it) }
            output =
                output.replace(
                    Regex("(?<![A-Za-z0-9_])($names\\.[A-Za-z_][A-Za-z0-9_]*)[ \\t]*=[ \\t]*([0-9]+)[ \\t]*;"),
                    "$1 = $2.0;",
                )
        }
        output =
            output.replace(
                Regex("(?<![A-Za-z0-9_])float[ \\t]+([A-Za-z_][A-Za-z0-9_]*)[ \\t]*=[ \\t]*([0-9]+)[ \\t]*;"),
                "float $1 = $2.0;",
            )
        output =
            output.replace(
                Regex("(?<![A-Za-z0-9_])([0-9]+\\.[0-9]+)[ \\t]*\\*[ \\t]*([A-Z][A-Z0-9_]*)(?![A-Za-z0-9_])"),
            ) { match -> "${match.groupValues[1]} * float(${match.groupValues[2]})" }
        output =
            output.replace(
                Regex("(?<![A-Za-z0-9_])float[ \\t]+([A-Za-z_][A-Za-z0-9_]*)[ \\t]*=[ \\t]*(AUDIOSAMPLES)[ \\t]*;"),
                "float $1 = float($2);",
            )
        val sizes = mutableMapOf<String, String>()
        val copy =
            Regex(
                "(?<![A-Za-z0-9_])float[ \\t]+([A-Za-z_][A-Za-z0-9_]*)\\[([A-Za-z_][A-Za-z0-9_]*)\\]" +
                    "[ \\t]*=[ \\t]*(g_AudioSpectrum(?:16|32|64)(?:Left|Right))[ \\t]*;",
            )
        output =
            copy.replace(output) { match ->
                val name = match.groupValues[1]
                val size = match.groupValues[2]
                val spectrum = match.groupValues[3]
                sizes[name] = size
                "float $name[$size];\n\tfor (int wi = 0; wi < $size; wi++) { $name[wi] = $spectrum[wi]; }"
            }
        if (sizes.isNotEmpty()) {
            val index =
                Regex(
                    "(?<![A-Za-z0-9_])float[ \\t]+([A-Za-z_][A-Za-z0-9_]*)[ \\t]*=[ \\t]*saturate\\([ \\t]*" +
                        "mix\\([ \\t]*([A-Za-z_][A-Za-z0-9_]*)\\[([A-Za-z_][A-Za-z0-9_]*)\\][ \\t]*,[ \\t]*" +
                        "([A-Za-z_][A-Za-z0-9_]*)\\[\\3\\][ \\t]*,[^)]*\\)[ \\t]*\\)[ \\t]*;",
                )
            output =
                index.replace(output) { match ->
                    val target = match.groupValues[1]
                    val left = match.groupValues[2]
                    val size = sizes[left] ?: return@replace match.value
                    val right = match.groupValues[4]
                    "float $target = 0.0;\n\tfor (int wi = 0; wi < $size; wi++) { " +
                        "if (wi == int(i)) { $target = saturate(mix($left[wi], $right[wi], 0.5)); } }"
                }
        }
        return output
    }
}
