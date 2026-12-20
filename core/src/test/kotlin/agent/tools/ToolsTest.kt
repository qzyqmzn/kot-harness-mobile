package agent.tools

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class ToolsTest {

    private fun bound(dir: Path, approve: Boolean = true): Workspace {
        val ws = Workspace(dir)
        FileToolsWorkspace.workspace = ws
        Approvals.ask = { _, _ -> if (approve) agent.tools.ApprovalDecision.ALLOW_ONCE else agent.tools.ApprovalDecision.DENY }
        return ws
    }

    @Test
    fun `paths cannot escape the workspace`(@TempDir dir: Path) {
        bound(dir)
        assertThrows(IllegalArgumentException::class.java) {
            FileToolsWorkspace.workspace.resolve("../outside.txt")
        }
        // .. that stays inside is fine
        val sub = dir.resolve("sub")
        sub.toFile().mkdir()
        assertTrue(FileToolsWorkspace.workspace.resolve("sub/../ok.txt").startsWith(dir))
    }

    @Test
    fun `denied approval blocks writes`() {
        Approvals.ask = { _, _ -> agent.tools.ApprovalDecision.DENY }
        FileToolsWorkspace.workspace = Workspace(java.nio.file.Paths.get("."))
        val err = org.junit.jupiter.api.assertThrows<IllegalStateException> {
            write("x.txt", "hi")
        }
        assertTrue(err.message!!.contains("not approved"))
    }

    @Test
    fun `read-only tools skip approval gate`(@TempDir dir: Path) {
        bound(dir, approve = false)
        dir.resolve("a.txt").toFile().writeText("hello world")
        assertTrue(read("a.txt").contains("00001| hello world"))
        assertEquals(listOf("a.txt"), listDirectory("."))
        assertEquals(listOf("a.txt"), glob("*.txt"))
    }

    @Test
    fun `write then read roundtrip uses numbered lines`(@TempDir dir: Path) {
        bound(dir)
        assertEquals("wrote 11 chars to a.txt", write("a.txt", "hello world"))
        val text = read("a.txt")
        assertTrue(text.contains("<file>") && text.contains("00001| hello world"))
        assertEquals("edited a.txt (1 replacement)", edit("a.txt", "world", "docx"))
        assertTrue(read("a.txt").contains("00001| hello docx"))
    }

    @Test
    fun `edit requires a unique match unless replaceAll`(@TempDir dir: Path) {
        bound(dir)
        write("dup.txt", "x = 1\nx = 1\n")
        val err = assertThrows<IllegalArgumentException> {
            edit("dup.txt", "x = 1", "x = 2")
        }
        assertTrue(err.message!!.contains("Found 2 matches"))
        // file untouched
        assertEquals("x = 1\nx = 1\n", dir.resolve("dup.txt").toFile().readText())
        edit("dup.txt", "x = 1", "x = 2", replaceAll = true)
        assertEquals("x = 2\nx = 2\n", dir.resolve("dup.txt").toFile().readText())
    }

    @Test
    fun `edit fails when oldString is missing`(@TempDir dir: Path) {
        bound(dir)
        write("a.txt", "hello")
        val err = assertThrows<IllegalArgumentException> {
            edit("a.txt", "nope", "yes")
        }
        assertTrue(err.message!!.contains("not found"))
    }

    @Test
    fun `read supports offset and limit`(@TempDir dir: Path) {
        bound(dir)
        write("l.txt", "a\nb\nc\nd\ne")
        val text = read("l.txt", offset = 2, limit = 2)
        assertTrue(text.contains("00002| b"))
        assertTrue(text.contains("00003| c"))
        assertFalse(text.contains("00004| d"))
        assertTrue(text.contains("offset=4"), text)
    }

    @Test
    fun `read clips very long lines and pages at 50 KB`(@TempDir dir: Path) {
        bound(dir)
        write("long.txt", "x".repeat(3000) + "\nshort")
        val clipped = read("long.txt")
        assertTrue(clipped.contains("x".repeat(2000)), clipped.take(40))
        assertTrue(clipped.contains("[line truncated: 3000 chars]"), clipped.takeLast(60))
        assertFalse(clipped.contains("x".repeat(2001)))
        assertTrue(clipped.contains("00002| short"))

        write("wide.txt", (1..100).joinToString("\n") { "y".repeat(1000) })
        val page = read("wide.txt")
        assertTrue(page.contains("00001| y"), page.take(20))
        assertTrue(page.contains("Use offset=51"), page.takeLast(80))
        assertFalse(page.contains("00051| "), "page must stop under 50 KB")
        val second = read("wide.txt", offset = 51)
        assertTrue(second.contains("00051| y"), second.take(20))
        assertTrue(second.contains("00100| y"), second.takeLast(20))
        assertFalse(second.contains("Use offset="))
    }

    @Test
    fun `glob and grep find files inside workspace`(@TempDir dir: Path) {
        bound(dir)
        dir.resolve("src/main").toFile().mkdirs()
        dir.resolve("src/main/a.kt").toFile().writeText("fun greet() = \"hi\"\nval n = 42\n")
        dir.resolve("b.txt").toFile().writeText("hello grep\n")
        assertEquals(listOf("src/main/a.kt"), glob("**/*.kt"))
        val hit = grep("greet\\(\\)")
        assertTrue(hit.contains("src/main/a.kt:1:"))
        assertTrue(grep("nomatch").contains("No matches"))
    }

    @Test
    fun `bash runs approved commands and denies dangerous ones`(@TempDir dir: Path) {
        bound(dir)
        val out = bash("echo hello-bash")
        assertTrue(out.contains("hello-bash"))
        val err = assertThrows<IllegalStateException> {
            bash("rm -rf /")
        }
        assertTrue(err.message!!.contains("dangerous"))
    }

    @Test
    fun `todo list roundtrip`() {
        try {
            val msg = todoWrite(listOf("[ ] step one", "[x] step two"))
            assertTrue(msg.contains("2 item(s)"))
            assertTrue(todoRead().contains("1. [ ] step one"))
        } finally {
            Todos.items.clear()
        }
    }

    @Test
    fun `docx write read edit roundtrip`(@TempDir dir: Path) {
        bound(dir)
        writeDocx("hw.docx", "# 作业\n\n第一题答案")
        val text = readDocx("hw.docx")
        assertTrue(text.contains("作业"))
        assertTrue(text.contains("第一题答案"))
        editDocx("hw.docx", "第一题答案", "第一题答案：42")
        assertTrue(readDocx("hw.docx").contains("42"))
    }

    @Test
    fun `old doc format is rejected`(@TempDir dir: Path) {
        bound(dir)
        val err = org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
            readDocx("a.doc")
        }
        assertTrue(err.message!!.contains(".docx"))
    }

    @Test
    fun `python without interpreter fails clearly`() {
        Approvals.ask = { _, _ -> agent.tools.ApprovalDecision.ALLOW_ONCE }
        Python.candidatesOverride = listOf("definitely-not-a-python-binary")
        try {
            val err = org.junit.jupiter.api.assertThrows<IllegalStateException> {
                runPython(code = "print(1)")
            }
            assertTrue(err.message!!.contains("no Python interpreter"))
        } finally {
            Python.candidatesOverride = null
        }
    }

    @Test
    fun `python validates input before spawning anything`() {
        val err = org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
            runPython(code = "print(1)", timeoutSeconds = 9999)
        }
        assertTrue(err.message!!.contains("timeout"))
    }

    @Test
    fun `xlsx write read append roundtrip keeps numbers numeric`() {
        val dir = java.nio.file.Files.createTempDirectory("xlsx")
        FileToolsWorkspace.workspace = Workspace(dir)
        Approvals.ask = { _, _ -> agent.tools.ApprovalDecision.ALLOW_ONCE }
        try {
            writeXlsx("t.xlsx", """[["姓名","分数"],["小王","98"],["小李","87.5"]]""")
            val back = readXlsx("t.xlsx")
            assertTrue(back.contains("小王") && back.contains("98"))
            appendXlsxRow("t.xlsx", """["小张","100"]""")
            assertTrue(readXlsx("t.xlsx").contains("小张"))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `xlsx rejects bad shapes`(@TempDir dir: Path) {
        bound(dir)
        val err = org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
            writeXlsx("t.xlsx", """{"not":"rows"}""")
        }
        assertTrue(err.message!!.contains("JSON array"))
        val err2 = org.junit.jupiter.api.assertThrows<IllegalArgumentException> {
            readXlsx("t.txt")
        }
        assertTrue(err2.message!!.contains(".xlsx"))
    }

    @Test
    fun `xlsx read evaluates formulas from openpyxl style files and reads all sheets`(@TempDir dir: Path) {
        bound(dir)
        // openpyxl writes formulas without cached values (same as demo_py.xlsx on the phone).
        Python.runScript(
            """
            from openpyxl import Workbook
            wb = Workbook()
            s = wb.active; s.title = "Demo"
            s.append(["名称", "数量"])
            s.append(["苹果", 3])
            s.append(["香蕉", 5])
            s["A5"] = "合计"; s["B5"] = "=SUM(B2:B3)"
            e = wb.create_sheet("Extra"); e.append(["备注", "ok"])
            wb.save("f.xlsx")
            """.trimIndent()
        )
        val all = readXlsx("f.xlsx")
        assertTrue(all.contains("\"name\":\"Demo\""), all)
        assertTrue(all.contains("\"name\":\"Extra\""), all)
        assertTrue(all.contains("\"5\",\"合计\",\"8\""), all)
        assertTrue(all.contains("\"1\",\"备注\",\"ok\""), all)
        assertFalse(all.contains("SUM("), all)
        assertFalse(all.contains("3.0"), all)

        val only = readXlsx("f.xlsx", sheet = "extra")
        assertTrue(only.contains("Extra") && !only.contains("Demo"), only)
        val bad = assertThrows<IllegalArgumentException> { readXlsx("f.xlsx", sheet = "Nope") }
        assertTrue(bad.message!!.contains("Demo"), bad.message)

        // Binary refusal through `read` (OpenCode-style: NUL / magic bytes are not text).
        val binErr = assertThrows<IllegalArgumentException> { read("f.xlsx") }
        assertTrue(binErr.message!!.contains("二进制"), binErr.message)
    }

    @Test
    fun `read_pdf extracts text through python and validates input`(@TempDir dir: Path) {
        bound(dir)
        dir.resolve("a.pdf").toFile().writeBytes(agent.PdfTestUtil.page("hello pdf marker", "second line"))
        val out = readPdf("a.pdf", maxPages = 5)
        assertTrue(out.contains("--- page 1 ---"), out)
        assertTrue(out.contains("hello pdf marker"), out)
        assertThrows<IllegalArgumentException> { readPdf("a.txt") }
        assertThrows<IllegalArgumentException> { readPdf("missing.pdf") }
        assertThrows<IllegalArgumentException> { readPdf("a.pdf", maxPages = 999) }
        dir.resolve("bad.pdf").toFile().writeBytes("not a pdf".toByteArray())
        val bad = assertThrows<IllegalArgumentException> { readPdf("bad.pdf") }
        assertTrue(bad.message!!.isNotBlank())
    }

    @Test
    fun `legacy xls errors surface as clear tool errors`(@TempDir dir: Path) {
        bound(dir)
        dir.resolve("old.xls").toFile().writeBytes("not an excel workbook".toByteArray())
        val err = assertThrows<IllegalArgumentException> { readXlsx("old.xls") }
        assertTrue(err.message!!.contains("Excel") || err.message!!.contains("xls"), err.message)
    }

    @Test
    fun `tool output truncates to 2000 lines or 50 KB and saves the full text`(@TempDir dir: Path) {
        bound(dir)
        assertEquals("short", ToolOutput.truncate("short", "demo"))

        val many = (1..2500).joinToString("\n") { "line-$it" }
        val cut = ToolOutput.truncate(many, "demo")
        assertTrue(cut.startsWith("line-1\n"), cut.take(80))
        assertTrue(cut.contains("lines omitted"), cut.takeLast(400))
        assertTrue(cut.contains("line-2500"), cut.takeLast(400))
        assertTrue(cut.contains(".agent-tmp/tool-output/demo_"), cut.takeLast(400))
        assertTrue(cut.contains("2500 lines"), cut.takeLast(400))
        val savedFile = dir.resolve(".agent-tmp/tool-output").toFile().listFiles()!!.first { it.name.startsWith("demo_") }
        assertEquals(many, savedFile.readText())

        val wide = "HEAD-" + "x".repeat(80_000) + "-TAIL"
        val cutWide = ToolOutput.truncate(wide, "wide")
        assertTrue(cutWide.startsWith("HEAD-"))
        assertTrue(cutWide.contains("-TAIL"))
        assertTrue(cutWide.length < 52_000, "trimmed body must fit the cap: ${cutWide.length}")
        assertTrue(cutWide.contains("characters omitted"), cutWide.takeLast(300))
        assertTrue(cutWide.contains("${wide.length} chars"), cutWide.takeLast(300))
    }

    @Test
    fun `patch applies unified diff atomically and rejects mismatches`(@TempDir dir: Path) {
        bound(dir)
        write("a.txt", "one\ntwo\nthree\n")
        val diff = "--- a/a.txt\n+++ b/a.txt\n@@ -1,3 +1,3 @@\n one\n-two\n+TWO\n three\n"
        val out = applyPatch(diff)
        assertTrue(out.contains("patched a.txt"), out)
        assertEquals("one\nTWO\nthree\n", dir.resolve("a.txt").toFile().readText())
        val bad = assertThrows<IllegalArgumentException> {
            applyPatch("--- a/a.txt\n+++ b/a.txt\n@@ -1,2 +1,2 @@\n nope\n-x\n+y\n")
        }
        assertTrue(bad.message!!.contains("did not apply"), bad.message)
        assertEquals("one\nTWO\nthree\n", dir.resolve("a.txt").toFile().readText())
    }

    @Test
    fun `skill tool lists and loads workspace SKILL md`(@TempDir dir: Path) {
        bound(dir)
        dir.resolve("skills/demo").toFile().mkdirs()
        dir.resolve("skills/demo/SKILL.md").toFile().writeText(
            "---\nname: demo-skill\ndescription: Demo guide\n---\n# Demo\nDo the steps."
        )
        val list = loadSkill("")
        assertTrue(list.contains("demo-skill") && list.contains("Demo guide"), list)
        val body = loadSkill("demo-skill")
        assertTrue(body.contains("# Demo") && body.contains("Do the steps."), body)
        assertTrue(loadSkill("missing").contains("not found"))
    }

    @Test
    fun `question tool blocks on injected asker`() {
        val old = Questions.ask
        try {
            Questions.ask = { q, opts -> "${q.take(4)}:${opts.last()}" }
            val ans = askQuestion("Pick one?", listOf("apples", "oranges"))
            assertEquals("Pick:oranges", ans)
        } finally {
            Questions.ask = old
        }
    }

    @Test
    fun `list_directory stays inside workspace`(@TempDir dir: Path) {
        bound(dir)
        dir.resolve("f.txt").toFile().writeText("x")
        assertEquals(listOf("f.txt"), listDirectory("."))
    }
}
