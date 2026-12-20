package agent.tools

import agent.media.Mime
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.writeText

/** Bound per run via [FileToolsWorkspace.bind]. */
object FileToolsWorkspace {
    lateinit var workspace: Workspace
}

private fun ws(): Workspace = FileToolsWorkspace.workspace

private const val MAX_READ_BYTES = 400_000L

/** Per-page limits mirroring OpenCode `tool/plugin/read.ts`: 2000 lines / 50 KiB / 2000 chars per line. */
private const val MAX_READ_PAGE_CHARS = 50 * 1024
private const val MAX_LINE_CHARS = 2000

@Tool("list_directory")
@LLMDescription("List files and directories under a workspace path. Entries are returned one per line as workspace-relative paths.")
fun listDirectory(
    @LLMDescription("Directory path relative to the workspace root (default: current directory)") path: String = ".",
    @LLMDescription("How many levels deep to recurse, 1-5 (default 1)") depth: Int = 1,
): List<String> {
    require(depth in 1..5) { "depth must be 1..5" }
    val root = ws().resolve(path)
    require(root.exists()) { "Path does not exist: $path" }
    require(root.isDirectory()) { "Not a directory: $path" }
    val out = mutableListOf<String>()
    fun walk(current: Path, level: Int) {
        if (level > depth) return
        current.listDirectoryEntries().forEach { entry ->
            out += entry.relativeTo(ws().root).toString()
            if (entry.isDirectory() && level < depth) walk(entry, level + 1)
        }
    }
    walk(root, 1)
    return out.sorted()
}

/**
 * OpenCode-style `read`: numbered lines, offset/limit window.
 * Output keeps the `<file> ... </file>` wrapper and `NNNNN| ` line prefixes.
 */
@Tool("read")
@LLMDescription("Read the contents of a text file. Each line is prefixed by its 1-based line number as `NNNNN| <content>`; the prefix is for reference and is not part of the file. Use offset and limit to page through large files: prefer one larger read over many small slices, and use grep to find specific content. Each call returns at most 2000 lines / 50 KB; lines longer than 2000 characters are clipped with a notice.")
fun read(
    @LLMDescription("File path relative to the workspace root") path: String,
    @LLMDescription("Line number to start reading from, 1-based (default 1)") offset: Int = 1,
    @LLMDescription("Maximum number of lines to read (default 2000, max 5000)") limit: Int = 2000,
): String {
    val file = ws().resolve(path)
    require(file.exists()) { "File does not exist: $path" }
    require(file.isRegularFile()) { "Not a regular file: $path" }
    require(file.toFile().length() <= MAX_READ_BYTES) { "File too large to read as text: $path" }
    // Permission layer: read is allowed by default, but rules like `read *.env → ask` still apply.
    Approvals.check("read", path)
    // OpenCode-style binary refusal: no NUL bytes and no media signature in the head.
    val head = ByteArray(8192)
    val n = file.toFile().inputStream().use { it.read(head) }
    val sample = if (n > 0) head.copyOf(n) else ByteArray(0)
    require(sample.none { it == 0.toByte() } && Mime.detectMedia(sample) == null) {
        "无法按文本读取二进制文件：$path（Excel 用 read_xlsx，Word 用 read_docx；图片/PDF 用附件发送）"
    }
    val lines = file.readText().lines()
    val start = (offset.coerceAtLeast(1) - 1).coerceAtMost(lines.size)
    val end = minOf(lines.size, start + limit.coerceIn(1, 5000))
    val sb = StringBuilder()
    sb.append("<file>\n").append(path).append("\n</file>\n")
    var used = 0
    var i = start
    while (i < end) {
        val raw = lines[i]
        val shown = if (raw.length > MAX_LINE_CHARS) {
            raw.take(MAX_LINE_CHARS) + " ... [line truncated: ${raw.length} chars]"
        } else raw
        val row = String.format(Locale.ROOT, "%05d| %s\n", i + 1, shown)
        // Always return at least one line even if it alone is near the page cap.
        if (i > start && used + row.length > MAX_READ_PAGE_CHARS) break
        sb.append(row)
        used += row.length
        i++
    }
    if (i < lines.size) {
        sb.append("(File has more lines. Use offset=${i + 1} to read beyond line $i)\n")
    }
    return sb.toString()
}

@Tool("write")
@LLMDescription("Write a file to the workspace, overwriting it if it exists. Missing parent directories are created automatically. Use this to create new files or replace content completely; for partial changes to existing files use edit instead.")
fun write(
    @LLMDescription("File path relative to the workspace root") path: String,
    @LLMDescription("Full file content to write") content: String,
): String {
    Approvals.check("write", path)
    val file = ws().resolve(path)
    file.parent?.createDirectories()
    file.writeText(content)
    return "wrote ${content.length} chars to $path"
}

/**
 * OpenCode-style `edit`: exact string replacement. When [replaceAll] is
 * false the target text must occur exactly once, otherwise the edit fails and
 * nothing is written (fail closed, same rule as OpenCode's edit tool).
 */
@Tool("edit")
@LLMDescription("Edit an existing text file by replacing exact text: oldString is replaced with newString and the two must differ. By default oldString must occur exactly once in the file, otherwise the edit fails and nothing is written; include more surrounding context to make it unique or set replaceAll=true to replace every occurrence. Read the file first.")
fun edit(
    @LLMDescription("File path relative to the workspace root") path: String,
    @LLMDescription("Exact text to find and replace") oldString: String,
    @LLMDescription("Text to replace oldString with (must differ from oldString)") newString: String,
    @LLMDescription("Replace every occurrence of oldString. When false (default) oldString must match exactly once.") replaceAll: Boolean = false,
): String {
    Approvals.check("edit", path)
    require(oldString.isNotEmpty()) { "oldString must not be empty" }
    require(oldString != newString) { "oldString and newString must differ" }
    val file = ws().resolve(path)
    require(file.exists()) { "File does not exist: $path" }
    require(file.isRegularFile()) { "Not a regular file: $path" }
    val content = file.readText()
    val count = countOccurrences(content, oldString)
    require(count > 0) { "oldString not found in $path" }
    require(count == 1 || replaceAll) {
        "Found $count matches of oldString in $path. Provide a larger unique string or set replaceAll=true."
    }
    val updated = if (replaceAll) content.replace(oldString, newString) else content.replaceFirst(oldString, newString)
    file.writeText(updated)
    return "edited $path ($count replacement${if (count == 1) "" else "s"})"
}

private fun countOccurrences(text: String, needle: String): Int {
    var count = 0
    var idx = text.indexOf(needle)
    while (idx >= 0) {
        count++
        idx = text.indexOf(needle, idx + needle.length)
    }
    return count
}

/** OpenCode-style `glob`: relative file paths matching a glob pattern. */
@Tool("glob")
@LLMDescription("Search file paths using a glob pattern (examples: \"**/*.txt\", \"reports/*.md\"). Returns matching workspace-relative paths, sorted.")
fun glob(
    @LLMDescription("Glob pattern to match file paths against") pattern: String,
    @LLMDescription("Directory to search, relative to the workspace root (default: current directory)") path: String = ".",
    @LLMDescription("Maximum number of matches to return (default 500)") limit: Int = 500,
): List<String> {
    require(pattern.isNotBlank()) { "pattern must not be empty" }
    val base = ws().resolve(path)
    require(base.exists()) { "Path does not exist: $path" }
    val regex = globToRegex(pattern)
    val out = mutableListOf<String>()
    Files.walk(base).use { stream ->
        stream.filter { Files.isRegularFile(it) }.forEach { file ->
            val rel = base.relativize(file).toString().replace('\\', '/')
            if (regex.matches(rel) || (pattern.none { it == '/' } && regex.matches(file.fileName.toString()))) {
                out += file.relativeTo(ws().root).toString().replace('\\', '/')
            }
        }
    }
    return out.sorted().take(limit.coerceIn(1, 5000))
}

private fun globToRegex(pattern: String): Regex {
    val sb = StringBuilder("^")
    var i = 0
    val p = pattern.replace('\\', '/')
    while (i < p.length) {
        val c = p[i]
        when {
            c == '*' && i + 1 < p.length && p[i + 1] == '*' -> {
                sb.append(".*"); i += 2
            }
            c == '*' -> sb.append("[^/]*")
            c == '?' -> sb.append("[^/]")
            c == '[' -> {
                val close = p.indexOf(']', i + 1)
                if (close > i) { sb.append(p.substring(i, close + 1)); i = close }
                else sb.append("\\[")
            }
            c in ".()+|^$@%{}" -> sb.append('\\').append(c)
            else -> sb.append(c)
        }
        i++
    }
    sb.append("$")
    return Regex(sb.toString())
}

/** OpenCode-style `grep`: regex content search across workspace files. */
@Tool("grep")
@LLMDescription("Search file contents in the workspace with a regular expression (or literal text). Returns matching lines as `path:line: text`.")
fun grep(
    @LLMDescription("Regular expression (or literal text when literal=true) to match in file contents") pattern: String,
    @LLMDescription("File or directory to search, relative to the workspace root (default: current directory)") path: String = ".",
    @LLMDescription("Optional glob pattern to filter files (for example \"*.txt\" or \"*.{md,kt}\")") include: String = "",
    @LLMDescription("Use case-sensitive matching (default true)") caseSensitive: Boolean = true,
    @LLMDescription("Treat pattern as exact literal text instead of a regular expression (default false)") literal: Boolean = false,
    @LLMDescription("Maximum number of matching lines to return (default 200)") limit: Int = 200,
): String {
    require(pattern.isNotEmpty()) { "pattern must not be empty" }
    val regex = try {
        val raw = if (literal) Regex.escape(pattern) else pattern
        val opts = if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        Regex(raw, opts)
    } catch (e: Exception) { throw IllegalArgumentException("invalid regex: ${e.message}") }
    val base = ws().resolve(path)
    require(base.exists()) { "Path does not exist: $path" }
    val max = limit.coerceIn(1, 2000)
    val includeRegex = include.takeIf { it.isNotBlank() }?.let { globToRegex(it) }
    val results = mutableListOf<String>()
    Files.walk(base).use { stream ->
        stream.filter { Files.isRegularFile(it) }.forEach { file ->
            if (results.size >= max) return@forEach
            val rel = base.relativize(file).toString().replace('\\', '/')
            if (includeRegex != null && !includeRegex.matches(rel)) return@forEach
            if (file.toFile().length() > MAX_READ_BYTES) return@forEach
            val text = try { file.readText() } catch (_: Exception) { return@forEach }
            text.lines().forEachIndexed { idx, line ->
                if (results.size < max && regex.containsMatchIn(line)) {
                    results += "${file.relativeTo(ws().root).toString().replace('\\', '/')}:${idx + 1}: $line"
                }
            }
        }
    }
    return if (results.isEmpty()) "No matches found." else results.joinToString("\n")
}
