package agent.android

import android.content.Context
import agent.android.data.AgentDatabase
import agent.android.data.AgentRepository
import agent.android.data.SettingsStore
import agent.prompt.AgentMode
import agent.providers.ApiKeys
import agent.prompt.Skills
import agent.tools.ApprovalDecision
import agent.tools.Approvals
import agent.tools.FileToolsWorkspace
import agent.tools.Jobs
import agent.tools.Linux
import agent.tools.PermEffect
import agent.tools.PermRule
import agent.tools.PermissionPolicy
import agent.tools.Python
import agent.tools.Questions
import agent.tools.Shell
import agent.tools.Workspace
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Runs one scheduled automation task without needing an Activity/ViewModel.
 * Shared by the in-process due-task loop and the WorkManager background worker.
 *
 * Automation sessions use the "auto" permission preset (allows reads/writes/
 * commands) while managed dangerous-command and workspace-escape denies stay
 * enforced. Interactive cards (approval/question) are disabled because nobody
 * is in front of the phone.
 */
object AutomationRunner {
    private val running: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val mutex = Mutex()

    suspend fun run(
        context: Context,
        taskId: String,
        markUnread: Boolean = true,
    ): Boolean = withContext(Dispatchers.IO) {
        if (taskId in running) return@withContext false
        mutex.withLock {
            if (!running.add(taskId)) return@withContext false
            val repo = AgentRepository(AgentDatabase(context))
            val settings = SettingsStore(context)
            var started = System.currentTimeMillis()
            var sessionId: String? = null
            try {
                val task = repo.scheduledTasks().firstOrNull { it.id == taskId } ?: return@withContext false
                val wsId = task.workspaceId
                val dir = File(context.filesDir, "workspaces/$wsId").apply { mkdirs() }
                val session = repo.newSession(wsId)
                sessionId = session.id
                // Unattended: auto preset so tools do not block on approval cards;
                // dangerous commands are still denied by the managed layer.
                repo.setPermMode(session.id, "auto")
                repo.renameSession(session.id, "⏰ ${task.name}".take(60))
                repo.addMessage(session.id, "user", task.prompt)
                started = System.currentTimeMillis()

                val prevAsk = Approvals.ask
                val prevSaved = Approvals.savedRules
                val prevSession = Approvals.sessionRules
                val prevRemember = Approvals.rememberRule
                val prevPy = Python.inProcessRunner
                val prevLinux = Linux.runner
                val prevLinuxCancel = Linux.cancel
                val prevJobs = Jobs.runner
                val prevJobsCancel = Jobs.cancel
                val prevQuestions = Questions.ask
                try {
                    FileToolsWorkspace.workspace = Workspace(dir.toPath())
                    Python.inProcessRunner = { code, cwd -> UbuntuPython.run(context, code, cwd) }
                    Linux.runner = { cmd, timeout ->
                        LinuxRuntime.run(context, cmd, timeout, workspaceOverride = dir, maxOutputChars = 200_000)
                    }
                    Linux.cancel = { LinuxRuntime.cancelActive() }
                    Jobs.runner = { cmd -> Linux.runner?.invoke(cmd, 600) ?: "linux environment unavailable" }
                    Jobs.cancel = {
                        Linux.cancel?.invoke()
                        Shell.cancelActive()
                    }
                    Approvals.ask = { _, _ -> ApprovalDecision.ALLOW_ONCE }
                    Approvals.savedRules = {
                        repo.savedPermissionRules().map { PermRule(it.action, it.resource, PermEffect.from(it.effect)) }
                    }
                    Approvals.sessionRules = { PermissionPolicy.modeRules("auto") }
                    Approvals.rememberRule = {}
                    Questions.ask = { _, _ ->
                        "后台自动任务运行中，用户不在场；请根据已有信息自行判断并继续。"
                    }

                    val prov = settings.providerId
                    val mod = settings.modelId
                    val key = settings.getApiKey(prov)?.takeIf { it.isNotBlank() }
                        ?: throw IllegalStateException("先在设置里填写 $prov 的 API Key")
                    if (mod.isBlank()) throw IllegalStateException("先在设置里选择模型")
                    val cfg = ResolvedConfig(
                        providerId = prov,
                        modelId = mod,
                        contextLength = settings.contextLength,
                        apiKey = key,
                        systemPrompt = settings.systemPrompt.ifBlank { null },
                        workspaceDir = dir,
                        temperature = settings.temperature.toDoubleOrNull(),
                        maxIterations = 25,
                        mode = AgentMode.BUILD,
                        previousSummary = session.summary,
                        memory = repo.getMemory().ifBlank { null },
                        goal = null,
                        skills = Skills.discover(dir),
                        allowSubagents = false,
                        reasoningEffort = settings.reasoningEffort,
                    )
                    val engine = PhoneAgent()
                    val answer = engine.runText(
                        cfg = cfg,
                        prompt = task.prompt,
                        sessionId = session.id,
                        onStatus = {},
                        onTrace = {},
                        onSummary = { sum, upto -> repo.setCompaction(session.id, sum, upto) },
                    )
                    repo.addMessage(session.id, "assistant", answer.ifBlank { "(空回复)" })
                    val done = System.currentTimeMillis()
                    repo.addTaskRun(task.id, started, done, "ok", answer)
                    repo.updateTaskRun(task.id, started, done + task.intervalMinutes * 60_000L, session.id)
                    if (markUnread) repo.setUnread(session.id, true)
                    Notifier.notifyDone(context, session.id, "⏰ ${task.name}", answer)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = ApiKeys.chatError(e)
                    val done = System.currentTimeMillis()
                    repo.addTaskRun(task.id, started, done, "error", msg)
                    repo.updateTaskRun(task.id, started, done + task.intervalMinutes * 60_000L, session.id)
                    if (markUnread) repo.setUnread(session.id, true)
                    Notifier.notifyError(context, session.id, "⏰ ${task.name}", msg)
                } finally {
                    Python.inProcessRunner = prevPy
                    Linux.runner = prevLinux
                    Linux.cancel = prevLinuxCancel
                    Jobs.runner = prevJobs
                    Jobs.cancel = prevJobsCancel
                    Approvals.ask = prevAsk
                    Approvals.savedRules = prevSaved
                    Approvals.sessionRules = prevSession
                    Approvals.rememberRule = prevRemember
                    Questions.ask = prevQuestions
                }
                true
            } finally {
                runCatching { repo.close() }
                running.remove(taskId)
                // Chain the next background wake-up for enabled tasks.
                runCatching { AutomationScheduler.scheduleNext(context, taskId) }
            }
        }
    }
}

/**
 * Enqueues one WorkManager job per enabled automation task at its next run time.
 * WorkManager persists across process death/reboot; the in-process 30s loop in
 * AgentViewModel still fires while the app is open, and the shared running-set
 * in AutomationRunner prevents duplicate execution.
 */
object AutomationScheduler {
    private const val PREFIX = "kotharness_automation_"
    private const val TAG = "kotharness_automation"

    private fun workName(taskId: String) = "$PREFIX$taskId"

    fun sync(context: Context) {
        val repo = AgentRepository(AgentDatabase(context))
        try {
            val tasks = repo.scheduledTasks()
            for (t in tasks) {
                if (t.enabled) scheduleTask(context, t) else cancel(context, t.id)
            }
        } finally {
            repo.close()
        }
    }

    fun scheduleTask(context: Context, task: agent.android.data.ScheduledTask) {
        if (!task.enabled) {
            cancel(context, task.id)
            return
        }
        val now = System.currentTimeMillis()
        val next = task.nextRun ?: (now + task.intervalMinutes * 60_000L)
        val delay = (next - now).coerceAtLeast(0L)
        val req = OneTimeWorkRequestBuilder<AutomationWorker>()
            .setInputData(workDataOf(AutomationWorker.KEY_TASK_ID to task.id))
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(workName(task.id), ExistingWorkPolicy.REPLACE, req)
    }

    fun scheduleNext(context: Context, taskId: String) {
        val repo = AgentRepository(AgentDatabase(context))
        try {
            val t = repo.scheduledTasks().firstOrNull { it.id == taskId }
            if (t != null && t.enabled) scheduleTask(context, t) else cancel(context, taskId)
        } finally {
            repo.close()
        }
    }

    fun cancel(context: Context, taskId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(taskId))
    }

    /** Cancel all automation jobs (used before replacing the database during restore). */
    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG)
    }
}

class AutomationWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.success()
        val repo = AgentRepository(AgentDatabase(applicationContext))
        val task = try {
            repo.scheduledTasks().firstOrNull { it.id == taskId }
        } finally {
            repo.close()
        }
        if (task == null || !task.enabled) {
            AutomationScheduler.cancel(applicationContext, taskId)
            return Result.success()
        }
        // If the in-process loop already ran it, just reschedule for the real nextRun.
        val next = task.nextRun ?: 0L
        if (next > System.currentTimeMillis() + 5_000L) {
            AutomationScheduler.scheduleTask(applicationContext, task)
            return Result.success()
        }
        return try {
            AutomationRunner.run(applicationContext, taskId, markUnread = true)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 下一次仍会按 DB 中的 next_run 重新调度，避免无限 retry 风暴。
            Result.success()
        }
    }

    companion object {
        const val KEY_TASK_ID = "task_id"
    }
}
