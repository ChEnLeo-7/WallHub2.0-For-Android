package com.wallhub.android.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/**
 * Small markdown renderer for GitHub release notes: headings, bullets, bold, inline code, links, rules and fenced
 * code blocks. It intentionally supports the subset the release notes use instead of pulling a full parser.
 */
@Suppress("CyclomaticComplexMethod")
@Composable
fun ReleaseNotesMarkdown(
    text: String,
    modifier: Modifier = Modifier,
) {
    val lines = text.replace("\r\n", "\n").split('\n')
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        var index = 0
        while (index < lines.size) {
            val raw = lines[index]
            val line = raw.trimEnd()
            val trimmed = line.trim()
            when {
                trimmed.startsWith("```") -> {
                    val code = StringBuilder()
                    index += 1
                    while (index < lines.size && !lines[index].trim().startsWith("```")) {
                        code.append(lines[index]).append('\n')
                        index += 1
                    }
                    if (code.isNotEmpty()) {
                        Text(
                            text = code.toString().trimEnd(),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .background(
                                        MaterialTheme.colorScheme.surfaceContainerHighest,
                                        MaterialTheme.shapes.small,
                                    ).padding(8.dp),
                        )
                    }
                }
                trimmed == "---" || trimmed == "***" -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
                trimmed.startsWith("### ") ->
                    SectionTitle(trimmed.removePrefix("### "), MaterialTheme.typography.titleSmall)
                trimmed.startsWith("## ") ->
                    SectionTitle(trimmed.removePrefix("## "), MaterialTheme.typography.titleMedium)
                trimmed.startsWith("# ") ->
                    SectionTitle(trimmed.removePrefix("# "), MaterialTheme.typography.titleLarge)
                trimmed.startsWith("- ") || trimmed.startsWith("* ") ->
                    BulletLine(trimmed.drop(2).trim())
                trimmed.isEmpty() -> Spacer(Modifier.height(4.dp))
                else -> Paragraph(inlineMarkdown(trimmed))
            }
            index += 1
        }
    }
}

@Composable
private fun SectionTitle(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
) {
    Text(
        text = inlineMarkdown(text),
        style = style,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun BulletLine(text: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "•",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(end = 8.dp),
        )
        Paragraph(inlineMarkdown(text), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun Paragraph(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/**
 * Handles `**bold**`, `*italic*`, `` `code` `` and `[label](url)` while leaving other characters untouched.
 */
@Suppress("CyclomaticComplexMethod")
private fun inlineMarkdown(text: String): AnnotatedString =
    buildAnnotatedString {
        var index = 0
        while (index < text.length) {
            when {
                text.startsWith("**", index) -> {
                    val end = text.indexOf("**", index + 2)
                    if (end > index + 2) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(index + 2, end)) }
                        index = end + 2
                    } else {
                        append("**")
                        index += 2
                    }
                }
                text[index] == '`' -> {
                    val end = text.indexOf('`', index + 1)
                    if (end > index + 1) {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = androidx.compose.ui.graphics.Color(0x22808080),
                            ),
                        ) {
                            append(text.substring(index + 1, end))
                        }
                        index = end + 1
                    } else {
                        append('`')
                        index += 1
                    }
                }
                text[index] == '[' -> {
                    val labelEnd = text.indexOf(']', index + 1)
                    val urlStart = if (labelEnd > 0) text.indexOf('(', labelEnd + 1) else -1
                    val urlEnd = if (urlStart > 0) text.indexOf(')', urlStart + 1) else -1
                    if (labelEnd > 0 && urlStart == labelEnd + 1 && urlEnd > urlStart + 1) {
                        val label = text.substring(index + 1, labelEnd)
                        val url = text.substring(urlStart + 1, urlEnd)
                        withLink(
                            LinkAnnotation.Url(
                                url = url,
                                styles =
                                    TextLinkStyles(
                                        style = SpanStyle(color = androidx.compose.ui.graphics.Color(0xFF4A7DD6), textDecoration = TextDecoration.Underline),
                                    ),
                            ),
                        ) {
                            append(label)
                        }
                        index = urlEnd + 1
                    } else {
                        append('[')
                        index += 1
                    }
                }
                text[index] == '_' && index + 1 < text.length && text[index + 1] == '_' -> {
                    val end = text.indexOf("__", index + 2)
                    if (end > index + 2) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(text.substring(index + 2, end)) }
                        index = end + 2
                    } else {
                        append('_')
                        index += 1
                    }
                }
                else -> {
                    append(text[index])
                    index += 1
                }
            }
        }
    }
