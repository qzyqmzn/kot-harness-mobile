package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Python execution. On Android the device runs Python inside the bundled
 * Ubuntu (PRoot) environment: [inProcessRunner] is injected by the app as
 * `UbuntuPython.run`, which bootstraps python3 + python-docx / openpyxl /
 * pypdf / xlrd there and executes scripts with `/workspace` as cwd.
 * Desktop/tests fall back to a system `python3`/`python`.
 */
object Python {
    /** Override for tests. */
    var binOverride: String? = null
    /** Full candidate override for tests (null = default search order). */
    var candidatesOverride: List<String>? = null
    /** Device runner: (code, cwd) -> combined stdout/stderr text. */
    var inProcessRunner: ((String, File) -> String)? = null

    fun findBin(): String? {
        val candidates = candidatesOverride ?: listOfNotNull(binOverride, "python3", "python").distinct()
        for (candidate in candidates) {
            try {
                val p = ProcessBuilder(candidate, "--version")
                    .redirectErrorStream(true)
                    .start()
                if (p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0) return candidate
                p.destroyForcibly()
            } catch (_: Exception) {
                // try next candidate
            }
        }
        return null
    }

    /**
     * Runs [code] with the workspace as cwd and returns its combined output.
     * Relative paths work on both sides because Android maps the workspace to
     * `/workspace` inside Ubuntu.
     */
    fun runScript(code: String, timeoutSeconds: Long = 240): String {
        val workspace = FileToolsWorkspace.workspace
        val runner = inProcessRunner
        if (runner != null) return runner(code, workspace.root.toFile())
        val bin = findBin() ?: throw IllegalStateException(
            "no Python interpreter found (Android runs Python inside the Ubuntu/Linux environment; " +
                "desktop tests need python3/python with python-docx, openpyxl, pypdf and xlrd)"
        )
        val dir = workspace.root.resolve(".agent-tmp").toFile().apply { mkdirs() }
        val tmp = File.createTempFile("agent_py_", ".py", dir)
        tmp.writeText(code)
        return try {
            executePythonRaw(bin, tmp, timeoutSeconds)
        } finally {
            tmp.delete()
        }
    }
}

private fun capOutput(out: String): String =
    ToolOutput.truncate(out, "run_python").ifBlank { "(no output)" }

private fun executePythonRaw(bin: String, target: File, timeoutSeconds: Long): String {
    val pb = ProcessBuilder(bin, target.absolutePath)
        .directory(FileToolsWorkspace.workspace.root.toFile())
        .redirectErrorStream(true)
    pb.environment()["PYTHONIOENCODING"] = "utf-8"
    pb.environment()["PYTHONUTF8"] = "1"
    val proc = pb.start()
    val collected = StringBuilder()
    val reader = Thread {
        try {
            proc.inputStream.bufferedReader().use { r ->
                val buf = CharArray(8192)
                while (true) {
                    val n = r.read(buf)
                    if (n < 0) break
                    synchronized(collected) { collected.append(buf, 0, n) }
                }
            }
        } catch (_: Exception) {
        }
    }.apply { isDaemon = true; start() }
    val finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)
    if (!finished) {
        proc.destroyForcibly()
        throw IllegalStateException("timed out after ${timeoutSeconds}s: ${target.name}")
    }
    reader.join(3000)
    val out = synchronized(collected) { collected.toString() }
    val code = proc.exitValue()
    return if (code == 0) out else "exit $code: $out"
}

@Tool("run_python")
@LLMDescription("Run Python code on the device and return captured stdout/stderr. On Android this runs inside the bundled Ubuntu 24.04 Linux environment (real python3 with python-docx, openpyxl, pypdf and xlrd installed; apt-get and pip also work in linux_bash); desktop uses system Python. The workspace is the working directory. Give either `code` or `file` (a .py file in the workspace). Use print() for anything you need to see: only printed output is returned. Output is capped at 2000 lines / 50 KB; longer output returns head and tail and saves the full text under .agent-tmp/tool-output/.")
fun runPython(
    @LLMDescription("Python source code to execute (provide code or file, not both)") code: String = "",
    @LLMDescription("Path to a Python file in the workspace to execute instead of inline code") file: String = "",
    @LLMDescription("Timeout in seconds, 5-300 (default 60)") timeoutSeconds: Long = 60,
): String {
    require(code.isNotBlank() || file.isNotBlank()) { "give code or a file path" }
    require(timeoutSeconds in 5..300) { "timeout must be 5..300s" }
    val workspace = FileToolsWorkspace.workspace
    val script: String
    if (file.isNotBlank()) {
        val f = workspace.resolve(file).toFile()
        require(f.exists()) { "File does not exist: $file" }
        require(f.isFile) { "Not a file: $file" }
        require(f.length() <= 200_000) { "script too large: $file" }
        Approvals.check("run_python", "file $file")
        script = f.readText()
    } else {
        Approvals.check("run_python", "code (${code.length} chars)")
        script = code
    }
    val out = try {
        Python.runScript(script, timeoutSeconds)
    } catch (e: Exception) {
        throw IllegalStateException("python failed: ${e.message ?: e}")
    }
    return capOutput(out)
}
