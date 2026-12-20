package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class BackgroundJob(
    val id: String,
    val command: String,
    val startedAt: Long,
    val status: String, // "running" | "done" | "failed" | "cancelled"
    val output: String = "",
)

/**
 * Simple background command registry for the `job_*` tools + the app's
 * "后台任务" screen. Commands run in the Ubuntu/Linux environment via the
 * runner injected by the app; output is collected until the command exits.
 */
object Jobs {
    private val seq = AtomicInteger()
    private val _jobs = MutableStateFlow<List<BackgroundJob>>(emptyList())
    val jobs: StateFlow<List<BackgroundJob>> = _jobs.asStateFlow()
    /** Set by the app: runs the command and returns combined output. */
    var runner: ((String) -> String)? = null
    /** Set by the app: cancel the currently running command (Linux.cancel). */
    var cancel: (() -> Unit)? = null

    private fun update(id: String, transform: (BackgroundJob) -> BackgroundJob) {
        _jobs.value = _jobs.value.map { if (it.id == id) transform(it) else it }
    }

    fun start(command: String): BackgroundJob {
        val runner = runner ?: error("background jobs are not available in this environment")
        val id = "job${seq.incrementAndGet()}"
        val job = BackgroundJob(id, command, System.currentTimeMillis(), "running")
        _jobs.value = listOf(job) + _jobs.value
        Thread({
            val result = try {
                runner(command)
            } catch (e: Exception) {
                "ERROR: ${e.message ?: e.javaClass.simpleName}"
            }
            update(id) { old ->
                val failed = result.startsWith("ERROR:") || result.startsWith("linux_bash failed")
                old.copy(status = if (failed) "failed" else "done", output = result.take(60_000))
            }
        }, "agent-job-$id").apply { isDaemon = true }.start()
        return job
    }

    fun kill(id: String): Boolean {
        val job = _jobs.value.firstOrNull { it.id == id } ?: return false
        if (job.status != "running") return false
        cancel?.invoke()
        update(id) { it.copy(status = "cancelled") }
        return true
    }

    fun clearFinished() {
        _jobs.value = _jobs.value.filter { it.status == "running" }
    }
}

@Tool("job_start")
@LLMDescription("Start a long-running shell command inside the Ubuntu 24.04 Linux environment in the background and return a job id immediately. Use job_list / job_output / job_kill to inspect or stop it. Good for servers, long builds, or commands you want to keep running while you do other work.")
fun jobStart(
    @LLMDescription("Shell command to run in the background inside the workspace") command: String,
): String {
    require(command.isNotBlank()) { "command must not be empty" }
    Approvals.check("linux_bash", "background: $command")
    val job = Jobs.start(command)
    return "started ${job.id} (background). Use job_output(id=\"${job.id}\") to check progress."
}

@Tool("job_list")
@LLMDescription("List background jobs started with job_start with their status and start time.")
fun jobList(): String {
    val all = Jobs.jobs.value
    if (all.isEmpty()) return "No background jobs."
    return all.joinToString("\n") { j ->
        "${j.id} [${j.status}] ${j.command.take(120)} (started ${(System.currentTimeMillis() - j.startedAt) / 1000}s ago)"
    }
}

@Tool("job_output")
@LLMDescription("Get the status and captured output of a background job by id.")
fun jobOutput(
    @LLMDescription("Job id returned by job_start") id: String,
): String {
    val job = Jobs.jobs.value.firstOrNull { it.id == id } ?: return "No such job: $id"
    val out = job.output.let { if (it.length > 6000) it.take(6000) + "\n...[truncated]" else it }
    return "Job ${job.id}: ${job.status}\n${out.ifBlank { "(no output yet)" }}"
}

@Tool("job_kill")
@LLMDescription("Stop/cancel a running background job by id.")
fun jobKill(
    @LLMDescription("Job id returned by job_start") id: String,
): String {
    return if (Jobs.kill(id)) "cancelled $id" else "job $id is not running or does not exist"
}
