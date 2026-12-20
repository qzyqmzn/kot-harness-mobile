package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool

/**
 * Virtual Linux userland (Ubuntu 24.04 via PRoot on Android). The actual
 * launcher lives in the Android module and is injected via [runner]; core
 * stays plain JVM so unit tests don't need an emulator.
 *
 * Inside the guest the app workspace is bind-mounted at /workspace, apt works
 * (PRoot fake-root `-0`), and the network is the host's network.
 */
object Linux {
    /** (command, timeoutSeconds) -> combined stdout/stderr text. */
    var runner: ((String, Int) -> String)? = null

    /** Kills the running linux_bash process when the user stops the turn. */
    var cancel: (() -> Unit)? = null
}

@Tool("linux_bash")
@LLMDescription("Run a shell command inside a real Ubuntu 24.04 Linux userland (PRoot) on the device and return combined stdout/stderr. apt-get, git, curl, gcc, python3 and other Linux tools work, and the network is available. The workspace is mounted at /workspace (same files as the app workspace); commands start there. Use `apt-get update` before installing packages and `apt-get install -y --no-install-recommends <pkg>` to install; the first apt operation can take a while. Output is capped at 2000 lines / 50 KB; longer output returns head and tail and saves the full text under .agent-tmp/tool-output/.")
fun linuxBash(
    @LLMDescription("Shell command to run inside the Ubuntu userland") command: String,
    @LLMDescription("Timeout in seconds, 5-900 (default 120)") timeoutSeconds: Int = 120,
): String {
    require(command.isNotBlank()) { "command must not be empty" }
    require(timeoutSeconds in 5..900) { "timeoutSeconds must be 5..900" }
    Approvals.check("linux_bash", command)
    val runner = Linux.runner
        ?: error("virtual Linux (PRoot Ubuntu) is not available on this device")
    val out = try {
        runner(command, timeoutSeconds)
    } catch (e: Exception) {
        throw IllegalStateException("linux_bash failed: ${e.message ?: e}")
    }
    return ToolOutput.truncate(out, "linux_bash").ifBlank { "(no output)" }
}
