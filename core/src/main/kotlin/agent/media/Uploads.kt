package agent.media

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * One user-supplied attachment, resolved but not yet attached to a prompt.
 * Routing mirrors chat-app UX (dsh-Go style: images go as images, text goes
 * inline, PDFs go as file parts) instead of forcing the user to pick wire types.
 */
sealed interface Upload {
    data class ImageUrl(val url: String, val format: String, val fileName: String) : Upload
    data class ImageBytes(val bytes: ByteArray, val format: String, val fileName: String) : Upload
    data class DocBytes(val bytes: ByteArray, val format: String, val mimeType: String, val fileName: String) : Upload
    data class InlineText(val fileName: String, val text: String) : Upload
}

private val IMAGE_EXTS = mapOf(
    "png" to "png",
    "jpg" to "jpg",
    "jpeg" to "jpeg",
    "webp" to "webp",
    "gif" to "gif",
    "bmp" to "bmp",
)

/**
 * Known plain-text extensions. Unknown extensions are still sniffed: valid
 * UTF-8 without NUL bytes and almost no control characters goes inline as
 * text, so code/config/notes files don't need to be listed one by one.
 */
private val TEXT_EXTS = setOf(
    "txt", "text", "md", "markdown", "rst", "adoc", "org", "csv", "tsv", "json", "jsonl",
    "log", "xml", "html", "htm", "xhtml", "css", "scss", "sass", "less", "svg",
    "yaml", "yml", "toml", "ini", "cfg", "conf", "properties", "env", "gitignore",
    "gitattributes", "editorconfig", "dockerfile", "makefile", "cmake", "gradle", "groovy",
    "sh", "bash", "zsh", "fish", "bat", "cmd", "ps1", "sql", "graphql", "gql", "proto",
    "kt", "kts", "java", "scala", "groovy", "py", "pyi", "rb", "php", "js", "mjs", "cjs",
    "jsx", "ts", "tsx", "vue", "svelte", "go", "rs", "swift", "dart", "lua", "r", "m",
    "c", "h", "cc", "cpp", "cxx", "hpp", "hh", "cs", "fs", "vb", "pl", "pm", "ex", "exs",
    "erl", "hs", "clj", "elm", "zig", "nim", "asm", "s", "tex", "bib", "diff", "patch",
)

private const val PDF_MIME = "application/pdf"

const val MAX_BINARY_BYTES: Long = 10 * 1024 * 1024
const val MAX_INLINE_TEXT_CHARS: Int = 200_000

private fun extensionOf(name: String): String =
    name.substringAfterLast('.', "").lowercase()

private fun fileNameOf(pathOrUrl: String): String =
    pathOrUrl.substringAfterLast('/').substringAfterLast('\\').substringBefore('?')

/**
 * UTF-8 decode that rejects malformed bytes instead of substituting U+FFFD.
 * Used both for sniffing unknown extensions (with [isProbablyText]) and for
 * reading chosen text files.
 */
fun decodeUtf8Strict(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (_: Exception) {
    null
}

/** True when [bytes] look like UTF-8 text (OpenCode's `isText`: no NUL, strict UTF-8, low controls). */
fun isProbablyText(bytes: ByteArray): Boolean = Mime.isText(bytes)

private fun inlineOrThrow(name: String, text: String, maxTextChars: Int): Upload.InlineText {
    require(text.length <= maxTextChars) {
        "'$name' is ${text.length} chars (inline limit $maxTextChars); save it as PDF or split it"
    }
    return Upload.InlineText(name, text)
}

private fun unsupported(name: String): IllegalArgumentException = IllegalArgumentException(
    "unsupported file '$name': images (png/jpg/webp/gif/bmp), PDF, Word .docx, Excel .xlsx, " +
        "and any UTF-8 text/code file are supported; convert other binary formats to PDF or text first"
)

/**
 * Resolve one `--image`/`--file` argument.
 *
 * @param raw local path or (images only) http(s) URL.
 * @param kind "image" enforces image content; "file" auto-routes by extension/sniff.
 * @throws IllegalArgumentException with a user-facing reason when unusable.
 */
fun resolveUpload(
    raw: String,
    kind: String,
    maxBinaryBytes: Long = MAX_BINARY_BYTES,
    maxTextChars: Int = MAX_INLINE_TEXT_CHARS,
): Upload {
    if (raw.startsWith("http://") || raw.startsWith("https://")) {
        require(kind == "image") { "--file needs a local path; URLs are only supported via --image" }
        val name = fileNameOf(raw)
        val format = IMAGE_EXTS[extensionOf(name)]
            ?: throw IllegalArgumentException("unsupported image URL '$raw' (use png/jpg/jpeg/webp/gif)")
        return Upload.ImageUrl(raw, format, name.ifBlank { "image.$format" })
    }
    val file = File(raw)
    require(file.isFile) { "not a file: $raw" }
    val size = file.length()
    require(size <= maxBinaryBytes) {
        "file too large: ${file.name} is $size bytes (limit $maxBinaryBytes)"
    }
    val ext = extensionOf(file.name)
    if (kind == "image") {
        val format = IMAGE_EXTS[ext]
            ?: throw IllegalArgumentException("--image needs png/jpg/jpeg/webp/gif/bmp, got '${file.name}'")
        return Upload.ImageBytes(file.readBytes(), format, file.name)
    }
    IMAGE_EXTS[ext]?.let { format ->
        return Upload.ImageBytes(file.readBytes(), format, file.name)
    }
    if (ext == "pdf") {
        return Upload.DocBytes(file.readBytes(), "pdf", PDF_MIME, file.name)
    }
    val bytes = file.readBytes()
    // Magic bytes win over a missing or wrong extension (OpenCode Mime.detectMedia).
    when (val media = Mime.detectMedia(bytes)) {
        Mime.PNG, Mime.JPEG, Mime.GIF, Mime.BMP, Mime.WEBP ->
            return Upload.ImageBytes(bytes, Mime.imageFormat(media), file.name)
        Mime.PDF -> return Upload.DocBytes(bytes, "pdf", PDF_MIME, file.name)
    }
    if (ext in TEXT_EXTS || Mime.isText(bytes)) {
        val text = decodeUtf8Strict(bytes) ?: bytes.toString(Charsets.UTF_8)
        return inlineOrThrow(file.name, text, maxTextChars)
    }
    throw unsupported(file.name)
}

/**
 * Same routing as [resolveUpload], but from bytes already in memory
 * (Android content picker / camera gives us bytes, not paths).
 */
fun fromBytes(
    fileName: String,
    bytes: ByteArray,
    maxTextChars: Int = MAX_INLINE_TEXT_CHARS,
): Upload {
    require(bytes.size <= MAX_BINARY_BYTES) {
        "file too large: $fileName is ${bytes.size} bytes (limit $MAX_BINARY_BYTES)"
    }
    val ext = extensionOf(fileName)
    IMAGE_EXTS[ext]?.let { format -> return Upload.ImageBytes(bytes, format, fileName) }
    if (ext == "pdf") return Upload.DocBytes(bytes, "pdf", PDF_MIME, fileName)
    // Magic bytes win over a missing or wrong extension (OpenCode Mime.detectMedia).
    when (val media = Mime.detectMedia(bytes)) {
        Mime.PNG, Mime.JPEG, Mime.GIF, Mime.BMP, Mime.WEBP ->
            return Upload.ImageBytes(bytes, Mime.imageFormat(media), fileName)
        Mime.PDF -> return Upload.DocBytes(bytes, "pdf", PDF_MIME, fileName)
    }
    if (ext in TEXT_EXTS || Mime.isText(bytes)) {
        val text = decodeUtf8Strict(bytes) ?: bytes.toString(Charsets.UTF_8)
        return inlineOrThrow(fileName, text, maxTextChars)
    }
    throw unsupported(fileName)
}
