package agent.media

/**
 * Magic-byte sniffing and text detection, ported from OpenCode's
 * `packages/core/src/mime.ts` (`detectMedia` / `isText`) in our own Kotlin:
 * attachments and `read` decide what a file is from its leading bytes instead
 * of trusting the extension. Office zip files are classified separately by
 * [DocumentText.sniffOffice].
 */
object Mime {
    const val PNG = "image/png"
    const val JPEG = "image/jpeg"
    const val GIF = "image/gif"
    const val BMP = "image/bmp"
    const val WEBP = "image/webp"
    const val PDF = "application/pdf"

    private fun startsWith(bytes: ByteArray, prefix: IntArray): Boolean {
        if (bytes.size < prefix.size) return false
        for (i in prefix.indices) if (bytes[i].toInt() and 0xFF != prefix[i]) return false
        return true
    }

    private fun ascii(bytes: ByteArray, start: Int, end: Int): String {
        if (bytes.size < end || start > end) return ""
        return String(bytes, start, end - start, Charsets.ISO_8859_1)
    }

    /** Recognizes PNG / JPEG / GIF / BMP / WebP / PDF from their signatures. */
    fun detectMedia(bytes: ByteArray): String? {
        if (startsWith(bytes, intArrayOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) return PNG
        if (startsWith(bytes, intArrayOf(0xFF, 0xD8, 0xFF))) return JPEG
        val sig = ascii(bytes, 0, 6)
        if (sig == "GIF87a" || sig == "GIF89a") return GIF
        if (bytes.size >= 18 && startsWith(bytes, intArrayOf(0x42, 0x4D))) {
            val pixels = le32(bytes, 10)
            val dib = le32(bytes, 14)
            // Pixels follow the 14-byte file header and a Windows or OS/2 DIB header.
            if (dib in intArrayOf(12, 16, 40, 52, 56, 64, 108, 124) && pixels >= 14 + dib) return BMP
        }
        if (startsWith(bytes, intArrayOf(0x25, 0x50, 0x44, 0x46, 0x2D))) return PDF
        if (bytes.size >= 12 && ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 12) == "WEBP") return WEBP
        return null
    }

    private fun le32(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or
            ((bytes[off + 1].toInt() and 0xFF) shl 8) or
            ((bytes[off + 2].toInt() and 0xFF) shl 16) or
            ((bytes[off + 3].toInt() and 0xFF) shl 24)

    /** Same rule as OpenCode: no NUL bytes, strict UTF-8, control bytes under 30%. */
    fun isText(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        if (bytes.any { it == 0.toByte() }) return false
        if (decodeUtf8Strict(bytes) == null) return false
        var controls = 0
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            if (v < 9 || (v in 14..31)) controls++
        }
        return controls.toDouble() / bytes.size <= 0.3
    }

    /** Extension-less [Upload.ImageBytes.format] value for a detected image mime. */
    fun imageFormat(mime: String): String = when (mime) {
        PNG -> "png"
        JPEG -> "jpg"
        GIF -> "gif"
        WEBP -> "webp"
        BMP -> "bmp"
        else -> ""
    }
}
