package agent.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.UUID

/**
 * Shared plumbing for tools/file extraction that run Python scripts. On
 * Android the scripts run inside the Ubuntu (PRoot) environment; in JVM unit
 * tests they run through a system python3/python. Arguments travel as a JSON
 * file under .agent-tmp so arbitrary text never needs escaping into the script.
 */
internal fun runPyWithArgs(script: String, args: Map<String, String>, timeoutSeconds: Long = 180): String {
    val ws = FileToolsWorkspace.workspace
    val dir = ws.root.resolve(".agent-tmp").toFile().apply { mkdirs() }
    val name = "args_${UUID.randomUUID()}.json"
    val argsFile = File(dir, name)
    val json = JsonObject(args.mapValues { (_, v) -> JsonPrimitive(v) }).toString()
    argsFile.writeText(json)
    val prelude = "import json, os, re, sys\nARGS = json.load(open(\".agent-tmp/$name\", encoding=\"utf-8\"))\n"
    return try {
        Python.runScript(prelude + script, timeoutSeconds)
    } finally {
        argsFile.delete()
    }
}

/** Turns a leading/contained "ERROR: ..." line from a Python script into a tool error. */
internal fun pyErrorOrThrow(output: String): String {
    val line = output.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("ERROR:") }
    if (line != null) throw IllegalArgumentException(line.removePrefix("ERROR:").trim())
    return output
}

/**
 * Python source shared by Excel reading (tool + attachment extraction).
 * Defines `excel_sheets(path, max_rows, sheet_filter)`: openpyxl for .xlsx
 * (loading both formula and cached workbooks, evaluating common formulas with
 * a small evaluator when no cached value exists) and xlrd fallback for .xls.
 * Returns [{name, rows, row_numbers, truncated}].
 */
internal val EXCEL_PY_SOURCE: String = """
from datetime import datetime, date, time


def _plain_num(v):
    if isinstance(v, bool):
        return "TRUE" if v else "FALSE"
    if isinstance(v, float):
        if v != v or v in (float("inf"), float("-inf")):
            return str(v)
        if v == int(v) and abs(v) < 9e15:
            return str(int(v))
        return "%.15g" % v
    if isinstance(v, int):
        return str(v)
    return str(v)


def _fmt_value(v, numfmt=""):
    if v is None:
        return ""
    if isinstance(v, bool):
        return "TRUE" if v else "FALSE"
    if isinstance(v, (datetime, date, time)):
        if isinstance(v, datetime):
            if v.hour == 0 and v.minute == 0 and v.second == 0:
                return v.strftime("%Y-%m-%d")
            return v.strftime("%Y-%m-%d %H:%M:%S")
        if isinstance(v, date):
            return v.strftime("%Y-%m-%d")
        return v.strftime("%H:%M:%S")
    if isinstance(v, (int, float)):
        nf = (numfmt or "").lower()
        if "%" in nf:
            try:
                return "%.10g%%" % (float(v) * 100.0)
            except Exception:
                pass
        if isinstance(v, float):
            return _plain_num(v)
        return str(v)
    return str(v)


def _col_idx(ref):
    m = re.match(r"^\${'$'}?([A-Za-z]{1,3})\${'$'}?(\d+)${'$'}", ref.strip())
    if not m:
        raise ValueError(ref)
    col = 0
    for ch in m.group(1).upper():
        col = col * 26 + (ord(ch) - 64)
    return int(m.group(2)), col


def _resolve(raw, wsf, wsv, r, c):
    if isinstance(raw, str) and raw.startswith("="):
        cached = wsv.cell(row=r, column=c).value
        if cached is not None:
            return cached
        try:
            return _eval_formula(raw[1:], wsf, wsv)
        except Exception:
            return raw
    return raw


def _cell_val(wsf, wsv, ref):
    ref2 = ref.replace("${'$'}", "")
    r, c = _col_idx(ref2)
    return _resolve(wsf.cell(row=r, column=c).value, wsf, wsv, r, c)


def _range_values(wsf, wsv, rng):
    a, b = rng.split(":")
    r1, c1 = _col_idx(a.replace("${'$'}", ""))
    r2, c2 = _col_idx(b.replace("${'$'}", ""))
    vals = []
    for r in range(min(r1, r2), max(r1, r2) + 1):
        for c in range(min(c1, c2), max(c1, c2) + 1):
            vals.append(_resolve(wsf.cell(row=r, column=c).value, wsf, wsv, r, c))
    return vals


_TOK = re.compile(
    r"\s*(?:(\${'$'}?[A-Za-z]{1,3}\${'$'}?\d+:\${'$'}?[A-Za-z]{1,3}\${'$'}?\d+)"
    r"|(\${'$'}?[A-Za-z]{1,3}\${'$'}?\d+)"
    r"|(\d+(?:\.\d+)?|\.\d+)"
    r"|([A-Za-z_][A-Za-z0-9_]*)\s*\("
    r'|("(?:[^"]|"")*")'
    r"|([+\-*/(),^]))"
)


def _tokens(expr):
    pos, out = 0, []
    while pos < len(expr):
        m = _TOK.match(expr, pos)
        if not m:
            if expr[pos:].strip() == "":
                break
            raise ValueError("bad token")
        pos = m.end()
        if m.group(1):
            out.append(("range", m.group(1)))
        elif m.group(2):
            out.append(("ref", m.group(2)))
        elif m.group(3):
            out.append(("num", float(m.group(3))))
        elif m.group(4):
            out.append(("func", m.group(4).upper()))
        elif m.group(5):
            out.append(("str", m.group(5)[1:-1].replace('""', '"')))
        elif m.group(6):
            out.append(("op", m.group(6)))
    return out


def _num(v):
    if v is None or v == "":
        return 0.0
    if isinstance(v, bool):
        return 1.0 if v else 0.0
    if isinstance(v, (int, float)):
        return float(v)
    return float(str(v).strip())


def _flat(args):
    for a in args:
        if isinstance(a, list):
            for x in a:
                yield x
        else:
            yield a


def _nums(args):
    return [_num(x) for x in _flat(args) if x not in (None, "")]


def _eval_formula(expr, wsf, wsv):
    toks = _tokens(expr)
    pos = [0]

    def peek():
        return toks[pos[0]] if pos[0] < len(toks) else (None, None)

    def take():
        t = peek()
        pos[0] += 1
        return t

    def parse_expr():
        v = parse_term()
        while peek()[0] == "op" and peek()[1] in ("+", "-"):
            op = take()[1]
            r = parse_term()
            v = v + r if op == "+" else v - r
        return v

    def parse_term():
        v = parse_factor()
        while peek()[0] == "op" and peek()[1] in ("*", "/"):
            op = take()[1]
            r = parse_factor()
            if op == "*":
                v = v * r
            else:
                v = v / r
        return v

    def parse_factor():
        kind, val = peek()
        if kind == "op" and val == "-":
            take()
            return -parse_factor()
        if kind == "op" and val == "+":
            take()
            return parse_factor()
        if kind == "num":
            take()
            return val
        if kind == "str":
            take()
            return val
        if kind == "ref":
            take()
            return _num(_cell_val(wsf, wsv, val))
        if kind == "func":
            name = take()[1]
            args = []
            if peek() != ("op", ")"):
                while True:
                    if peek()[0] == "range":
                        args.append(_range_values(wsf, wsv, take()[1]))
                    else:
                        args.append(parse_expr())
                    if peek() == ("op", ","):
                        take()
                        continue
                    break
            if take() != ("op", ")"):
                raise ValueError(")")
            if name == "SUM":
                return sum(_nums(args))
            if name == "AVERAGE":
                a = _nums(args)
                return sum(a) / len(a) if a else 0.0
            if name == "MIN":
                a = _nums(args)
                return min(a) if a else 0.0
            if name == "MAX":
                a = _nums(args)
                return max(a) if a else 0.0
            if name == "COUNT":
                return float(len(_nums(args)))
            if name == "COUNTA":
                return float(len([x for x in _flat(args) if x not in (None, "")]))
            if name == "ROUND":
                a = _nums(args)
                if not a:
                    return 0.0
                if len(a) > 1:
                    return round(a[0], int(a[1]))
                return round(a[0], 0)
            if name == "ABS":
                return abs(_nums(args)[0])
            raise ValueError("unknown function " + name)
        if kind == "op" and val == "(":
            take()
            v = parse_expr()
            if take() != ("op", ")"):
                raise ValueError(")")
            return v
        raise ValueError("unexpected token")

    return parse_expr()


def excel_sheets(path, max_rows=200, sheet_filter=""):
    try:
        from openpyxl import load_workbook
        # Pass file objects so openpyxl does not reject a mislabeled extension
        # (e.g. an OOXML workbook renamed to .dat / attachment without suffix).
        with open(path, "rb") as f1:
            wb_f = load_workbook(f1, data_only=False)
        with open(path, "rb") as f2:
            wb_v = load_workbook(f2, data_only=True)
    except Exception as e:
        try:
            import xlrd
        except Exception:
            raise RuntimeError("不是有效的 Excel 工作簿（可能已加密、损坏，或旧版 .xls 缺少 xlrd）：%s" % e)
        book = xlrd.open_workbook(path)
        out = []
        for sh in book.sheets():
            if sheet_filter and sh.name.lower() != sheet_filter.lower():
                continue
            rows, nums, total = [], [], 0
            for r in range(sh.nrows):
                cells = []
                for c in range(sh.ncols):
                    cv = sh.cell_value(r, c)
                    ct = sh.cell_type(r, c)
                    if ct == xlrd.XL_CELL_DATE:
                        try:
                            y, mo, d, H, M, S = xlrd.xldate_as_tuple(cv, book.datemode)
                            cells.append("%04d-%02d-%02d" % (y, mo, d))
                        except Exception:
                            cells.append(str(cv))
                    elif ct == xlrd.XL_CELL_BOOLEAN:
                        cells.append("TRUE" if cv else "FALSE")
                    elif ct == xlrd.XL_CELL_NUMBER:
                        cells.append(_plain_num(float(cv)))
                    elif ct == xlrd.XL_CELL_EMPTY:
                        cells.append("")
                    else:
                        cells.append(str(cv))
                while cells and cells[-1] == "":
                    cells.pop()
                if not any(x.strip() for x in cells):
                    continue
                total += 1
                if len(rows) < max_rows:
                    rows.append(cells)
                    nums.append(r + 1)
            out.append({"name": sh.name, "rows": rows, "row_numbers": nums, "truncated": total > len(rows)})
        if not out and sheet_filter:
            raise RuntimeError("找不到工作表 '%s'" % sheet_filter)
        return out
    out = []
    names = wb_f.sheetnames
    for name in names:
        if sheet_filter and name.lower() != sheet_filter.lower():
            continue
        wsf, wsv = wb_f[name], wb_v[name]
        rows, nums, total = [], [], 0
        max_r = min((wsf.max_row or 0), max_rows + 2000)
        max_c = min((wsf.max_column or 0), 200)
        for r in range(1, max_r + 1):
            cells = []
            for c in range(1, max_c + 1):
                cell = wsf.cell(row=r, column=c)
                val = _resolve(cell.value, wsf, wsv, r, c)
                cells.append(_fmt_value(val, cell.number_format or ""))
            while cells and cells[-1] == "":
                cells.pop()
            if not any(x.strip() for x in cells):
                continue
            total += 1
            if len(rows) < max_rows:
                rows.append(cells)
                nums.append(r)
        out.append({"name": name, "rows": rows, "row_numbers": nums, "truncated": total > len(rows)})
    if not out and sheet_filter:
        raise RuntimeError("找不到工作表 '%s'，可用：%s" % (sheet_filter, ", ".join(names)))
    return out
""".trimIndent()

/**
 * Attachment / workspace document extraction script. Prints either
 * "@@UNSUPPORTED@@" (binary format with no built-in reader), "ERROR: ...",
 * or "KIND:<kind>" followed by the extracted text. Handles PDF (pypdf),
 * docx (python-docx), xlsx/xls (excel_sheets), pptx (zip slide XML), and any
 * UTF-8 text file regardless of extension.
 */
internal val EXTRACT_SCRIPT: String = EXCEL_PY_SOURCE + "\n" + """
def _zip_has(path, name):
    try:
        import zipfile
        with zipfile.ZipFile(path) as z:
            return name in z.namelist()
    except Exception:
        return False


def _emit(kind, text):
    print("KIND:" + kind)
    print(text[:int(ARGS["maxChars"])])
    sys.exit(0)


def _unsupported():
    print("@@UNSUPPORTED@@")
    sys.exit(0)


def _decode_text(raw):
    if raw.startswith(b"\xef\xbb\xbf"):
        return raw.decode("utf-8-sig")
    if raw.startswith(b"\xff\xfe") or raw.startswith(b"\xfe\xff"):
        return raw.decode("utf-16")
    candidates = ["utf-8", "gb18030", "big5", "shift_jis", "euc-kr", "cp1252"]
    for enc in candidates:
        if enc != "utf-8" and b"\x00" in raw[:8192]:
            continue
        try:
            t = raw.decode(enc)
        except Exception:
            continue
        sample = t[:8192]
        ctrl = sum(1 for ch in sample if ord(ch) < 32 and ch not in "\n\r\t\f")
        if ctrl > max(1, len(sample) * 0.02):
            continue
        # cp1252 accepts almost any bytes; only use it when the result looks
        # like prose/code rather than random high-byte soup.
        if enc == "cp1252":
            high = sum(1 for ch in sample if 0x80 <= ord(ch) <= 0x9f)
            if high > 0 or len(sample) == 0:
                continue
        return t
    return None


def _html_to_text(raw):
    from html.parser import HTMLParser
    import html as _html

    class P(HTMLParser):
        def __init__(self):
            super().__init__(convert_charrefs=True)
            self.parts = []
            self.skip = 0

        def handle_starttag(self, tag, attrs):
            if tag in ("script", "style", "head", "noscript"):
                self.skip += 1
            elif tag in ("p", "div", "br", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6", "section", "article"):
                self.parts.append("\n")

        def handle_endtag(self, tag):
            if tag in ("script", "style", "head", "noscript") and self.skip > 0:
                self.skip -= 1
            elif tag in ("p", "div", "li", "tr", "h1", "h2", "h3", "h4", "h5", "h6"):
                self.parts.append("\n")

        def handle_data(self, data):
            if not self.skip:
                self.parts.append(data)

    p = P()
    p.feed(raw)
    lines = [" ".join(line.split()) for line in "".join(p.parts).splitlines()]
    return "\n".join(x for x in lines if x)


def _local(tag):
    return tag.rsplit("}", 1)[-1] if "}" in tag else tag


def _epub_text(path):
    import zipfile
    import posixpath
    import xml.etree.ElementTree as ET
    with zipfile.ZipFile(path) as z:
        names = set(z.namelist())
        opf = next((n for n in names if n.lower().endswith(".opf")), None)
        ordered = []
        if opf:
            try:
                root = ET.fromstring(z.read(opf))
                manifest = {}
                for el in root.iter():
                    if _local(el.tag) == "item" and el.attrib.get("id") and el.attrib.get("href"):
                        manifest[el.attrib["id"]] = el.attrib["href"]
                base = posixpath.dirname(opf)
                for el in root.iter():
                    if _local(el.tag) == "itemref":
                        href = manifest.get(el.attrib.get("idref", ""))
                        if href:
                            full = posixpath.normpath(posixpath.join(base, href)) if base else href
                            if full in names:
                                ordered.append(full)
            except Exception:
                ordered = []
        if not ordered:
            ordered = sorted(n for n in names if n.lower().endswith((".xhtml", ".html", ".htm")))
        parts = []
        for n in ordered:
            if not n.lower().endswith((".xhtml", ".html", ".htm")):
                continue
            t = _html_to_text(z.read(n).decode("utf-8", "replace")).strip()
            if t:
                parts.append(t)
        return "\n\n".join(parts).strip() or "(空电子书)"


def _odf_kind(path):
    import zipfile
    try:
        with zipfile.ZipFile(path) as z:
            mt = z.read("mimetype").decode("ascii", "ignore").strip()
    except Exception:
        return "odt"
    if mt.endswith("spreadsheet"):
        return "ods"
    if mt.endswith("presentation"):
        return "odp"
    return "odt"


def _odf_text(path):
    import zipfile
    import xml.etree.ElementTree as ET
    kind = _odf_kind(path)
    with zipfile.ZipFile(path) as z:
        root = ET.fromstring(z.read("content.xml"))
    lines = []
    if kind == "odt":
        for el in root.iter():
            if _local(el.tag) in ("p", "h"):
                t = "".join(el.itertext()).strip()
                if t:
                    lines.append(t)
        return kind, "\n".join(lines).strip() or "(空文档)"
    if kind == "odp":
        idx = 0
        for el in root.iter():
            if _local(el.tag) == "page":
                idx += 1
                lines.append("## Slide %d" % idx)
                for sub in el.iter():
                    if _local(sub.tag) in ("p", "h"):
                        t = "".join(sub.itertext()).strip()
                        if t:
                            lines.append(t)
                lines.append("")
        return kind, "\n".join(lines).strip() or "(空演示文稿)"
    for tbl in root.iter():
        if _local(tbl.tag) != "table":
            continue
        name = ""
        for k, v in tbl.attrib.items():
            if _local(k) == "name":
                name = v
        lines.append("## Sheet: " + (name or "Sheet"))
        for row in tbl:
            if _local(row.tag) != "table-row":
                continue
            rep_row = 1
            for k, v in row.attrib.items():
                if _local(k) == "number-rows-repeated":
                    try:
                        rep_row = min(int(v), 200)
                    except Exception:
                        pass
            cells = []
            for cell in row:
                if _local(cell.tag) not in ("table-cell", "covered-table-cell"):
                    continue
                rep = 1
                val = ""
                for k, v in cell.attrib.items():
                    lk = _local(k)
                    if lk == "number-columns-repeated":
                        try:
                            rep = min(int(v), 100)
                        except Exception:
                            pass
                    elif lk in ("value", "string-value", "date-value", "boolean-value") and v:
                        val = v
                if not val:
                    val = " ".join("".join(p.itertext()).strip() for p in cell.iter() if _local(p.tag) == "p").strip()
                for _ in range(max(1, rep)):
                    cells.append(val)
            while cells and not cells[-1].strip():
                cells.pop()
            line = " | ".join(cells)
            for _ in range(max(1, rep_row)):
                if line.strip():
                    lines.append(line)
        lines.append("")
    return kind, "\n".join(lines).strip() or "(空表格)"


def _rtf_text(raw):
    s = raw.decode("cp1252", "replace")
    s = re.sub(r"\\'([0-9a-fA-F]{2})", lambda m: bytes([int(m.group(1), 16)]).decode("cp1252", "replace"), s)
    s = re.sub(r"\\u(-?\d+)\??", lambda m: chr(int(m.group(1)) & 0xffff), s)
    s = re.sub(r"\\(par|line)\b ?", "\n", s)
    s = re.sub(r"\\tab\b ?", "\t", s)
    s = re.sub(r"\\[a-zA-Z]+-?\d* ?", "", s)
    s = s.replace("{", "").replace("}", "")
    s = re.sub(r"\n{3,}", "\n\n", s)
    return s.strip() or "(空文档)"


def _sqlite_text(path):
    import sqlite3
    import urllib.request
    uri = "file:" + urllib.request.pathname2url(os.path.abspath(path)) + "?mode=ro"
    try:
        con = sqlite3.connect(uri, uri=True)
    except Exception:
        con = sqlite3.connect(path)
    try:
        cur = con.cursor()
        names = [r[0] for r in cur.execute(
            "SELECT name FROM sqlite_master WHERE type IN ('table','view') AND name NOT LIKE 'sqlite_%' ORDER BY name"
        )]
        lines = []
        if not names:
            lines.append("(空数据库，无用户表)")
        for t in names[:30]:
            cols = [r[1] for r in cur.execute('PRAGMA table_info("%s")' % t.replace('"', '""'))]
            lines.append("## Table: %s (%s)" % (t, ", ".join(cols)))
            try:
                rows = cur.execute('SELECT * FROM "%s" LIMIT 50' % t.replace('"', '""')).fetchall()
            except Exception as e:
                lines.append("(无法读取表: %s)" % e)
                lines.append("")
                continue
            for row in rows:
                lines.append(" | ".join("" if v is None else str(v)[:300] for v in row))
            if len(rows) == 50:
                lines.append("...(more rows truncated)")
            lines.append("")
        return "\n".join(lines).strip()
    finally:
        con.close()


def _main():
    p = ARGS["path"]
    ext = os.path.splitext(p)[1].lower()
    try:
        head = open(p, "rb").read(8)
    except Exception as e:
        print("ERROR: 无法打开文件：%s" % e)
        return
    is_zip = head[:2] == b"PK"
    if ext == ".pdf" or head[:5] == b"%PDF-":
        try:
            from pypdf import PdfReader
            reader = PdfReader(p)
            chunks = []
            for i in range(len(reader.pages)):
                try:
                    t = (reader.pages[i].extract_text() or "").strip()
                except Exception:
                    t = ""
                if t:
                    chunks.append("--- page %d ---\n%s" % (i + 1, t))
            if chunks:
                _emit("pdf", "\n\n".join(chunks))
            _emit("pdf-empty", "")
        except Exception as e:
            print("ERROR: PDF 解析失败：%s" % e)
            return
    try:
        if ext == ".docx" or (is_zip and _zip_has(p, "word/document.xml")):
            from docx import Document
            d = Document(p)
            parts = []
            for para in d.paragraphs:
                t = para.text.strip()
                if t:
                    parts.append(t)
            for tbl in d.tables:
                for row in tbl.rows:
                    parts.append(" | ".join(c.text.strip() for c in row.cells))
            _emit("docx", "\n".join(parts).strip() or "(空文档)")
        if ext in (".xlsx", ".xlsm") or (is_zip and _zip_has(p, "xl/workbook.xml")):
            sheets = excel_sheets(p, 5000)
            parts = []
            for s in sheets:
                parts.append("## Sheet: " + s["name"])
                for cells in s["rows"]:
                    parts.append(" | ".join(cells))
                if s["truncated"]:
                    parts.append("...(more rows truncated)")
                parts.append("")
            _emit("xlsx", "\n".join(parts).strip() or "(空表格)")
        if ext == ".pptx" or (is_zip and _zip_has(p, "ppt/presentation.xml")):
            import zipfile
            import html
            slides = {}
            with zipfile.ZipFile(p) as z:
                for n in z.namelist():
                    m = re.match(r"ppt/slides/slide(\d+)\.xml${'$'}", n)
                    if not m:
                        continue
                    xml = z.read(n).decode("utf-8", "replace")
                    runs = [html.unescape(x).strip() for x in re.findall(r"<a:t>(.*?)</a:t>", xml, re.S)]
                    runs = [x for x in runs if x]
                    if runs:
                        slides[int(m.group(1))] = "\n".join(runs)
            if slides:
                _emit("pptx", "\n\n".join("## Slide %d\n%s" % (k, slides[k]) for k in sorted(slides)))
            _emit("pptx", "(空演示文稿或只有图片)")
        if ext == ".xls":
            sheets = excel_sheets(p, 5000)
            parts = []
            for s in sheets:
                parts.append("## Sheet: " + s["name"])
                for cells in s["rows"]:
                    parts.append(" | ".join(cells))
                parts.append("")
            _emit("xlsx", "\n".join(parts).strip() or "(空表格)")
        if is_zip and _zip_has(p, "META-INF/container.xml"):
            _emit("epub", _epub_text(p))
        if is_zip and _zip_has(p, "content.xml"):
            kind, text = _odf_text(p)
            _emit(kind, text)
    except SystemExit:
        raise
    except Exception as e:
        print("ERROR: %s" % e)
        return
    try:
        with open(p, "rb") as fh:
            raw = fh.read(20 * 1024 * 1024)
    except Exception as e:
        print("ERROR: %s" % e)
        return
    if ext in (".html", ".htm", ".xhtml"):
        try:
            decoded = _decode_text(raw)
            if decoded is not None and ("<" in decoded[:4096] and ">" in decoded[:4096]):
                _emit("text", _html_to_text(decoded))
        except Exception:
            pass
    if raw[:16] == b"SQLite format 3\x00":
        try:
            _emit("sqlite", _sqlite_text(p))
        except Exception as e:
            print("ERROR: 数据库解析失败：%s" % e)
            return
    if ext == ".rtf" or raw[:5] == b"{\\rtf":
        _emit("text", _rtf_text(raw))
    text = _decode_text(raw)
    if text is None:
        _unsupported()
    _emit("text", text)


_main()
""".trimIndent()
