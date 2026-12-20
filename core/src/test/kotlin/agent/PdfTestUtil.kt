package agent

/** Builds tiny ASCII-only one-page PDFs for tests (Helvetica text lines). */
object PdfTestUtil {
    fun page(vararg lines: String): ByteArray {
        val content = buildString {
            append("BT\n")
            var y = 720
            for (line in lines) {
                val esc = line.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
                append("/F1 12 Tf 72 ").append(y).append(" Td (").append(esc).append(") Tj\n")
                y -= 24
            }
            append("ET")
        }
        val objs = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
            "<< /Length ${content.length} >>\nstream\n$content\nendstream",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        )
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = IntArray(objs.size + 1)
        for ((i, body) in objs.withIndex()) {
            offsets[i + 1] = sb.length
            sb.append("${i + 1} 0 obj\n$body\nendobj\n")
        }
        val xref = sb.length
        sb.append("xref\n0 ${objs.size + 1}\n0000000000 65535 f \n")
        for (i in 1..objs.size) sb.append(String.format("%010d 00000 n \n", offsets[i]))
        sb.append("trailer\n<< /Size ${objs.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }
}
