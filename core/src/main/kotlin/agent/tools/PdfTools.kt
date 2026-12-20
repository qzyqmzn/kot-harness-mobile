package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool

private const val MAX_PDF_OUTPUT = 12_000

private const val READ_PDF_SCRIPT = """
try:
    from pypdf import PdfReader
    reader = PdfReader(ARGS["path"])
    maxp = int(ARGS["maxPages"])
    chunks = []
    for i in range(min(maxp, len(reader.pages))):
        try:
            t = (reader.pages[i].extract_text() or "").strip()
        except Exception:
            t = ""
        if t:
            chunks.append("--- page %d ---\n%s" % (i + 1, t))
    if chunks:
        print("\n\n".join(chunks))
    else:
        print("(no extractable text in the first %d page(s): likely a scanned/image-only PDF; convert pages to images or run OCR in linux_bash)" % min(maxp, len(reader.pages)))
except Exception as e:
    print("ERROR: %s: %s" % (type(e).__name__, e))
"""

/**
 * Read a PDF from the workspace using the Python environment's pypdf (the
 * same interpreter `run_python` uses). Scanned/image-only PDFs have no text
 * layer; the tool says so instead of returning garbage.
 */
@Tool("read_pdf")
@LLMDescription("Extract text from a PDF file in the workspace with Python (pypdf). Returns page-marked text (--- page N ---), capped at 12000 characters. Use this instead of `read` for .pdf files. If the PDF is scanned/image-only it returns a note explaining that no text layer exists (then use linux_bash with pdftoppm/OCR or inspect it as an image attachment).")
fun readPdf(
    @LLMDescription("Path to the .pdf file relative to the workspace root") path: String,
    @LLMDescription("Maximum number of pages to extract, 1-200 (default 30)") maxPages: Int = 30,
): String {
    require(path.lowercase().endsWith(".pdf")) { "only .pdf is supported: $path" }
    require(maxPages in 1..200) { "maxPages must be 1..200" }
    val file = FileToolsWorkspace.workspace.resolve(path).toFile()
    require(file.exists()) { "File does not exist: $path" }
    require(file.isFile) { "Not a file: $path" }
    val out = pyErrorOrThrow(
        runPyWithArgs(READ_PDF_SCRIPT, mapOf("path" to path, "maxPages" to maxPages.toString()))
    ).trim()
    return if (out.length > MAX_PDF_OUTPUT) out.take(MAX_PDF_OUTPUT) + "\n...[truncated]" else out
}
