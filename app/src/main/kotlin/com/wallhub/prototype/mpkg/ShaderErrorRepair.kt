package com.wallhub.prototype.mpkg

/**
 * Repairs a rewritten shader from the driver's own error log.
 *
 * Rule-based rewriting can only cover shapes we have seen. This pass closes the remaining gap: compile the
 * shader, read the reported line, apply the narrowest fix that targets that error, and keep the result only
 * when the next compile reports fewer errors. The compile gate stays the judge, so a wrong guess never
 * reaches the package.
 */
internal object ShaderErrorRepair {
    private val errorLine = Regex("""(?:ERROR:\s*)?0:(\d+):\s*(.*)""")
    private val integerLiteralAfterOperator = Regex("""([-+*/]\s*)(\d+)(?![\d.])""")
    private val integerLiteralBeforeOperator = Regex("""(?<![\w.])(\d+)(\s*[-+*/])""")
    private val indexedAccess = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*\[([^\]]+)\]""")
    private val vectorConstructor = Regex("""\b(vec[234])\s*\(([^()]*)\)""")
    private val bareInteger = Regex("""-?\d+""")

    fun errorCount(log: String): Int =
        log.lineSequence().count { it.contains("ERROR:") || it.trimStart().startsWith("0:") }

    /** Null when no error maps to a known repair, so the caller stops instead of rewriting blindly. */
    @Suppress("LoopWithTooManyJumpStatements")
    fun apply(
        source: String,
        log: String,
    ): String? {
        val lines = source.split("\n").toMutableList()
        var changed = false
        for (match in errorLine.findAll(log)) {
            val lineIndex = match.groupValues[1].toIntOrNull()?.minus(1) ?: continue
            if (lineIndex !in lines.indices) continue
            val fixed = fixLine(lines[lineIndex], match.groupValues[2])
            if (fixed != null && fixed != lines[lineIndex]) {
                lines[lineIndex] = fixed
                changed = true
            }
        }
        return if (changed) lines.joinToString("\n") else null
    }

    private fun fixLine(
        line: String,
        message: String,
    ): String? =
        when {
            message.contains("no operation") && message.contains("const int") -> promoteIntegerLiterals(line)
            message.contains("cannot convert from 'const int'") ->
                promoteVectorConstructorArguments(promoteIntegerLiterals(line))
            message.contains("integer expression required") -> wrapArrayIndex(line)
            message.contains("unexpected #endif") -> removeUnmatchedEndif(line)
            else -> null
        }

    /** An extra `#endif` is tolerated by the desktop preprocessor but rejected by GLSL ES. */
    private fun removeUnmatchedEndif(line: String): String =
        if (line.contains("#endif")) line.replaceFirst("#endif", "").trimEnd() else line

    /**
     * `pointer * 2 - 1` is the shape the driver reports as "no operation exists". Both operand sides are
     * promoted because the error can name either one, while array subscripts are left alone: their integers
     * are correct as they are.
     */
    private fun promoteIntegerLiterals(line: String): String {
        if (line.trimStart().startsWith("#")) return line
        val protectedRanges = arraySubscriptRanges(line)
        val output = StringBuilder(line.length)
        var index = 0
        while (index < line.length) {
            val protectedRange = protectedRanges.firstOrNull { index in it }
            if (protectedRange != null) {
                output.append(line, index, protectedRange.last + 1)
                index = protectedRange.last + 1
                continue
            }
            val after =
                integerLiteralAfterOperator.find(line, index)?.takeIf { it.range.first == index }
            val before =
                integerLiteralBeforeOperator.find(line, index)?.takeIf { it.range.first == index }
            when {
                after != null -> {
                    output.append(after.groupValues[1]).append(after.groupValues[2]).append(".0")
                    index = after.range.last + 1
                }
                before != null -> {
                    output.append(before.groupValues[1]).append(".0").append(before.groupValues[2])
                    index = before.range.last + 1
                }
                else -> output.append(line[index++])
            }
        }
        return output.toString()
    }

    /** `vec4(0, 0, 0, 0)` is rejected by GLSL ES; the constructor arguments are float by definition. */
    private fun promoteVectorConstructorArguments(line: String): String =
        vectorConstructor.replace(line) { match ->
            val arguments =
                match.groupValues[2].split(',').joinToString(",") { argument ->
                    val trimmed = argument.trim()
                    if (bareInteger.matches(trimmed)) argument.replaceFirst(trimmed, "$trimmed.0") else argument
                }
            "${match.groupValues[1]}($arguments)"
        }

    private fun wrapArrayIndex(line: String): String =
        indexedAccess.replace(line) { match ->
            val index = match.groupValues[2].trim()
            if (index.startsWith("int(") || bareInteger.matches(index)) {
                match.value
            } else {
                "${match.groupValues[1]}[int($index)]"
            }
        }

    @Suppress("NestedBlockDepth")
    private fun arraySubscriptRanges(line: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var open = line.indexOf('[')
        while (open >= 0) {
            var depth = 0
            var close = -1
            for (position in open until line.length) {
                when (line[position]) {
                    '[' -> depth += 1
                    ']' -> {
                        depth -= 1
                        if (depth == 0) {
                            close = position
                            break
                        }
                    }
                }
            }
            if (close < 0) break
            ranges += (open + 1)..(close - 1)
            open = line.indexOf('[', close + 1)
        }
        return ranges
    }
}
