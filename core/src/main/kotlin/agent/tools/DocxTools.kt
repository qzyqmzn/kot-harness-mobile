package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import java.nio.file.Files

private fun requireDocx(path: String) {
    require(path.lowercase().endsWith(".docx")) { "only .docx is supported: $path" }
}

private const val READ_DOCX_SCRIPT = """
try:
    from docx import Document
    d = Document(ARGS["path"])
    parts = []
    for para in d.paragraphs:
        t = para.text.strip()
        if t:
            parts.append(t)
    for tbl in d.tables:
        for row in tbl.rows:
            parts.append(" | ".join(c.text.strip() for c in row.cells))
    print("\n".join(parts))
except Exception as e:
    print("ERROR: %s" % e)
"""

private const val WRITE_DOCX_SCRIPT = """
try:
    from docx import Document
    d = Document()
    for block in ARGS["text"].replace("\r\n", "\n").split("\n\n"):
        line = block.strip()
        if not line:
            continue
        if line.startswith("# "):
            d.add_heading(line[2:].strip(), level=1)
        else:
            d.add_paragraph(line)
    d.save(ARGS["path"])
    print("OK")
except Exception as e:
    print("ERROR: %s" % e)
"""

private const val EDIT_DOCX_SCRIPT = """
try:
    from docx import Document
    d = Document(ARGS["path"])
    orig = ARGS["original"]
    repl = ARGS["replacement"]
    hits = 0
    for p in d.paragraphs:
        if orig in p.text:
            full = p.text.replace(orig, repl)
            if p.runs:
                p.runs[0].text = full
                for r in p.runs[1:]:
                    r.text = ""
            else:
                p.add_run(full)
            hits += 1
    if hits == 0:
        print("ERROR: Original text not found in %s" % ARGS["path"])
    else:
        d.save(ARGS["path"])
        print("edited %d paragraph(s) in %s" % (hits, ARGS["path"]))
except Exception as e:
    print("ERROR: %s" % e)
"""

/**
 * Word (.docx) tools. All .docx parsing/writing runs as Python scripts in the
 * device's Linux environment (python-docx inside Ubuntu on Android; system
 * Python in tests). Old binary .doc is rejected on purpose.
 */
@Tool("read_docx")
@LLMDescription("Read a Word (.docx) file from the workspace and return its paragraphs as plain text separated by blank lines, followed by table rows joined with \" | \".")
fun readDocx(
    @LLMDescription("Path to the .docx file relative to the workspace root") path: String,
): String {
    requireDocx(path)
    require(FileToolsWorkspace.workspace.resolve(path).toFile().exists()) { "File does not exist: $path" }
    val out = pyErrorOrThrow(runPyWithArgs(READ_DOCX_SCRIPT, mapOf("path" to path)))
    return out.trim().ifBlank { "(空文档)" }
}

@Tool("write_docx")
@LLMDescription("Create or overwrite a Word (.docx) document from plain text. Paragraphs are separated by blank lines; a paragraph starting with \"# \" becomes a Heading 1. Use this for essays, lab reports and other Word deliverables.")
fun writeDocx(
    @LLMDescription("Path to the .docx file relative to the workspace root") path: String,
    @LLMDescription("Document text; separate paragraphs with blank lines, prefix headings with \"# \"") text: String,
): String {
    requireDocx(path)
    Approvals.check("write_docx", path)
    val file = FileToolsWorkspace.workspace.resolve(path).toFile()
    file.parentFile?.let { Files.createDirectories(it.toPath()) }
    pyErrorOrThrow(runPyWithArgs(WRITE_DOCX_SCRIPT, mapOf("path" to path, "text" to text)))
    return "wrote $path"
}

@Tool("edit_docx")
@LLMDescription("Replace exact text inside the paragraphs of an existing Word (.docx) file. Every paragraph containing `original` is rewritten with `replacement`; fails if no paragraph matches.")
fun editDocx(
    @LLMDescription("Path to the .docx file relative to the workspace root") path: String,
    @LLMDescription("Exact text to find inside a paragraph") original: String,
    @LLMDescription("Text to replace it with") replacement: String,
): String {
    requireDocx(path)
    Approvals.check("edit_docx", path)
    val file = FileToolsWorkspace.workspace.resolve(path).toFile()
    require(file.exists()) { "File does not exist: $path" }
    val out = pyErrorOrThrow(
        runPyWithArgs(EDIT_DOCX_SCRIPT, mapOf("path" to path, "original" to original, "replacement" to replacement))
    ).trim()
    return out.ifBlank { "edited $path" }
}
