package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import java.util.concurrent.TimeUnit

/**
 * OpenCode-style `bash`: run a shell command inside the workspace.
 * Android uses the system `sh` (toybox); desktop tests use sh/cmd. No Linux
 * rootfs, no root needed. Output is combined and capped; timeout kills the
 * whole process tree.
 */
object Shell {
    /** Test override, e.g. listOf("sh", "-c"). */
    var binaryOverride: List<String>? = null

    @Volatile
    private var active: Process? = null

    /** Kills the currently running bash command (chat Stop button). */
    fun cancelActive() {
        runCatching { active?.destroyForcibly() }
    }

    internal fun registerActive(proc: Process) {
        active = proc
    }

    internal fun clearActive(proc: Process) {
        if (active === proc) active = null
    }

    fun commandFor(command: String): List<String> {
        binaryOverride?.let { return it + command }
        val os = System.getProperty("os.name").orEmpty().lowercase()
        return if (os.contains("win")) listOf("cmd.exe", "/c", command) else listOf("sh", "-c", command)
    }
}

@Tool("bash")
@LLMDescription("Execute a shell command with the phone's toybox `sh -c` inside the workspace and return its combined stdout/stderr. Output is capped at 2000 lines / 50 KB; when longer, the head and tail are returned and the full output is saved under .agent-tmp/tool-output/ (path included in the result). Use this for quick local commands; use linux_bash when you need real Linux tools (apt, gcc, git, python3). Quote file paths containing spaces or special characters.")
fun bash(
    @LLMDescription("Shell command to run") command: String,
    @LLMDescription("Working directory relative to the workspace root (default: workspace root)") workdir: String = "",
    @LLMDescription("Timeout in seconds, 1-600 (default 60)") timeoutSeconds: Int = 60,
): String {
    require(command.isNotBlank()) { "command must not be empty" }
    require(timeoutSeconds in 1..600) { "timeoutSeconds must be 1..600" }
    Approvals.check("bash", command)
    val ws = FileToolsWorkspace.workspace
    val cwd = if (workdir.isBlank()) ws.root else ws.resolve(workdir)
    require(cwd.toFile().isDirectory) { "workdir is not a directory: $workdir" }
    val proc = ProcessBuilder(Shell.commandFor(command))
        .directory(cwd.toFile())
        .redirectErrorStream(true)
        .start()
    Shell.registerActive(proc)
    // Drain stdout while the process runs: waiting first can deadlock when the
    // child fills the pipe buffer with a large output.
    val collected = StringBuilder()
    val reader = Thread {
        try {
            proc.inputStream.bufferedReader().use { r ->
                val buf = CharArray(8192)
                while (true) {
                    val n = r.read(buf)
                    if (n < 0) break
                    collected.append(buf, 0, n)
                }
            }
        } catch (_: Exception) {
        }
    }.apply { isDaemon = true; start() }
    try {
        val finished = proc.waitFor(timeoutSeconds.toLong(), TimeUnit.SECONDS)
        if (!finished) {
            // Android's java.lang.Process lacks Java 9 methods (descendants/toHandle),
            // so only destroy the direct process. A lambda touching ProcessHandle
            // would also become a declared method and break Kotlin reflection.
            proc.destroyForcibly()
            reader.join(1000)
            throw IllegalStateException("bash timed out after ${timeoutSeconds}s: $command")
        }
        reader.join(3000)
    } finally {
        Shell.clearActive(proc)
    }
    val out = synchronized(collected) { collected.toString() }
    val capped = ToolOutput.truncate(out, "bash")
    val code = proc.exitValue()
    return if (code == 0) capped.ifBlank { "(no output)" }
    else "Exit code: $code\n$capped"
}
