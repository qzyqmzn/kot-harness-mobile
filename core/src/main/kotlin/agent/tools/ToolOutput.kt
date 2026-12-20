package agent.tools

import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * OpenCode-style tool output limiting (`tool-output.ts`): every tool output is
 * capped at 2000 lines / 50 KiB. When the output is larger, the full text is
 * written under `<workspace>/.agent-tmp/tool-output/` and the model receives
 * the head, the tail, and the saved path so it can read the rest with `read`
 * or `grep` instead of drowning in one giant result.
 */
object ToolOutput {
    const val MAX_LINES = 2000
    const val MAX_CHARS = 50 * 1024
    private val seq = AtomicInteger()

    private fun sanitize(name: String): String =
        name.replace(Regex("[^A-Za-z0-9_.-]"), "_").ifBlank { "tool" }.take(40)

    private fun saveFull(output: String, toolName: String): String? = try {
        val ws = FileToolsWorkspace.workspace
        val dir = File(ws.root.toFile(), ".agent-tmp/tool-output").apply { mkdirs() }
        val file = File(dir, "${sanitize(toolName)}_${System.currentTimeMillis()}_${seq.incrementAndGet()}.txt")
        file.writeText(output)
        ".agent-tmp/tool-output/${file.name}"
    } catch (_: Exception) {
        null
    }

    fun truncate(output: String, toolName: String = "tool"): String {
        val overChars = output.length > MAX_CHARS
        val lines = output.split('\n')
        val overLines = lines.size > MAX_LINES
        if (!overChars && !overLines) return output

        var kept = output
        if (overLines) {
            val half = MAX_LINES / 2
            val omitted = lines.size - half * 2
            kept = lines.take(half).joinToString("\n") +
                "\n...[$omitted lines omitted]...\n" +
                lines.takeLast(half).joinToString("\n")
        }
        if (kept.length > MAX_CHARS) {
            val half = MAX_CHARS / 2
            val omitted = kept.length - half * 2
            kept = kept.take(half) +
                "\n...[$omitted characters omitted]...\n" +
                kept.takeLast(half)
        }
        val saved = saveFull(output, toolName)
        return buildString {
            append(kept)
            append("\n[Output truncated")
            if (overLines) append(": ${lines.size} lines (limit $MAX_LINES)")
            if (overChars) append(if (overLines) ", " else ": ").append("${output.length} chars (limit $MAX_CHARS)")
            append(". ")
            if (saved != null) append("Full output saved to: $saved")
            else append("Full output could not be saved")
            append("]")
        }
    }
}
