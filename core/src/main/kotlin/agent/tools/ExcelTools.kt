package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import java.nio.file.Files

private val READ_XLSX_SCRIPT = EXCEL_PY_SOURCE + "\n" + """
try:
    sheets = excel_sheets(ARGS["path"], int(ARGS["maxRows"]), ARGS.get("sheet", ""))
    out = []
    for s in sheets:
        rows = []
        for i, cells in enumerate(s["rows"]):
            rows.append([str(s["row_numbers"][i])] + cells)
        out.append({"name": s["name"], "rows": rows, "truncated": s["truncated"]})
    print(json.dumps(out, ensure_ascii=False, separators=(",", ":")))
except Exception as e:
    print("ERROR: %s" % e)
"""

private const val WRITE_XLSX_SCRIPT = """
try:
    from openpyxl import Workbook
    rows = json.loads(ARGS["rowsJson"])
    if not isinstance(rows, list) or any(not isinstance(r, list) for r in rows):
        raise ValueError("rowsJson must be a JSON array of string arrays")
    if len(rows) > 5000:
        raise ValueError("too many rows (limit 5000)")
    wb = Workbook()
    ws = wb.active
    ws.title = ARGS.get("sheetName") or "Sheet1"
    for row in rows:
        out_row = []
        for value in row:
            sv = str(value)
            try:
                fv = float(sv)
                if sv.strip() != "" and fv == fv:
                    out_row.append(fv)
                    continue
            except Exception:
                pass
            out_row.append(sv)
        ws.append(out_row)
    wb.save(ARGS["path"])
    print("OK:%d" % len(rows))
except Exception as e:
    print("ERROR: %s" % e)
"""

private const val APPEND_XLSX_SCRIPT = """
try:
    from openpyxl import load_workbook
    row = json.loads(ARGS["rowJson"])
    if not isinstance(row, list):
        raise ValueError("rowJson must be a JSON array of strings")
    wb = load_workbook(ARGS["path"])
    ws = wb.active
    out_row = []
    for value in row:
        sv = str(value)
        try:
            fv = float(sv)
            if sv.strip() != "":
                out_row.append(fv)
                continue
        except Exception:
            pass
        out_row.append(sv)
    ws.append(out_row)
    wb.save(ARGS["path"])
    print("OK")
except Exception as e:
    print("ERROR: %s" % e)
"""

/**
 * Excel tools executed as Python scripts in the device's Linux environment
 * (openpyxl for .xlsx, xlrd for legacy .xls; formulas without cached values
 * are evaluated by a small evaluator in [EXCEL_PY_SOURCE]). No POI/embedded
 * library in the app.
 */
@Tool("read_xlsx")
@LLMDescription("Read an Excel workbook (.xlsx or .xls) from the workspace. Returns a JSON array with one object per worksheet: {\"name\", \"rows\", \"truncated\"}. Each row starts with its 1-based Excel row number followed by the cell values as text ([\"5\",\"\",\"8\"] means row 5, A5 empty, B5 is 8), so gaps are visible and cell addresses map directly. Formulas are evaluated to their results (SUM displays 8, not the formula), dates show as formatted text, and numbers stay exact. Use the optional `sheet` argument to read only one worksheet by name.")
fun readXlsx(
    @LLMDescription("Path to the .xlsx or .xls file relative to the workspace root") path: String,
    @LLMDescription("Maximum number of non-empty rows to return per sheet, 1-2000 (default 200)") maxRows: Int = 200,
    @LLMDescription("Optional worksheet name to read only that sheet (default: all sheets)") sheet: String = "",
): String {
    val lower = path.lowercase()
    require(lower.endsWith(".xlsx") || lower.endsWith(".xls")) { "only .xlsx or .xls is supported: $path" }
    require(maxRows in 1..2000) { "maxRows must be 1..2000" }
    val file = FileToolsWorkspace.workspace.resolve(path).toFile()
    require(file.exists()) { "File does not exist: $path" }
    require(file.length() <= 30L * 1024 * 1024) { "Excel file too large: $path (${file.length()} bytes)" }
    val out = try {
        pyErrorOrThrow(
            runPyWithArgs(
                READ_XLSX_SCRIPT,
                mapOf("path" to path, "maxRows" to maxRows.toString(), "sheet" to sheet),
                timeoutSeconds = 180,
            )
        ).trim()
    } catch (e: IllegalArgumentException) {
        val msg = e.message.orEmpty()
        if (msg.startsWith("无法读取 Excel") || msg.contains("不是有效的 Excel")) throw e
        throw IllegalArgumentException("无法读取 Excel 文件 ${path}：$msg")
    }
    require(out.startsWith("[")) { out.take(400).ifBlank { "无法读取 Excel 文件：$path" } }
    return out
}

@Tool("write_xlsx")
@LLMDescription("Create or overwrite an Excel (.xlsx) workbook from a JSON array of rows, each row a JSON array of cell values (for example [[\"Name\",\"Score\"],[\"Ann\",\"98\"]]). Numeric strings are stored as real number cells so formulas like SUM work. Only the first sheet is used.")
fun writeXlsx(
    @LLMDescription("Path to the .xlsx file relative to the workspace root") path: String,
    @LLMDescription("Rows as a JSON array of arrays of strings; numeric strings become numeric cells") rowsJson: String,
    @LLMDescription("Name of the first worksheet (default Sheet1)") sheetName: String = "Sheet1",
): String {
    require(path.lowercase().endsWith(".xlsx")) { "only .xlsx is supported: $path" }
    Approvals.check("write_xlsx", path)
    val file = FileToolsWorkspace.workspace.resolve(path).toFile()
    file.parentFile?.let { Files.createDirectories(it.toPath()) }
    val out = pyErrorOrThrow(
        runPyWithArgs(WRITE_XLSX_SCRIPT, mapOf("path" to path, "rowsJson" to rowsJson, "sheetName" to sheetName))
    ).trim()
    val n = out.removePrefix("OK:").toIntOrNull()
    return if (n != null) "wrote $n rows to $path" else "wrote $path"
}

@Tool("append_xlsx_row")
@LLMDescription("Append one row to the end of the first sheet of an existing Excel (.xlsx) file. Numeric strings are stored as real number cells.")
fun appendXlsxRow(
    @LLMDescription("Path to the existing .xlsx file relative to the workspace root") path: String,
    @LLMDescription("One row as a JSON array of strings, for example [\"Bob\",\"87\"]") rowJson: String,
): String {
    require(path.lowercase().endsWith(".xlsx")) { "only .xlsx is supported: $path" }
    Approvals.check("append_xlsx_row", path)
    val file = FileToolsWorkspace.workspace.resolve(path).toFile()
    require(file.exists()) { "File does not exist: $path (use write_xlsx to create it)" }
    pyErrorOrThrow(runPyWithArgs(APPEND_XLSX_SCRIPT, mapOf("path" to path, "rowJson" to rowJson)))
    return "appended 1 row to $path"
}
