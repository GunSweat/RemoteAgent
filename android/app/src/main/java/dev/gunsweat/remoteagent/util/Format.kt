package dev.gunsweat.remoteagent.util

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

object Format {
    fun projectName(path: String): String {
        val clean = path.trimEnd('/', '\\')
        if (clean.isEmpty()) return "/"
        return clean.substringAfterLast('/').substringAfterLast('\\').ifEmpty { clean }
    }

    fun relativeTime(timestamp: Long, now: Long = System.currentTimeMillis()): String {
        if (timestamp <= 0) return ""
        val diff = now - timestamp
        if (diff < 0) return "now"
        val sec = diff / 1000
        return when {
            sec < 45 -> "just now"
            sec < 90 -> "1m"
            sec < 3600 -> "${sec / 60}m"
            sec < 5400 -> "1h"
            sec < 86_400 -> "${sec / 3600}h"
            sec < 129_600 -> "1d"
            sec < 2_592_000 -> "${sec / 86_400}d"
            sec < 3_888_000 -> "1mo"
            sec < 31_536_000 -> "${sec / 2_592_000}mo"
            else -> "${sec / 31_536_000}y"
        }
    }

    fun duration(ms: Long): String = when {
        ms < 1000 -> "${ms.coerceAtLeast(0)}ms"
        ms < 60_000 -> String.format(Locale.US, "%.1fs", ms / 1000.0)
        else -> "${ms / 60_000}m ${(ms % 60_000) / 1000}s"
    }

    fun cost(value: Double): String = when {
        value <= 0.0 -> ""
        value < 0.01 -> String.format(Locale.US, "$%.4f", value)
        value < 1.0 -> String.format(Locale.US, "$%.3f", value)
        else -> String.format(Locale.US, "$%.2f", value)
    }

    fun compactTokens(value: Long): String = when {
        value >= 1_000_000 -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
        value >= 1_000 -> String.format(Locale.US, "%.1fk", value / 1_000.0)
        else -> value.toString()
    }

    fun bytes(value: Long): String = when {
        value >= 1_048_576 -> String.format(Locale.US, "%.1f MB", value / 1_048_576.0)
        value >= 1024 -> String.format(Locale.US, "%.1f KB", value / 1024.0)
        else -> "$value B"
    }

    fun number(value: Long): String = NumberFormat.getIntegerInstance(Locale.US).format(value)

    fun firstLine(text: String?, limit: Int = 96): String {
        val line = text.orEmpty().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (line.length > limit) line.take(limit - 1).trimEnd() + "…" else line
    }

    fun shortenPath(path: String, max: Int = 44): String {
        if (path.length <= max) return path
        val tail = path.takeLast(max - 12)
        return "…" + tail.substringAfter('/', tail)
    }

    fun initial(name: String): String = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
}

enum class DiffLineType { ADDED, REMOVED, HUNK, HEADER, CONTEXT }

data class DiffLine(val text: String, val type: DiffLineType)

object DiffParser {
    fun parse(patch: String): List<DiffLine> {
        val output = ArrayList<DiffLine>()
        for (raw in patch.replace("\r\n", "\n").split('\n')) {
            val type = when {
                raw.startsWith("@@") -> DiffLineType.HUNK
                raw.startsWith("diff ") || raw.startsWith("index ") || raw.startsWith("--- ") || raw.startsWith("+++ ") -> DiffLineType.HEADER
                raw.startsWith("+") -> DiffLineType.ADDED
                raw.startsWith("-") -> DiffLineType.REMOVED
                else -> DiffLineType.CONTEXT
            }
            output += DiffLine(raw, type)
        }
        while (output.isNotEmpty() && output.last().text.isEmpty() && output.last().type == DiffLineType.CONTEXT) {
            output.removeAt(output.lastIndex)
        }
        return output
    }
}
