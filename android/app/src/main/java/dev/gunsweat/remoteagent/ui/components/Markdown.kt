package dev.gunsweat.remoteagent.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gunsweat.remoteagent.ui.theme.AppColors
import dev.gunsweat.remoteagent.ui.theme.AppIcons
import dev.gunsweat.remoteagent.ui.theme.ExtendedColors
import dev.gunsweat.remoteagent.util.CodeHighlighter
import dev.gunsweat.remoteagent.util.CodeTokenType
import dev.gunsweat.remoteagent.util.MdBlock
import dev.gunsweat.remoteagent.util.MarkdownParser
import dev.gunsweat.remoteagent.util.MdListItem
import kotlinx.coroutines.delay

@Composable
fun MarkdownView(
    text: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    fontSize: Int = 15,
) {
    val blocks = remember(text) { MarkdownParser.parse(text) }
    SelectionContainer(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is MdBlock.Heading -> MarkdownHeading(block, textColor)
                    is MdBlock.Paragraph -> InlineText(
                        text = block.text,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = fontSize.sp, lineHeight = (fontSize + 7.5f).sp),
                        color = textColor,
                    )
                    is MdBlock.Code -> CodeBlockView(language = block.language, code = block.code)
                    is MdBlock.ListBlock -> MarkdownList(block, textColor, fontSize)
                    is MdBlock.Quote -> MarkdownQuote(block, textColor)
                    is MdBlock.Table -> MarkdownTable(block, textColor)
                    MdBlock.Rule -> HorizontalDivider(
                        modifier = Modifier.padding(vertical = 2.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownHeading(block: MdBlock.Heading, color: Color) {
    val size = when (block.level) {
        1 -> 22.sp
        2 -> 19.sp
        3 -> 17.sp
        else -> 15.5.sp
    }
    val line = when (block.level) {
        1 -> 28.sp
        2 -> 25.sp
        3 -> 23.sp
        else -> 21.sp
    }
    InlineText(
        text = block.text,
        style = MaterialTheme.typography.titleLarge.copy(
            fontSize = size,
            lineHeight = line,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
        ),
        color = color,
        modifier = Modifier.padding(top = if (block.level <= 2) 4.dp else 1.dp),
    )
}

@Composable
private fun MarkdownList(block: MdBlock.ListBlock, color: Color, fontSize: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        block.items.forEachIndexed { index, item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (item.level.coerceAtMost(3) * 16).dp),
                verticalAlignment = Alignment.Top,
            ) {
                when {
                    item.checked != null -> {
                        Box(
                            modifier = Modifier
                                .padding(top = 3.dp, end = 8.dp)
                                .size(17.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (item.checked) MaterialTheme.colorScheme.primary else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (item.checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                    RoundedCornerShape(4.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (item.checked) {
                                Text("✓", color = MaterialTheme.colorScheme.onPrimary, fontSize = 11.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    item.number != null -> {
                        Text(
                            text = "${item.number}.",
                            modifier = Modifier.width(26.dp),
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = fontSize.sp, lineHeight = (fontSize + 7.5f).sp, fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        Text(
                            text = if (item.level % 2 == 0) "•" else "◦",
                            modifier = Modifier.width(18.dp).padding(start = 2.dp),
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = fontSize.sp, lineHeight = (fontSize + 7.5f).sp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (item.checked != null) Spacer(Modifier.width(0.dp))
                InlineText(
                    text = item.text,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = fontSize.sp, lineHeight = (fontSize + 7.5f).sp),
                    color = if (item.checked == true) color.copy(alpha = 0.72f) else color,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun MarkdownQuote(block: MdBlock.Quote, color: Color) {
    Row(modifier = Modifier.height(IntrinsicSize.Min)) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
        )
        Spacer(Modifier.width(11.dp))
        InlineText(
            text = block.text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MarkdownTable(block: MdBlock.Table, color: Color) {
    val columns = maxOf(block.header.size, block.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    val widths = remember(block) {
        List(columns) { column ->
            val longest = (listOf(block.header.getOrNull(column).orEmpty()) + block.rows.map { it.getOrNull(column).orEmpty() })
                .maxOfOrNull { it.length } ?: 4
            (longest.coerceIn(8, 36) * 7.4f + 22f).coerceIn(92f, 290f).dp
        }
    }
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .horizontalScroll(rememberScrollState()),
    ) {
        Column {
            TableRow(
                cells = List(columns) { block.header.getOrNull(it).orEmpty() },
                widths = widths,
                header = true,
                color = color,
            )
            block.rows.forEachIndexed { index, row ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                TableRow(
                    cells = List(columns) { row.getOrNull(it).orEmpty() },
                    widths = widths,
                    header = false,
                    color = color,
                    shaded = index % 2 == 1,
                )
            }
        }
    }
}

@Composable
private fun TableRow(cells: List<String>, widths: List<Dp>, header: Boolean, color: Color, shaded: Boolean = false) {
    Row(
        modifier = Modifier.background(
            when {
                header -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
                shaded -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f)
                else -> Color.Transparent
            },
        ),
    ) {
        cells.forEachIndexed { index, cell ->
            Box(modifier = Modifier.width(widths[index]), contentAlignment = Alignment.CenterStart) {
                InlineText(
                    text = cell,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
                        lineHeight = 17.sp,
                    ),
                    color = if (header) color else color.copy(alpha = 0.92f),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
fun InlineText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    linkColor: Color = MaterialTheme.colorScheme.primary,
) {
    val ext = AppColors.extended
    val annotated = remember(text, color, linkColor, ext.inlineCodeBackground, ext.inlineCodeText) {
        inlineMarkdown(
            text = text,
            color = color,
            linkColor = linkColor,
            codeBackground = ext.inlineCodeBackground,
            codeColor = ext.inlineCodeText,
        )
    }
    Text(text = annotated, style = style, color = color, modifier = modifier)
}

fun inlineMarkdown(
    text: String,
    color: Color,
    linkColor: Color,
    codeBackground: Color,
    codeColor: Color,
): AnnotatedString = buildAnnotatedString {
    appendInline(this, text, color, linkColor, codeBackground, codeColor, allowLinks = true)
}

private fun appendInline(
    out: AnnotatedString.Builder,
    text: String,
    color: Color,
    linkColor: Color,
    codeBackground: Color,
    codeColor: Color,
    allowLinks: Boolean,
) {
    var i = 0
    val n = text.length
    while (i < n) {
        val ch = text[i]
        // Backslash escapes
        if (ch == '\\' && i + 1 < n && !text[i + 1].isLetterOrDigit()) {
            out.append(text[i + 1])
            i += 2
            continue
        }
        // Inline code
        if (ch == '`') {
            var ticks = 1
            while (i + ticks < n && text[i + ticks] == '`') ticks++
            val delimiter = "`".repeat(ticks)
            val close = text.indexOf(delimiter, i + ticks)
            if (close > i + ticks) {
                var content = text.substring(i + ticks, close)
                if (content.length >= 2 && content.first() == ' ' && content.last() == ' ') content = content.substring(1, content.length - 1)
                out.withStyle(
                    SpanStyle(
                        fontFamily = AppColors.mono,
                        fontSize = 0.9.em,
                        background = codeBackground,
                        color = codeColor,
                    ),
                ) { append(content) }
                i = close + ticks
                continue
            }
        }
        // Bold
        if (i + 1 < n && ((ch == '*' && text[i + 1] == '*') || (ch == '_' && text[i + 1] == '_'))) {
            val delimiter = text.substring(i, i + 2)
            val close = text.indexOf(delimiter, i + 2)
            if (close > i + 2) {
                out.withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = color)) {
                    appendInline(out, text.substring(i + 2, close), color, linkColor, codeBackground, codeColor, allowLinks = false)
                }
                i = close + 2
                continue
            }
        }
        // Strikethrough
        if (i + 1 < n && ch == '~' && text[i + 1] == '~') {
            val close = text.indexOf("~~", i + 2)
            if (close > i + 2) {
                out.withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = color.copy(alpha = 0.7f))) {
                    appendInline(out, text.substring(i + 2, close), color, linkColor, codeBackground, codeColor, allowLinks = false)
                }
                i = close + 2
                continue
            }
        }
        // Links: [label](url)
        if (allowLinks && ch == '[') {
            val labelEnd = text.indexOf(']', i + 1)
            if (labelEnd > i + 1 && text.getOrNull(labelEnd + 1) == '(') {
                val urlEnd = text.indexOf(')', labelEnd + 2)
                if (urlEnd > labelEnd + 2) {
                    val label = text.substring(i + 1, labelEnd)
                    val url = text.substring(labelEnd + 2, urlEnd).trim().substringBefore(' ')
                    if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("mailto:")) {
                        out.withLink(
                            LinkAnnotation.Url(
                                url = url,
                                styles = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                            ),
                        ) {
                            appendInline(out, label.ifEmpty { url }, color, linkColor, codeBackground, codeColor, allowLinks = false)
                        }
                    } else {
                        out.withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) { append(label.ifEmpty { url }) }
                    }
                    i = urlEnd + 1
                    continue
                }
            }
        }
        // Bare URLs
        if (allowLinks && (text.startsWith("http://", i, ignoreCase = true) || text.startsWith("https://", i, ignoreCase = true))) {
            var end = i
            while (end < n && !text[end].isWhitespace() && text[end] !in "<>\"") end++
            var url = text.substring(i, end)
            while (url.isNotEmpty() && url.last() in ".,;:!?)]}") url = url.dropLast(1)
            if (url.length > 8) {
                out.withLink(
                    LinkAnnotation.Url(
                        url = url,
                        styles = TextLinkStyles(style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)),
                    ),
                ) { append(url) }
                i += url.length
                continue
            }
        }
        // Italic
        if ((ch == '*' || ch == '_') && i + 1 < n && !text[i + 1].isWhitespace() && text[i + 1] != ch) {
            val prev = text.getOrNull(i - 1)
            val canOpen = ch == '*' || prev == null || !prev.isLetterOrDigit()
            if (canOpen) {
                var close = i + 1
                while (close < n) {
                    if (text[close] == ch) {
                        val after = text.getOrNull(close + 1)
                        if (ch == '*' || after == null || !after.isLetterOrDigit()) break
                    }
                    close++
                }
                if (close in (i + 2) until n) {
                    out.withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = color)) {
                        appendInline(out, text.substring(i + 1, close), color, linkColor, codeBackground, codeColor, allowLinks = false)
                    }
                    i = close + 1
                    continue
                }
            }
        }
        out.append(ch)
        i++
    }
}

private val Double.em: androidx.compose.ui.unit.TextUnit
    get() = (this * 14.0).sp

@Composable
fun CodeBlockView(
    code: String,
    language: String,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    maxHeight: Dp? = null,
) {
    val ext = AppColors.extended
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }
    val annotated = remember(code, language, ext) { highlightedCode(code, language, ext) }
    val shape = RoundedCornerShape(13.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = ext.codeBackground,
        border = BorderStroke(1.dp, ext.codeBorder),
    ) {
        Column {
            if (showHeader) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ext.codeHeader)
                        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = language.ifBlank { "code" }.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 0.9.sp,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(code))
                            copied = true
                        },
                        modifier = Modifier.size(32.dp),
                    ) {
                        if (copied) {
                            Icon(
                                imageVector = androidx.compose.material.icons.Icons.Default.Check,
                                contentDescription = "Copied",
                                tint = ext.success,
                                modifier = Modifier.size(16.dp),
                            )
                        } else {
                            Icon(
                                imageVector = AppIcons.Copy,
                                contentDescription = "Copy code",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
                HorizontalDivider(color = ext.codeBorder)
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 0.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(code))
                            copied = true
                        },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = if (copied) androidx.compose.material.icons.Icons.Default.Check else AppIcons.Copy,
                            contentDescription = "Copy code",
                            tint = if (copied) ext.success else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (maxHeight != null) Modifier.height(maxHeight) else Modifier)
                    .then(if (maxHeight != null) Modifier.horizontalScroll(rememberScrollState()) else Modifier.horizontalScroll(rememberScrollState()))
                    .padding(start = 12.dp, end = 12.dp, top = if (showHeader) 10.dp else 0.dp, bottom = 12.dp),
            ) {
                Text(
                    text = annotated,
                    fontFamily = AppColors.mono,
                    fontSize = 12.5.sp,
                    lineHeight = 18.5.sp,
                    softWrap = false,
                )
            }
        }
    }
}

fun highlightedCode(code: String, language: String, ext: ExtendedColors): AnnotatedString = buildAnnotatedString {
    val tokens = CodeHighlighter.highlight(code, language)
    for (token in tokens) {
        val color = when (token.type) {
            CodeTokenType.PLAIN -> ext.codeText
            CodeTokenType.KEYWORD -> ext.syntaxKeyword
            CodeTokenType.STRING -> ext.syntaxString
            CodeTokenType.COMMENT -> ext.syntaxComment
            CodeTokenType.NUMBER -> ext.syntaxNumber
            CodeTokenType.TYPE -> ext.syntaxType
            CodeTokenType.FUNCTION -> ext.syntaxFunction
            CodeTokenType.ANNOTATION -> ext.syntaxAnnotation
            CodeTokenType.META -> ext.syntaxMeta
            CodeTokenType.ADDED -> ext.diffAddText
            CodeTokenType.REMOVED -> ext.diffDelText
        }
        withStyle(
            SpanStyle(
                color = color,
                fontFamily = AppColors.mono,
                fontWeight = if (token.type == CodeTokenType.KEYWORD) FontWeight.Medium else FontWeight.Normal,
                fontStyle = if (token.type == CodeTokenType.COMMENT) FontStyle.Italic else FontStyle.Normal,
            ),
        ) {
            append(token.text)
        }
    }
}
