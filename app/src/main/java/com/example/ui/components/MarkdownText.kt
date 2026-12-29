package com.example.ui.components

import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import com.example.ui.theme.MonoFontFamily

/**
 * Safe, native Jetpack Compose Markdown renderer supporting headings, bold, italic,
 * inline code, bullet items, and validated http/https links (no raw HTML/WebView sinks).
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val uriHandler = LocalUriHandler.current

    val annotated = remember(markdown, linkColor, codeBg) {
        parseMarkdownToAnnotatedString(markdown, linkColor, codeBg)
    }

    @Suppress("DEPRECATION")
    ClickableText(
        text = annotated,
        style = style.copy(color = color),
        modifier = modifier,
        onClick = { offset ->
            annotated.getStringAnnotations(tag = URL_TAG, start = offset, end = offset)
                .firstOrNull()?.let { annotation ->
                    val safeUrl = annotation.item.trim()
                    if (safeUrl.startsWith("https://", ignoreCase = true) ||
                        safeUrl.startsWith("http://", ignoreCase = true)
                    ) {
                        runCatching { uriHandler.openUri(safeUrl) }
                    }
                }
        }
    )
}

private const val URL_TAG = "URL"

private val INLINE_TOKEN_REGEX = Regex(
    """(\[([^\]]+)\]\((https?://[^)\s]+)\)|\*\*([^*]+)\*\*|\*([^*]+)\*|_([^_]+)_|`([^`]+)`|(https?://[^\s<>]+))"""
)

private fun parseMarkdownToAnnotatedString(
    input: String,
    linkColor: Color,
    codeBg: Color
): AnnotatedString = buildAnnotatedString {
    val lines = input.replace("\r\n", "\n").split("\n")
    lines.forEachIndexed { index, rawLine ->
        val trimmed = rawLine.trimStart()
        when {
            trimmed.startsWith("### ") -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp))
                appendInlineMarkdown(trimmed.removePrefix("### "), linkColor, codeBg)
                pop()
            }
            trimmed.startsWith("## ") -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp))
                appendInlineMarkdown(trimmed.removePrefix("## "), linkColor, codeBg)
                pop()
            }
            trimmed.startsWith("# ") -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, fontSize = 20.sp))
                appendInlineMarkdown(trimmed.removePrefix("# "), linkColor, codeBg)
                pop()
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                append("• ")
                appendInlineMarkdown(trimmed.drop(2), linkColor, codeBg)
            }
            else -> {
                appendInlineMarkdown(rawLine, linkColor, codeBg)
            }
        }
        if (index < lines.lastIndex) append("\n")
    }
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    line: String,
    linkColor: Color,
    codeBg: Color
) {
    var cursor = 0
    for (match in INLINE_TOKEN_REGEX.findAll(line)) {
        if (match.range.first > cursor) {
            append(line.substring(cursor, match.range.first))
        }
        val mdLinkLabel = match.groups[2]?.value
        val mdLinkUrl = match.groups[3]?.value
        val boldText = match.groups[4]?.value
        val italicStar = match.groups[5]?.value
        val italicUnder = match.groups[6]?.value
        val codeText = match.groups[7]?.value
        val bareUrl = match.groups[8]?.value

        when {
            mdLinkLabel != null && mdLinkUrl != null -> {
                pushStringAnnotation(tag = URL_TAG, annotation = mdLinkUrl)
                pushStyle(
                    SpanStyle(
                        color = linkColor,
                        textDecoration = TextDecoration.Underline,
                        fontWeight = FontWeight.Medium
                    )
                )
                append(mdLinkLabel)
                pop()
                pop()
            }
            boldText != null -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(boldText)
                pop()
            }
            italicStar != null -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(italicStar)
                pop()
            }
            italicUnder != null -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(italicUnder)
                pop()
            }
            codeText != null -> {
                pushStyle(
                    SpanStyle(
                        fontFamily = MonoFontFamily,
                        background = codeBg,
                        fontSize = 13.sp
                    )
                )
                append(" $codeText ")
                pop()
            }
            bareUrl != null -> {
                pushStringAnnotation(tag = URL_TAG, annotation = bareUrl)
                pushStyle(
                    SpanStyle(
                        color = linkColor,
                        textDecoration = TextDecoration.Underline
                    )
                )
                append(bareUrl)
                pop()
                pop()
            }
        }
        cursor = match.range.last + 1
    }
    if (cursor < line.length) {
        append(line.substring(cursor))
    }
}
