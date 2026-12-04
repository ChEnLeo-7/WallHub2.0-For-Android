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
    private val floatArrayDeclaration =
        Regex(
            """(?<![A-Za-z0-9_])(?:uniform[ \t]+|varying[ \t]+|attribute[ \t]+)?float[ \t]+([A-Za-z_][A-Za-z0-9_]*)[ \t]*\[""",
        )
    private val floatDeclaration = Regex("""(?<![A-Za-z0-9_])float[ \t]+([A-Za-z_][A-Za-z0-9_]*)""")

    fun repair(source: String): String {
        var output = balancePreprocessorDirectives(source)
        output = output.replace(Regex("(?m)^([ \\t]*#[ \\t]*(?:if|elif)\\b[^\\n;]*);[ \\t]*$"), "$1")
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
        output = rewriteFloatArrayIndices(output)
        return output
    }

    /**
     * GLSL ES has no implicit index conversion and no two-dimensional float arrays.
     *
     * Wallpaper Engine injects the spectrum as `float4[16]`, so authors who declare `uniform float arr[64]`
     * and read `arr[i / 4][i % 4]` write valid HLSL and invalid GLSL; a float expression used directly as an
     * index fails the same way. Both forms silently kill the pass, which is how a solid layer ends up as an
     * opaque block, so they are rewritten to the packed one-dimensional access the driver accepts.
     */
    @Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")
    private fun rewriteFloatArrayIndices(source: String): String {
        val arrayNames =
            floatArrayDeclaration.findAll(source).map { it.groupValues[1] }.toSet()
        if (arrayNames.isEmpty()) return source
        val floatNames = floatDeclaration.findAll(source).map { it.groupValues[1] }.toSet()
        val namePattern = Regex("(?<![A-Za-z0-9_])(" + arrayNames.joinToString("|") { Regex.escape(it) } + ")[ \\t]*\\[")
        val output = StringBuilder(source.length)
        var cursor = 0
        while (true) {
            val match = namePattern.find(source, cursor) ?: break
            val open = match.range.last
            val close = matchingBracket(source, open)
            if (close < 0) break
            val firstIndex = source.substring(open + 1, close)
            var next = close + 1
            while (next < source.length && source[next].isWhitespace()) next += 1
            if (next < source.length && source[next] == '[') {
                val closeSecond = matchingBracket(source, next)
                if (closeSecond < 0) break
                val secondIndex = source.substring(next + 1, closeSecond)
                output.append(source, cursor, match.range.first)
                output.append("${match.groupValues[1]}[int(($firstIndex)) * 4 + int(($secondIndex))]")
                cursor = closeSecond + 1
                continue
            }
            val trimmed = firstIndex.trim()
            val isFloatish =
                trimmed.contains('.') ||
                    (trimmed.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) && trimmed in floatNames)
            val alreadyInteger = trimmed.startsWith("int(") || trimmed.matches(Regex("-?\\d+"))
            if (isFloatish && !alreadyInteger) {
                output.append(source, cursor, match.range.first)
                output.append("${match.groupValues[1]}[int($trimmed)]")
            } else {
                output.append(source, cursor, close + 1)
            }
            cursor = close + 1
        }
        output.append(source, cursor, source.length)
        return output.toString()
    }

    private fun matchingBracket(
        source: String,
        open: Int,
    ): Int {
        var depth = 0
        for (position in open until source.length) {
            when (source[position]) {
                '[' -> depth += 1
                ']' -> {
                    depth -= 1
                    if (depth == 0) return position
                }
            }
        }
        return -1
    }

    /**
     * GLSL ES rejects an unmatched `#endif`, while the desktop preprocessor tolerates one. A shader with a
     * stray directive fails to compile on the device, the pass is dropped, and the solid layer underneath it
     * renders as an opaque block. This is a pure text check, so it works even when the shader depends on
     * engine headers that cannot be resolved here.
     */
    private fun balancePreprocessorDirectives(source: String): String {
        val lines = source.split("\n")
        val openDepth = ArrayDeque<Int>()
        val dropped = mutableSetOf<Int>()
        lines.forEachIndexed { index, line ->
            when {
                preprocessorOpen.containsMatchIn(line) -> openDepth.addLast(index)
                preprocessorEndif.containsMatchIn(line) -> {
                    if (openDepth.isEmpty()) dropped += index else openDepth.removeLast()
                }
                preprocessorBranch.containsMatchIn(line) && openDepth.isEmpty() -> dropped += index
            }
        }
        if (dropped.isEmpty()) return source
        return lines.filterIndexed { index, _ -> index !in dropped }.joinToString("\n")
    }

    private val preprocessorOpen = Regex("""^[ \t]*#[ \t]*(?:if|ifdef|ifndef)\b""")
    private val preprocessorEndif = Regex("""^[ \t]*#[ \t]*endif\b""")
    private val preprocessorBranch = Regex("""^[ \t]*#[ \t]*(?:else|elif)\b""")
}
