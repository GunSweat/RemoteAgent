package dev.gunsweat.remoteagent.util

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val language: String, val code: String) : MdBlock
    data class ListBlock(val ordered: Boolean, val items: List<MdListItem>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
}

data class MdListItem(
    val level: Int,
    val number: Int?,
    val text: String,
    val checked: Boolean? = null,
)

/**
 * A small, allocation-light Markdown parser tuned for assistant output.
 * It favors predictable behavior on partial/streaming text over strict CommonMark compliance.
 */
object MarkdownParser {
    private val headingRegex = Regex("""^\s{0,3}(#{1,6})\s+(.*?)\s*#*\s*$""")
    private val ruleRegex = Regex("""^\s{0,3}([-*_])(\s*\1){2,}\s*$""")
    private val fenceRegex = Regex("""^\s{0,3}(```+|~~~+)\s*([^\s`]*).*$""")
    private val listRegex = Regex("""^(\s*)([-*+]|\d+[.)])\s+(.*)$""")
    private val tableSeparatorRegex = Regex("""^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)+\|?\s*$""")
    private val taskRegex = Regex("""^\[([ xX])]\s+(.*)$""")

    fun parse(markdown: String): List<MdBlock> {
        if (markdown.isBlank()) return emptyList()
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = ArrayList<MdBlock>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) {
                i++
                continue
            }

            val fence = fenceRegex.matchEntire(line)
            if (fence != null) {
                val marker = fence.groupValues[1]
                val language = fence.groupValues[2].trim().trimStart('.')
                val code = StringBuilder()
                i++
                while (i < lines.size) {
                    val candidate = lines[i]
                    if (candidate.trimStart().startsWith(marker.take(3)) && candidate.trim().all { it == marker[0] }) {
                        i++
                        break
                    }
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(candidate)
                    i++
                }
                blocks += MdBlock.Code(language, code.toString().trimEnd('\n'))
                continue
            }

            val heading = headingRegex.matchEntire(line)
            if (heading != null) {
                blocks += MdBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim())
                i++
                continue
            }

            if (ruleRegex.matches(line)) {
                blocks += MdBlock.Rule
                i++
                continue
            }

            if (line.trimStart().startsWith(">")) {
                val quote = StringBuilder()
                while (i < lines.size && (lines[i].trimStart().startsWith(">") || (quote.isNotEmpty() && lines[i].isNotBlank() && !startsBlock(lines[i])))) {
                    val stripped = lines[i].trimStart().removePrefix(">").removePrefix(" ")
                    if (quote.isNotEmpty()) quote.append('\n')
                    quote.append(stripped)
                    i++
                }
                blocks += MdBlock.Quote(quote.toString().trim())
                continue
            }

            if (isTableStart(lines, i)) {
                val header = splitRow(lines[i])
                i += 2
                val rows = ArrayList<List<String>>()
                while (i < lines.size && lines[i].isNotBlank() && '|' in lines[i] && !fenceRegex.matches(lines[i])) {
                    rows += splitRow(lines[i])
                    i++
                }
                blocks += MdBlock.Table(header, rows)
                continue
            }

            val listMatch = listRegex.matchEntire(line)
            if (listMatch != null) {
                val ordered = listMatch.groupValues[2].first().isDigit()
                val items = ArrayList<MdListItem>()
                while (i < lines.size) {
                    val current = lines[i]
                    val match = listRegex.matchEntire(current)
                    if (match != null) {
                        val indent = match.groupValues[1].replace("\t", "  ").length
                        val marker = match.groupValues[2]
                        var text = match.groupValues[3].trim()
                        var checked: Boolean? = null
                        taskRegex.matchEntire(text)?.let { task ->
                            checked = task.groupValues[1].equals("x", ignoreCase = true)
                            text = task.groupValues[2]
                        }
                        items += MdListItem(
                            level = (indent / 2).coerceIn(0, 4),
                            number = marker.dropLast(1).toIntOrNull(),
                            text = text,
                            checked = checked,
                        )
                        i++
                    } else if (current.isNotBlank() && current.first().isWhitespace() && items.isNotEmpty() && !startsBlock(current)) {
                        val last = items.removeAt(items.lastIndex)
                        items += last.copy(text = last.text + " " + current.trim())
                        i++
                    } else {
                        break
                    }
                }
                blocks += MdBlock.ListBlock(ordered, items)
                continue
            }

            val paragraph = StringBuilder()
            while (i < lines.size && lines[i].isNotBlank() && (paragraph.isEmpty() || !startsBlock(lines[i]))) {
                if (paragraph.isNotEmpty()) paragraph.append('\n')
                paragraph.append(lines[i].trim())
                i++
            }
            blocks += MdBlock.Paragraph(paragraph.toString())
        }
        return blocks
    }

    private fun startsBlock(line: String): Boolean =
        fenceRegex.matches(line) || headingRegex.matches(line) || ruleRegex.matches(line) ||
            line.trimStart().startsWith(">") || listRegex.matches(line)

    private fun isTableStart(lines: List<String>, index: Int): Boolean {
        if (index + 1 >= lines.size) return false
        val header = lines[index]
        val separator = lines[index + 1]
        if ('|' !in header || !tableSeparatorRegex.matches(separator)) return false
        return splitRow(header).size >= 2
    }

    private fun splitRow(line: String): List<String> {
        var trimmed = line.trim()
        if (trimmed.startsWith("|")) trimmed = trimmed.drop(1)
        if (trimmed.endsWith("|")) trimmed = trimmed.dropLast(1)
        val cells = ArrayList<String>()
        val cell = StringBuilder()
        var inCode = false
        var escaped = false
        for (ch in trimmed) {
            when {
                escaped -> { cell.append(ch); escaped = false }
                ch == '\\' -> { cell.append(ch); escaped = true }
                ch == '`' -> { inCode = !inCode; cell.append(ch) }
                ch == '|' && !inCode -> { cells += cell.toString().trim(); cell.clear() }
                else -> cell.append(ch)
            }
        }
        cells += cell.toString().trim()
        return cells
    }
}
