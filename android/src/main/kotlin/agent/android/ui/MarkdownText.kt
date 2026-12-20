package agent.android.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Lightweight Markdown renderer for assistant replies: headings, bullet and
 * numbered lists, fenced code blocks (monospace card, horizontally scrollable),
 * inline code, bold, italic and links. No third-party dependency, tuned for
 * chat bubble width on a phone.
 */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    val blocks = rememberMarkdownBlocks(text)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Code -> Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Text(
                        text = block.code,
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                is MdBlock.Heading -> Text(
                    text = rememberInline(block.text, MaterialTheme.colorScheme, color, MaterialTheme.colorScheme.surfaceContainerHighest),
                    style = when (block.level) {
                        1 -> MaterialTheme.typography.titleMedium
                        2 -> MaterialTheme.typography.titleSmall
                        else -> MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                    },
                    color = color,
                )
                is MdBlock.Bullet -> Row(modifier = Modifier.padding(start = 2.dp)) {
                    Text(
                        text = if (block.ordered) "${block.index}." else "•",
                        modifier = Modifier.widthIn(min = 20.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = rememberInline(block.text, MaterialTheme.colorScheme, color, MaterialTheme.colorScheme.surfaceContainerHighest),
                        style = MaterialTheme.typography.bodyMedium,
                        color = color,
                    )
                }
                is MdBlock.Table -> Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Text(
                        text = block.lines,
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = color,
                    )
                }
                is MdBlock.Paragraph -> Text(
                    text = rememberInline(block.text, MaterialTheme.colorScheme, color, MaterialTheme.colorScheme.surfaceContainerHighest),
                    style = MaterialTheme.typography.bodyMedium,
                    color = color,
                )
            }
        }
    }
}

sealed interface MdBlock {
    data class Paragraph(val text: String) : MdBlock
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Bullet(val text: String, val ordered: Boolean, val index: Int) : MdBlock
    data class Code(val code: String) : MdBlock
    data class Table(val lines: String) : MdBlock
}

@Composable
private fun rememberMarkdownBlocks(text: String): List<MdBlock> {
    val key = text
    return androidx.compose.runtime.remember(key) { parseMarkdown(key) }
}

@Composable
private fun rememberInline(text: String, scheme: androidx.compose.material3.ColorScheme, base: Color, codeBg: Color): AnnotatedString {
    return androidx.compose.runtime.remember(text, base) { inlineMarkdown(text, scheme.primary, codeBg) }
}

/** Splits markdown into renderable blocks (pure, testable in unit tests if needed). */
fun parseMarkdown(text: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val lines = text.replace("\r\n", "\n").split("\n")
    val para = StringBuilder()
    fun flushPara() {
        if (para.isNotBlank()) out += MdBlock.Paragraph(para.toString().trim())
        para.setLength(0)
    }
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        when {
            trimmed.startsWith("```") -> {
                flushPara()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i])
                    i++
                }
                out += MdBlock.Code(code.toString())
            }
            trimmed.isEmpty() -> flushPara()
            trimmed.startsWith("#") -> {
                flushPara()
                val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 3)
                out += MdBlock.Heading(level, trimmed.drop(level).trim())
            }
            trimmed.startsWith("|") && trimmed.endsWith("|") -> {
                flushPara()
                val table = StringBuilder()
                while (i < lines.size && lines[i].trim().startsWith("|")) {
                    if (table.isNotEmpty()) table.append('\n')
                    table.append(lines[i].trim())
                    i++
                }
                i--
                out += MdBlock.Table(table.toString())
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ") -> {
                flushPara()
                out += MdBlock.Bullet(trimmed.drop(2).trim(), ordered = false, index = 0)
            }
            Regex("^\\d+[.)]\\s+").containsMatchIn(trimmed) -> {
                flushPara()
                val num = trimmed.takeWhile { it.isDigit() }.toIntOrNull() ?: 1
                out += MdBlock.Bullet(trimmed.replaceFirst(Regex("^\\d+[.)]\\s+"), ""), ordered = true, index = num)
            }
            else -> {
                if (para.isNotEmpty()) para.append('\n')
                para.append(trimmed)
            }
        }
        i++
    }
    flushPara()
    return out
}

/** Inline spans: `code`, **bold**, *italic*, [text](url). */
fun inlineMarkdown(text: String, primary: Color, codeBg: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    val plain = StringBuilder()
    fun flush() {
        if (plain.isNotEmpty()) { append(plain.toString()); plain.setLength(0) }
    }
    while (i < text.length) {
        val c = text[i]
        when {
            c == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end > i) {
                    flush()
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 13.sp)) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                } else { plain.append(c); i++ }
            }
            c == '*' && i + 1 < text.length && text[i + 1] == '*' -> {
                val end = text.indexOf("**", i + 2)
                if (end > i + 1) {
                    flush()
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(i + 2, end)) }
                    i = end + 2
                } else { plain.append(c); i++ }
            }
            c == '*' && i + 1 < text.length && !text[i + 1].isWhitespace() -> {
                val end = text.indexOf('*', i + 1)
                if (end > i + 1) {
                    flush()
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(text.substring(i + 1, end)) }
                    i = end + 1
                } else { plain.append(c); i++ }
            }
            c == '[' -> {
                val close = text.indexOf(']', i + 1)
                if (close > i && close + 1 < text.length && text[close + 1] == '(') {
                    val end = text.indexOf(')', close + 2)
                    if (end > close) {
                        flush()
                        withStyle(SpanStyle(color = primary, fontWeight = FontWeight.Medium)) {
                            append(text.substring(i + 1, close))
                        }
                        i = end + 1
                    } else { plain.append(c); i++ }
                } else { plain.append(c); i++ }
            }
            else -> { plain.append(c); i++ }
        }
    }
    flush()
}
