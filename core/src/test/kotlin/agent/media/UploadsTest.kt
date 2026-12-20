package agent.media

import agent.tools.FileToolsWorkspace
import agent.tools.Python
import agent.tools.Workspace
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Files

class UploadsTest {

    @Test
    fun `image url resolves with format and filename`() {
        val up = resolveUpload("https://example.com/photos/cat.PNG?x=1", "image")
        assertEquals(Upload.ImageUrl("https://example.com/photos/cat.PNG?x=1", "png", "cat.PNG"), up)
    }

    @Test
    fun `file mode rejects urls`() {
        val err = assertThrows<IllegalArgumentException> {
            resolveUpload("https://example.com/a.png", "file")
        }
        assertTrue(err.message!!.contains("--image"))
    }

    @Test
    fun `local image bytes resolve by extension`(@TempDir dir: File) {
        val f = File(dir, "shot.webp")
        f.writeBytes(ByteArray(16) { it.toByte() })
        val up = resolveUpload(f.absolutePath, "file")
        assertTrue(up is Upload.ImageBytes)
        assertEquals("webp", (up as Upload.ImageBytes).format)
    }

    @Test
    fun `text file inlines with content`(@TempDir dir: File) {
        val f = File(dir, "notes.md")
        f.writeText("# hi\nbody", Charsets.UTF_8)
        val up = resolveUpload(f.absolutePath, "file")
        assertTrue(up is Upload.InlineText)
        assertTrue((up as Upload.InlineText).text.contains("# hi"))
    }

    @Test
    fun `pdf goes as file part when resolved by path`(@TempDir dir: File) {
        val f = File(dir, "a.pdf")
        f.writeBytes(ByteArray(8))
        val up = resolveUpload(f.absolutePath, "file")
        assertTrue(up is Upload.DocBytes)
        up as Upload.DocBytes
        assertEquals("application/pdf", up.mimeType)
        assertEquals("pdf", up.format)
        assertEquals("a.pdf", up.fileName)
    }

    @Test
    fun `unsupported extension explains what works`(@TempDir dir: File) {
        val f = File(dir, "a.zip")
        f.writeBytes(ByteArray(4))
        val err = assertThrows<IllegalArgumentException> {
            resolveUpload(f.absolutePath, "file")
        }
        assertTrue(err.message!!.contains("unsupported file"))
    }

    @Test
    fun `unknown extension with plain utf8 text is inlined`() {
        val up = fromBytes("Main.kt", "fun main() = println(\"hi\")".toByteArray())
        assertTrue(up is Upload.InlineText)
        assertEquals("fun main() = println(\"hi\")", (up as Upload.InlineText).text)
        val notes = fromBytes("notes.weird", "第一行\nsecond line\n".toByteArray())
        assertTrue(notes is Upload.InlineText && notes.text.contains("第一行"))
        val code = fromBytes("weird.xyz", "c = a + b; // comments and tabs\tok\n".toByteArray())
        assertTrue(code is Upload.InlineText)
    }

    @Test
    fun `binary bytes with nul are rejected with helpful message`() {
        val err = assertThrows<IllegalArgumentException> {
            fromBytes("blob.bin", byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 0, 1, 2, 3))
        }
        assertTrue(err.message!!.contains("Word .docx"))
    }

    @Test
    fun `more code extensions are recognized`() {
        for ((name, body) in listOf(
            "app.c" to "int main(){return 0;}",
            "index.html" to "<h1>Hello</h1>",
            "build.gradle.kts" to "plugins { }",
            "run.ps1" to "Write-Output hi",
            "data.tsv" to "a\tb\n1\t2\n",
        )) {
            val up = fromBytes(name, body.toByteArray())
            assertTrue(up is Upload.InlineText, name)
        }
    }

    @Test
    fun `oversize inline text fails clearly and binary bytes fail`() {
        val err = assertThrows<IllegalArgumentException> {
            fromBytes("big.txt", "a".repeat(50).toByteArray(), maxTextChars = 10)
        }
        assertTrue(err.message!!.contains("inline limit"))
        assertThrows<IllegalArgumentException> {
            fromBytes("x.bin", ByteArray(32))
        }
    }

    @Test
    fun `python extractor reads docx xlsx pptx pdf and text`() {
        val dir = Files.createTempDirectory("extract")
        FileToolsWorkspace.workspace = Workspace(dir)
        try {
            // Create real docx + xlsx (with formula & second sheet) via the Python runtime.
            Python.runScript(
                """
                from docx import Document
                d = Document(); d.add_paragraph("Q1 answer 42")
                t = d.add_table(rows=1, cols=2)
                t.rows[0].cells[0].text = "A"; t.rows[0].cells[1].text = "B"
                d.save("hw.docx")
                from openpyxl import Workbook
                wb = Workbook(); s = wb.active; s.title = "Calc"
                s.append(["a", 2]); s.append(["double", "=SUM(B1:B1)*2"])
                wb.save("calc.xlsx")
                """.trimIndent()
            )
            val docx = DocumentText.extract("hw.docx")!!
            assertEquals("docx", docx.kind)
            assertTrue(docx.text.contains("Q1 answer 42"), docx.text)
            assertTrue(docx.text.contains("A | B"), docx.text)

            val xlsx = DocumentText.extract("calc.xlsx")!!
            assertEquals("xlsx", xlsx.kind)
            assertTrue(xlsx.text.contains("## Sheet: Calc"), xlsx.text)
            assertTrue(xlsx.text.contains("double | 4"), xlsx.text) // formula evaluated, no cached value

            // OOXML is content-sniffed: a mislabeled copy still extracts.
            val mislabeled = File(dir.toFile(), "attachment.dat")
            File(dir.toFile(), "calc.xlsx").copyTo(mislabeled)
            val sniffed = DocumentText.extract("attachment.dat")!!
            assertEquals("xlsx", sniffed.kind)
            assertTrue(sniffed.text.contains("## Sheet: Calc"), sniffed.text)

            // PowerPoint: zip slide XML in slide order.
            val pptx = File(dir.toFile(), "deck.pptx")
            java.util.zip.ZipOutputStream(pptx.outputStream()).use { z ->
                fun put(name: String, body: String) {
                    z.putNextEntry(java.util.zip.ZipEntry(name)); z.write(body.toByteArray()); z.closeEntry()
                }
                put("ppt/presentation.xml", "<p:presentation/>")
                put("ppt/slides/slide2.xml", "<p:sld><a:t>Second &amp; last</a:t></p:sld>")
                put("ppt/slides/slide1.xml", "<p:sld><a:t>Hello</a:t><a:t>World</a:t></p:sld>")
            }
            val p = DocumentText.extract("deck.pptx")!!
            assertEquals("pptx", p.kind)
            assertTrue(p.text.indexOf("Hello") in 0 until p.text.indexOf("Second & last"), p.text)

            // PDF via pypdf.
            File(dir.toFile(), "sample.pdf").writeBytes(agent.PdfTestUtil.page("PDF secret marker"))
            val pdf = DocumentText.extract("sample.pdf")!!
            assertEquals("pdf", pdf.kind)
            assertTrue(pdf.text.contains("PDF secret marker"), pdf.text)

            // Plain UTF-8 text with unknown extension.
            File(dir.toFile(), "weird.xyz").writeText("hello from xyz text")
            val txt = DocumentText.extract("weird.xyz")!!
            assertEquals("text", txt.kind)
            assertTrue(txt.text.contains("hello from xyz text"))

            // SQL / Markdown / logs: any extension, content is what matters.
            File(dir.toFile(), "schema.sql").writeText("CREATE TABLE t (id INTEGER);\nSELECT * FROM t;")
            assertTrue(DocumentText.extract("schema.sql")!!.text.contains("CREATE TABLE t"))
            File(dir.toFile(), "README.md").writeText("# 标题\n\n正文 `code`")
            assertTrue(DocumentText.extract("README.md")!!.text.contains("# 标题"))

            // Non-UTF-8 Chinese text (GBK from Windows editors) and UTF-16 BOM text.
            File(dir.toFile(), "gbk.txt").writeBytes("中文 GBK 文本：你好".toByteArray(charset("GBK")))
            val gbk = DocumentText.extract("gbk.txt")
            assertTrue(gbk != null && gbk.text.contains("你好"), gbk?.text ?: "null")
            File(dir.toFile(), "utf16.txt").writeBytes(
                byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "UTF-16 文本 hello".toByteArray(charset("UTF-16LE"))
            )
            val u16 = DocumentText.extract("utf16.txt")
            assertTrue(u16 != null && u16.text.contains("UTF-16 文本"), u16?.text ?: "null")

            // HTML is stripped to readable text (scripts/styles dropped).
            File(dir.toFile(), "page.html").writeText(
                "<html><head><title>T</title><style>p{color:red}</style></head><body><h1>标题</h1><p>Hello <b>world</b></p><script>alert(1)</script></body></html>"
            )
            val html = DocumentText.extract("page.html")!!
            assertTrue(html.text.contains("标题") && html.text.contains("Hello world"), html.text)
            assertFalse(html.text.contains("alert(1)") || html.text.contains("color:red"), html.text)

            // XML / JSON remain verbatim text.
            File(dir.toFile(), "data.json").writeText("""{"k":"v"}""")
            assertTrue(DocumentText.extract("data.json")!!.text.contains("\"k\":\"v\""))

            // Binary with NUL → unsupported (caller saves it to the workspace + hint).
            File(dir.toFile(), "blob.bin").writeBytes(byteArrayOf(0, 1, 2, 3, 4, 5, 6, 7))
            assertNull(DocumentText.extract("blob.bin"))

            // Corrupt docx looks supported → clear error instead of silence.
            File(dir.toFile(), "broken.docx").writeBytes("not a zip".toByteArray())
            assertThrows<IllegalArgumentException> { DocumentText.extract("broken.docx") }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `epub odt sqlite and rtf also extract inline`() {
        val dir = Files.createTempDirectory("extras")
        FileToolsWorkspace.workspace = Workspace(dir)
        try {
            Python.runScript(
                """
                import zipfile, sqlite3
                with zipfile.ZipFile("book.epub", "w") as z:
                    z.writestr("mimetype", "application/epub+zip")
                    z.writestr("META-INF/container.xml", "<container/>")
                    z.writestr("OEBPS/content.opf", '<package xmlns="http://www.idpf.org/2007/opf"><manifest><item id="c1" href="c1.xhtml"/><item id="c2" href="c2.xhtml"/></manifest><spine><itemref idref="c2"/><itemref idref="c1"/></spine></package>')
                    z.writestr("OEBPS/c1.xhtml", "<html><body><h1>Chapter One</h1><p>epub-marker-11</p><script>x()</script></body></html>")
                    z.writestr("OEBPS/c2.xhtml", "<html><body><p>Chapter Two</p></body></html>")
                with zipfile.ZipFile("notes.odt", "w") as z:
                    z.writestr("mimetype", "application/vnd.oasis.opendocument.text")
                    z.writestr("content.xml", '<office:document-content xmlns:office="o" xmlns:text="t"><office:body><office:text><text:h>标题</text:h><text:p>odt-marker-22</text:p></office:text></office:body></office:document-content>')
                con = sqlite3.connect("data.sqlite")
                con.execute("CREATE TABLE users (id INTEGER, name TEXT)")
                con.execute("INSERT INTO users VALUES (1, 'alice')")
                con.commit(); con.close()
                open("memo.rtf", "w").write(r"{\rtf1\ansi Hello \b rtf\b0  world\par second }")
                """.trimIndent()
            )
            val epub = DocumentText.extract("book.epub")!!
            assertEquals("epub", epub.kind)
            assertTrue(epub.text.contains("epub-marker-11"), epub.text)
            assertFalse(epub.text.contains("x()"), epub.text)
            assertTrue(epub.text.indexOf("Chapter Two") < epub.text.indexOf("Chapter One"), epub.text)

            val odt = DocumentText.extract("notes.odt")!!
            assertEquals("odt", odt.kind)
            assertTrue(odt.text.contains("标题") && odt.text.contains("odt-marker-22"), odt.text)

            val db = DocumentText.extract("data.sqlite")!!
            assertEquals("sqlite", db.kind)
            assertTrue(db.text.contains("## Table: users (id, name)"), db.text)
            assertTrue(db.text.contains("1 | alice"), db.text)

            val rtf = DocumentText.extract("memo.rtf")!!
            assertTrue(rtf.text.contains("Hello") && rtf.text.contains("world") && rtf.text.contains("second"), rtf.text)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `magic bytes override missing or wrong extensions`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        val img = fromBytes("photo_without_ext", png)
        assertTrue(img is Upload.ImageBytes)
        assertEquals("png", (img as Upload.ImageBytes).format)
        val jpg = fromBytes("renamed.txt", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2))
        assertTrue(jpg is Upload.ImageBytes)
        assertEquals("jpg", (jpg as Upload.ImageBytes).format)
        val pdf = fromBytes("doc.bin", "%PDF-1.7\n...".toByteArray())
        assertTrue(pdf is Upload.DocBytes)
        assertEquals("pdf", (pdf as Upload.DocBytes).format)
        val webp = ByteArray(20).also {
            "RIFF".toByteArray().copyInto(it, 0); "WEBP".toByteArray().copyInto(it, 8)
        }
        assertTrue(fromBytes("blob", webp) is Upload.ImageBytes)
        assertEquals("image/png", Mime.detectMedia(png))
        assertEquals("application/pdf", Mime.detectMedia("%PDF-1.4".toByteArray()))
    }

    @Test
    fun `missing file and oversize fail fast`(@TempDir dir: File) {
        assertThrows<IllegalArgumentException> {
            resolveUpload(File(dir, "nope.png").absolutePath, "image")
        }
        val big = File(dir, "big.png")
        big.writeBytes(ByteArray(16))
        assertThrows<IllegalArgumentException> {
            resolveUpload(big.absolutePath, "image", maxBinaryBytes = 8)
        }
    }
}
