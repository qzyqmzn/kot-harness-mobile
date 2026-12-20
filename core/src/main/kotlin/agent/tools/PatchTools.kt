package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import java.io.File

/**
 * Apply a unified diff (git style `--- a/file` / `+++ b/file` / `@@ -l,s +l,s @@`
 * hunks) to files in the workspace. Context and `-`/`+` lines must match the
 * current file content; if any hunk fails the whole patch is rejected without
 * writing partial changes.
 */
@Tool("patch")
@LLMDescription("Apply a unified diff to one or more workspace files. Format: `--- a/path`, `+++ b/path`, then `@@ -oldStart,oldCount +newStart,newCount @@` hunks with context lines, `-` removed lines and `+` added lines. All files are validated first; nothing is written if any hunk does not match. Use edit for a single exact replacement, patch for multi-line/multi-file diffs.")
fun applyPatch(
    @LLMDescription("Unified diff text") diff: String,
): String {
    require(diff.isNotBlank()) { "diff must not be empty" }
    val files = parseUnifiedDiff(diff)
    require(files.isNotEmpty()) { "no file sections found; expected --- / +++ headers and @@ hunks" }
    val prepared = mutableListOf<Triple<String, File, String>>()
    for (section in files) {
        val path = section.newPath.ifBlank { section.oldPath }
        val f = FileToolsWorkspace.workspace.resolve(path).toFile()
        require(f.exists()) { "File does not exist: $path (use write to create new files)" }
        require(f.isFile) { "Not a file: $path" }
        require(f.length() <= 2_000_000) { "File too large to patch: $path" }
        val before = f.readText()
        val after = applyHunks(before, section.hunks, path)
        Approvals.check("patch", path)
        prepared += Triple(path, f, after)
    }
    for ((path, f, after) in prepared) {
        f.parentFile?.mkdirs()
        f.writeText(after)
    }
    return prepared.joinToString("\n") { "patched ${it.first}" }
}

private data class DiffHunk(val oldStart: Int, val lines: List<String>)
private data class DiffFile(val oldPath: String, var newPath: String, val hunks: MutableList<DiffHunk> = mutableListOf())

private fun stripPrefix(p: String): String {
    val s = p.substringBefore('\t').trim()
    return when {
        s.startsWith("a/") || s.startsWith("b/") -> s.substring(2)
        s == "/dev/null" -> ""
        else -> s
    }
}

private fun parseUnifiedDiff(diff: String): List<DiffFile> {
    val out = mutableListOf<DiffFile>()
    var cur: DiffFile? = null
    var hunkStart = -1
    var hunkLines: MutableList<String>? = null
    fun flushHunk() {
        val h = hunkLines
        if (cur != null && h != null && hunkStart >= 0) {
            cur!!.hunks += DiffHunk(hunkStart, h.toList())
        }
        hunkLines = null
        hunkStart = -1
    }
    for (raw in diff.replace("\r\n", "\n").lines()) {
        when {
            raw.startsWith("--- ") -> {
                flushHunk()
                cur = DiffFile(oldPath = stripPrefix(raw.removePrefix("--- ")), newPath = "")
                out += cur!!
            }
            raw.startsWith("+++ ") -> {
                if (cur != null) cur!!.newPath = stripPrefix(raw.removePrefix("+++ "))
            }
            raw.startsWith("@@") -> {
                flushHunk()
                val m = Regex("@@\\s*-(\\d+)(?:,\\d+)?\\s+\\+(\\d+)(?:,\\d+)?\\s*@@").find(raw)
                hunkStart = m?.groupValues?.getOrNull(1)?.toIntOrNull() ?: continue
                hunkLines = mutableListOf()
            }
            hunkLines != null -> {
                if (raw.startsWith("\\ No newline")) continue
                val c = raw.firstOrNull() ?: ' '
                if (c == ' ' || c == '-' || c == '+') hunkLines!!.add(raw)
                else if (raw.isBlank()) hunkLines!!.add(" ")
            }
        }
    }
    flushHunk()
    return out.filter { it.hunks.isNotEmpty() }
}

private fun applyHunks(content: String, hunks: List<DiffHunk>, path: String): String {
    val lines = content.split('\n').toMutableList()
    var offset = 0
    for (hunk in hunks) {
        val oldSeq = mutableListOf<String>()
        val newSeq = mutableListOf<String>()
        for (l in hunk.lines) {
            when (l.firstOrNull() ?: ' ') {
                ' ' -> { oldSeq += l.removePrefix(" "); newSeq += l.removePrefix(" ") }
                '-' -> oldSeq += l.removePrefix("-")
                '+' -> newSeq += l.removePrefix("+")
            }
        }
        // Expected position derived from the old start line plus accumulated offset.
        val expected = (hunk.oldStart - 1 + offset).coerceIn(0, lines.size)
        var at = -1
        fun match(pos: Int): Boolean {
            if (pos < 0 || pos + oldSeq.size > lines.size) return false
            for (i in oldSeq.indices) if (lines[pos + i] != oldSeq[i]) return false
            return true
        }
        if (match(expected)) at = expected
        if (at < 0) {
            for (p in 0..(lines.size - oldSeq.size)) {
                if (match(p)) { at = p; break }
            }
        }
        require(at >= 0) { "patch did not apply to $path: hunk at line ${hunk.oldStart} does not match" }
        repeat(oldSeq.size) { lines.removeAt(at) }
        lines.addAll(at, newSeq)
        offset += newSeq.size - oldSeq.size
    }
    return lines.joinToString("\n")
}
