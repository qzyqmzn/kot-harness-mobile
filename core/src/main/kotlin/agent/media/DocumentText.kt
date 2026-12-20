package agent.media

import agent.tools.EXTRACT_SCRIPT
import agent.tools.runPyWithArgs

/** Extracted text of a document and the kind of parser that produced it. */
data class ExtractedDocument(val kind: String, val text: String)

/**
 * Document text extraction for chat attachments and workspace previews. All
 * parsing runs as a Python script in the device's Linux environment (Android:
 * Ubuntu PRoot with python-docx / openpyxl / pypdf; desktop tests: system
 * python) via [runPyWithArgs]; the app itself embeds no document libraries.
 */
object DocumentText {
    /**
     * Extracts text from [relativePath] (relative to the workspace root, which
     * is the Python cwd / `/workspace`). Returns null when no built-in parser
     * handles the format (binary; caller can hand the file to the agent), or
     * throws [IllegalArgumentException] with a readable reason when the file
     * looks like a supported type but is encrypted/corrupt.
     */
    fun extract(relativePath: String, maxChars: Int = 180_000): ExtractedDocument? {
        val out = runPyWithArgs(
            EXTRACT_SCRIPT,
            mapOf("path" to relativePath, "maxChars" to maxChars.toString()),
            timeoutSeconds = 300,
        )
        val lines = out.replace("\r\n", "\n").split("\n")
        val kindIdx = lines.indexOfFirst { it.startsWith("KIND:") }
        if (kindIdx >= 0) {
            val kind = lines[kindIdx].removePrefix("KIND:").trim()
            val body = lines.drop(kindIdx + 1).joinToString("\n").trim()
            return ExtractedDocument(kind, body.take(maxChars))
        }
        val err = lines.firstOrNull { it.startsWith("ERROR:") }
        if (err != null) throw IllegalArgumentException(err.removePrefix("ERROR:").trim())
        if (lines.any { it.trim() == "@@UNSUPPORTED@@" }) return null
        throw IllegalArgumentException(out.take(400).ifBlank { "文件解析失败" })
    }
}
