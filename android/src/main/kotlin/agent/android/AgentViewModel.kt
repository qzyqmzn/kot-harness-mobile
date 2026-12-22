package agent.android

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import agent.android.data.AgentDatabase
import agent.android.data.AgentRepository
import agent.android.data.SavedPermRule
import agent.android.data.ScheduledTask
import agent.android.data.SessionUsage
import agent.android.data.SettingsStore
import agent.android.data.StoredFolder
import agent.android.data.StoredPreset
import agent.android.data.StoredSession
import agent.android.data.StoredWorkspace
import agent.android.data.TaskRun
import agent.android.data.TodoEntry
import agent.android.data.formatTodoLine
import agent.android.data.parseTodoLine
import agent.media.DocumentText
import agent.media.Mime
import agent.media.Upload
import agent.media.fromBytes
import agent.providers.ApiKeys
import agent.prompt.AgentMode
import agent.prompt.ChatTurn
import agent.prompt.Compaction
import agent.prompt.HistoryWindow
import agent.prompt.PresetSampling
import agent.prompt.SillyTavernPresetParser
import agent.prompt.SkillInfo
import agent.prompt.Skills
import agent.prompt.formatPresetNumber
import agent.tools.ApprovalDecision
import agent.tools.Approvals
import agent.tools.FileToolsWorkspace
import agent.tools.Jobs
import agent.tools.Linux
import agent.tools.Python
import agent.tools.PermEffect
import agent.tools.PermRule
import agent.tools.PermissionPolicy
import agent.tools.Questions
import agent.tools.Shell
import agent.tools.Subagents
import agent.tools.Todos
import agent.tools.Workspace
import agent.tools.read
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Attachment stored in a message: display name plus local image path (for thumbnails). */
data class AttachmentRef(val name: String, val path: String? = null)

fun encodeAttachment(name: String, path: String?): String =
    if (path.isNullOrBlank()) name else "$name|$path"

fun decodeAttachment(raw: String): AttachmentRef {
    val i = raw.lastIndexOf('|')
    return if (i > 0 && raw.substring(i + 1).startsWith("/")) {
        AttachmentRef(raw.substring(0, i), raw.substring(i + 1))
    } else {
        AttachmentRef(raw, null)
    }
}

data class ChatItem(
    val id: Long = 0,
    val role: String, // "user" | "assistant" | "error"
    val text: String,
    val attachments: List<String> = emptyList(),
    val trace: List<String> = emptyList(),
)

data class ApprovalRequest(
    val tool: String,
    val detail: String,
    val answer: CompletableDeferred<ApprovalDecision>,
)

/**
 * A picked-but-not-yet-sent attachment. Only the raw bytes and an image
 * preview copy are kept here: nothing is extracted while picking. Parsing
 * (Ubuntu Python text extraction, inline text decode, uploads/ fallback)
 * happens inside [AgentViewModel.send]'s agent turn once the user submits.
 */
data class PendingUpload(
    val name: String,
    val raw: ByteArray,
    /** Saved local copy of images so thumbnails keep previewing before and after sending. */
    val localPath: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PendingUpload) return false
        return name == other.name && localPath == other.localPath && raw.contentEquals(other.raw)
    }

    override fun hashCode(): Int =
        31 * (31 * name.hashCode() + (localPath?.hashCode() ?: 0)) + raw.contentHashCode()
}

data class WorkspaceFile(
    val path: String,
    val size: Long,
    val modified: Long,
)

/** Pending `question` tool call waiting for the user's answer card. */
data class QuestionRequest(
    val id: Long,
    val question: String,
    val options: List<String>,
    val answer: CompletableDeferred<String>,
)

/** Message queued while a turn is running: steer (seen on the next step) or queue (sent next turn). */
data class QueuedMessage(
    val id: Long,
    val text: String,
    val uploads: List<PendingUpload> = emptyList(),
    val mode: String = "queue",
)

data class UsageInfo(
    val contextUsed: Int = 0,
    val contextLimit: Long = 0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val messageCount: Int = 0,
)

data class TerminalLine(val text: String, val kind: String = "out")

data class TerminalTab(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "终端",
    val lines: List<TerminalLine> = emptyList(),
    val running: Boolean = false,
)

class AgentViewModel(app: Application) : AndroidViewModel(app) {
    private val context = app.applicationContext
    private val repo = AgentRepository(AgentDatabase(context))
    private val settings = SettingsStore(context)
    private val engine = PhoneAgent()

    private val _items = MutableStateFlow<List<ChatItem>>(emptyList())
    val items: StateFlow<List<ChatItem>> = _items.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Live progress while a turn is running ("思考中…", "调用工具：read"). */
    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()

    /** Live work-process steps (attachment parsing, thinking rounds, tool calls) for the running turn. */
    private val _liveSteps = MutableStateFlow<List<TraceStep>>(emptyList())
    val liveSteps: StateFlow<List<TraceStep>> = _liveSteps.asStateFlow()

    private val _approval = MutableStateFlow<ApprovalRequest?>(null)
    val approval: StateFlow<ApprovalRequest?> = _approval.asStateFlow()

    /** Number of picked files currently being read from the content provider (bytes only, no parsing). */
    private val _attaching = MutableStateFlow(0)
    val attaching: StateFlow<Int> = _attaching.asStateFlow()

    private val _sessions = MutableStateFlow<List<StoredSession>>(emptyList())
    /** All conversations across workspaces (drawer groups them by workspaceId). */
    val sessionList: StateFlow<List<StoredSession>> = _sessions.asStateFlow()

    private val _workspaces = MutableStateFlow<List<StoredWorkspace>>(emptyList())
    val workspaces: StateFlow<List<StoredWorkspace>> = _workspaces.asStateFlow()

    private val _currentWorkspaceId = MutableStateFlow("default")
    val currentWorkspaceId: StateFlow<String> = _currentWorkspaceId.asStateFlow()

    private val _todos = MutableStateFlow<List<TodoEntry>>(emptyList())
    val todos: StateFlow<List<TodoEntry>> = _todos.asStateFlow()

    private val _mode = MutableStateFlow(AgentMode.BUILD)
    val mode: StateFlow<AgentMode> = _mode.asStateFlow()

    private val _rules = MutableStateFlow<List<SavedPermRule>>(emptyList())
    val alwaysAllowed: StateFlow<List<SavedPermRule>> = _rules.asStateFlow()

    private val _scheduledTasks = MutableStateFlow<List<ScheduledTask>>(emptyList())
    val scheduledTasks: StateFlow<List<ScheduledTask>> = _scheduledTasks.asStateFlow()

    /** Live partial answer text while the model streams. */
    private val _streamText = MutableStateFlow("")
    val streamText: StateFlow<String> = _streamText.asStateFlow()

    /** Steering/queue messages sent while a turn is running. */
    private val _queued = MutableStateFlow<List<QueuedMessage>>(emptyList())
    val queuedMessages: StateFlow<List<QueuedMessage>> = _queued.asStateFlow()
    private val steerLock = Any()
    private val steerBuffer = mutableListOf<String>()

    /** Pending question card from the `question` tool. */
    private val _question = MutableStateFlow<QuestionRequest?>(null)
    val question: StateFlow<QuestionRequest?> = _question.asStateFlow()

    /** Context usage + session token totals for the composer ring and detail page. */
    private val _usage = MutableStateFlow(UsageInfo())
    val usage: StateFlow<UsageInfo> = _usage.asStateFlow()

    private val _reasoningEffort = MutableStateFlow(settings.reasoningEffort)
    val reasoningEffort: StateFlow<String> = _reasoningEffort.asStateFlow()

    fun setReasoningEffort(value: String) {
        val safe = if (value in setOf("auto", "off", "low", "high", "max")) value else "high"
        _reasoningEffort.value = safe
        settings.reasoningEffort = safe
    }

    private val _folders = MutableStateFlow<List<StoredFolder>>(emptyList())
    val folders: StateFlow<List<StoredFolder>> = _folders.asStateFlow()

    private val _presets = MutableStateFlow<List<StoredPreset>>(emptyList())
    val presets: StateFlow<List<StoredPreset>> = _presets.asStateFlow()

    /** Preset id currently applied to the open conversation (null = none). */
    private val _activePresetId = MutableStateFlow<String?>(null)
    val activePresetId: StateFlow<String?> = _activePresetId.asStateFlow()

    /** Preset id used automatically for new conversations. */
    private val _defaultPreset = MutableStateFlow<String?>(null)
    val defaultPreset: StateFlow<String?> = _defaultPreset.asStateFlow()

    private val _skills = MutableStateFlow<List<SkillInfo>>(emptyList())
    val skills: StateFlow<List<SkillInfo>> = _skills.asStateFlow()

    /** Manual terminal tabs (kept in the ViewModel so commands keep running when leaving the page). */
    private val _terminals = MutableStateFlow<List<TerminalTab>>(emptyList())
    val terminals: StateFlow<List<TerminalTab>> = _terminals.asStateFlow()

    @Volatile
    private var appForeground = true

    private data class PrecomputedSummary(val summary: String, val upto: Long, val baseMaxId: Long)
    private val precomputed = java.util.concurrent.ConcurrentHashMap<String, PrecomputedSummary>()
    private val precomputeInFlight = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    var currentSession: StoredSession? = null
        private set

    /** True once the current session has at least one persisted message. */
    private var currentHasMessages = false

    val providerIds: List<String> = engine.providerIds()
    val providerNames: Map<String, String> = engine.providerDisplayNames()

    var providerId: String = settings.providerId
    var modelId: String = settings.modelId
    var contextLength: String = settings.contextLength.toString()
    var systemPrompt: String = settings.systemPrompt
    var temperature: String = settings.temperature
    var maxIterations: String = settings.maxIterations.ifBlank { "100" }
    var apiKey: String = ""

    private val _models = MutableStateFlow<List<agent.providers.ModelEntry>>(emptyList())
    val models: StateFlow<List<agent.providers.ModelEntry>> = _models.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    fun loadModels(provider: String = providerId) {
        val reg = agent.providers.ProviderRegistry()
        _models.value = reg.listModels(provider)
    }

    private var runJob: Job? = null
    @Volatile
    private var activeTurnId: String? = null
    @Volatile
    private var activeTurnSessionId: String? = null

    init {
        repo.migrateLegacyIfNeeded(context.filesDir)
        migrateLegacyWorkspaceFiles()
        val fallback = repo.ensureDefaultWorkspace()
        val savedWs = repo.getValue("current_workspace")?.takeIf { repo.loadWorkspace(it) != null } ?: fallback.id
        _currentWorkspaceId.value = savedWs
        bindWorkspace()
        repo.deleteEmptySessions()
        cleanupTempFiles()
        refreshWorkspaces()
        refreshSessions()

        // Python runs inside the bundled Ubuntu (PRoot) userland, not embedded
        // in the APK: first use installs python3 + python-docx/openpyxl/pypdf/xlrd.
        Python.inProcessRunner = { code, cwd -> UbuntuPython.run(context, code, cwd) }
        // Virtual Linux: Ubuntu 24.04 via PRoot, /workspace = the active workspace folder.
        Linux.runner = { cmd, timeout ->
            val dir = workspaceDir()
            LinuxRuntime.run(context, cmd, timeout, workspaceOverride = dir, maxOutputChars = 200_000)
        }
        Linux.cancel = { LinuxRuntime.cancelActive() }
        Jobs.runner = { cmd -> Linux.runner?.invoke(cmd, 600) ?: "linux environment unavailable" }
        Jobs.cancel = { Linux.cancel?.invoke(); Shell.cancelActive() }
        // OpenCode-style layered permission rules: defaults → session preset → managed deny → saved fallback.
        Approvals.savedRules = {
            repo.savedPermissionRules().map { PermRule(it.action, it.resource, PermEffect.from(it.effect)) }
        }
        Approvals.sessionRules = { PermissionPolicy.modeRules(currentSession?.permMode ?: settings.defaultPermMode) }
        Approvals.rememberRule = { rule ->
            repo.addSavedPermissionRule(rule.action, rule.resource, rule.effect.label)
            _rules.value = repo.savedPermissionRules()
        }
        // Approvals.ask runs on the agent's background thread: post the card
        // to the UI thread and block only that worker until the user taps.
        // Fail closed: dismissing the card denies.
        engine.setApprover { tool, detail ->
            val sess = currentSession
            val mode = sess?.permMode ?: settings.defaultPermMode
            if (mode == "auto") {
                // "Completely allow" preset for this conversation: skip the card,
                // but Approvals still denies dangerous commands / workspace escapes.
                return@setApprover ApprovalDecision.ALLOW_ONCE
            }
            sess?.let { repo.setPendingKind(it.id, "approval"); refreshSessions() }
            if (!appForeground) Notifier.notifyPending(context, sess?.id, "等待确认", "需要允许：$tool\n$detail")
            val answer = CompletableDeferred<ApprovalDecision>()
            Handler(Looper.getMainLooper()).post {
                _approval.value = ApprovalRequest(tool, detail, answer)
            }
            val decision = try {
                runBlocking { answer.await() }
            } finally {
                sess?.let { runCatching { repo.setPendingKind(it.id, null); refreshSessions() } }
            }
            decision
        }
        // `question` tool: show a native question card and block the tool's IO thread.
        Questions.ask = { question, options ->
            val answer = CompletableDeferred<String>()
            val req = QuestionRequest(System.nanoTime(), question, options, answer)
            val sess = currentSession
            sess?.let { repo.setPendingKind(it.id, "question"); refreshSessions() }
            if (!appForeground) Notifier.notifyPending(context, sess?.id, "等待回答", question)
            Handler(Looper.getMainLooper()).post { _question.value = req }
            try {
                runBlocking { answer.await() }
            } finally {
                sess?.let { runCatching { repo.setPendingKind(it.id, null); refreshSessions() } }
            }
        }
        // `subagent` tool: run a nested child agent in a fresh session.
        Subagents.run = { description, task -> runSubagentBlocking(description, task) }
        _rules.value = repo.savedPermissionRules()
        refreshPresets()
        refreshSkills()
        refreshTasks()
        // In-process scheduler: runs due automation tasks while the app process is alive.
        // WorkManager jobs (AutomationScheduler) take over when the process/activity is gone.
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { AutomationScheduler.sync(context) }
            while (isActive) {
                try { runDueTasks() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                delay(30_000)
            }
        }
        val latest = repo.listSessions(savedWs).firstOrNull { it.parentId == null && !it.archived }
        if (latest != null) openChat(latest.id) else { currentSession = null; currentHasMessages = false; newChat() }
        loadModels()
    }

    // ---- workspaces ----

    fun workspaceDir(id: String = _currentWorkspaceId.value): File =
        File(context.filesDir, "workspaces/$id").apply { mkdirs() }

    private fun bindWorkspace() {
        FileToolsWorkspace.workspace = Workspace(workspaceDir().toPath())
    }

    private fun setCurrentWorkspace(id: String) {
        _currentWorkspaceId.value = id
        repo.setValue("current_workspace", id)
        bindWorkspace()
        refreshFolders()
        refreshSkills()
    }

    /** Moves the pre-workspace filesDir/workspace files into the default workspace folder. */
    private fun migrateLegacyWorkspaceFiles() {
        val legacy = File(context.filesDir, "workspace")
        if (!legacy.isDirectory) return
        val target = workspaceDir("default")
        legacy.listFiles().orEmpty().forEach { f ->
            val dest = File(target, f.name)
            if (!dest.exists()) {
                if (!f.renameTo(dest)) {
                    runCatching { f.copyRecursively(dest, overwrite = true); f.deleteRecursively() }
                }
            }
        }
        if (legacy.listFiles().orEmpty().isEmpty()) legacy.delete()
    }

    fun createWorkspace(name: String) {
        val w = repo.createWorkspace(name)
        workspaceDir(w.id)
        setCurrentWorkspace(w.id)
        currentSession = null
        currentHasMessages = false
        refreshWorkspaces()
        newChat()
    }

    fun openWorkspace(id: String) {
        if (repo.loadWorkspace(id) == null) return
        setCurrentWorkspace(id)
        val latest = repo.listSessions(id).firstOrNull()
        if (latest != null) openChat(latest.id) else {
            currentSession = null
            currentHasMessages = false
            newChat()
        }
        refreshWorkspaces()
    }

    fun renameWorkspace(id: String, name: String) {
        if (name.isBlank()) return
        repo.renameWorkspace(id, name.trim().take(40))
        refreshWorkspaces()
    }

    /** Returns false when this is the last workspace (keep at least one). */
    fun deleteWorkspace(id: String): Boolean {
        if (repo.workspaces().size <= 1) return false
        repo.deleteWorkspace(id)
        runCatching { workspaceDir(id).deleteRecursively() }
        if (_currentWorkspaceId.value == id) {
            val next = repo.workspaces().firstOrNull() ?: repo.ensureDefaultWorkspace()
            setCurrentWorkspace(next.id)
            currentSession = null
            currentHasMessages = false
            val latest = repo.listSessions(next.id).firstOrNull()
            if (latest != null) openChat(latest.id) else newChat()
        }
        refreshWorkspaces()
        refreshSessions()
        return true
    }

    private fun refreshWorkspaces() {
        _workspaces.value = repo.workspaces()
    }

    private fun refreshSessions() {
        _sessions.value = repo.listSessions()
        _activePresetId.value = currentSession?.preset
    }

    private fun refreshFolders() {
        _folders.value = repo.folders(_currentWorkspaceId.value)
    }

    private fun refreshPresets() {
        _presets.value = repo.presets()
        _defaultPreset.value = repo.defaultPresetId()
    }

    fun refreshSkills() {
        _skills.value = Skills.discover(workspaceDir())
    }

    // ---- sessions ----

    fun newChat() {
        val cur = currentSession
        if (cur != null && !currentHasMessages && cur.workspaceId == _currentWorkspaceId.value) {
            // Reuse the empty draft instead of piling up empty sessions in the drawer.
            Todos.reset()
            _todos.value = emptyList()
            _mode.value = AgentMode.BUILD
            cur.mode = "build"
            cur.title = "New chat"
            var dp = settings.defaultPermMode
            cur.permMode = dp
            repo.setPermMode(cur.id, dp)
            cur.preset = null
            repo.setSessionPreset(cur.id, null)
            val defaultPreset = repo.defaultPresetId()?.let { id -> repo.presets().firstOrNull { it.id == id } }
            if (defaultPreset != null) {
                cur.preset = defaultPreset.id
                repo.setSessionPreset(cur.id, defaultPreset.id)
                dp = defaultPreset.permissions.ifBlank { "ask" }
                cur.permMode = dp
                repo.setPermMode(cur.id, dp)
            }
            repo.setSessionMode(cur.id, "build")
            repo.renameSession(cur.id, "New chat")
            _items.value = emptyList()
            refreshSessions()
            refreshWorkspaces()
            return
        }
        Todos.reset()
        val created = repo.newSession(workspaceId = _currentWorkspaceId.value)
        val dp = settings.defaultPermMode
        if (dp != "ask") {
            repo.setPermMode(created.id, dp)
            created.permMode = dp
        }
        val defaultPreset = repo.defaultPresetId()?.let { id -> repo.presets().firstOrNull { it.id == id } }
        if (defaultPreset != null) {
            repo.setSessionPreset(created.id, defaultPreset.id)
            created.preset = defaultPreset.id
            defaultPreset.permissions.takeIf { it != "ask" }?.let {
                repo.setPermMode(created.id, it)
                created.permMode = it
            }
        }
        currentSession = created
        _activePresetId.value = created.preset
        currentHasMessages = false
        _todos.value = emptyList()
        _mode.value = AgentMode.BUILD
        _items.value = emptyList()
        _streamText.value = ""
        refreshSessions()
        refreshWorkspaces()
    }

    fun openChat(id: String) {
        val s = repo.loadSession(id) ?: return
        if (s.workspaceId != _currentWorkspaceId.value) {
            setCurrentWorkspace(s.workspaceId)
            refreshFolders()
            refreshSkills()
        }
        if (activeTurnSessionId != id) recoverInterrupted(id)
        val msgs = repo.messages(id)
        currentSession = s
        _activePresetId.value = s.preset
        currentHasMessages = msgs.isNotEmpty()
        _items.value = msgs.map { ChatItem(it.id, it.role, it.text, it.attachments, it.trace) }
        val loadedTodos = repo.todos(id)
        _todos.value = loadedTodos
        Todos.items.clear()
        Todos.items.addAll(loadedTodos.map { formatTodoLine(it) })
        _mode.value = parseMode(s.mode)
        // Opening a conversation clears its unread/pending markers.
        if (s.unread || s.pendingKind != null) {
            repo.setUnread(id, false); repo.setPendingKind(id, null)
            s.unread = false; s.pendingKind = null
            refreshSessions()
        }
        Notifier.clear(context, id)
        updateUsage()
    }

    fun renameChat(id: String, title: String) {
        if (title.isBlank()) return
        val t = title.trim().take(60)
        repo.renameSession(id, t)
        if (currentSession?.id == id) currentSession?.title = t
        refreshSessions()
    }

    fun deleteChat(id: String) {
        val wasCurrent = currentSession?.id == id
        precomputed.remove(id)
        repo.deleteSession(id)
        if (wasCurrent) {
            currentSession = null
            currentHasMessages = false
            newChat()
        } else {
            refreshSessions()
            refreshWorkspaces()
        }
    }

    fun setMode(mode: AgentMode) {
        _mode.value = mode
        currentSession?.let {
            it.mode = parseModeName(mode)
            repo.setSessionMode(it.id, it.mode)
            // Leaving Plan via the Build/Plan badge also clears a per-conversation "plan" permission preset.
            if (mode == AgentMode.BUILD && it.permMode == "plan") {
                it.permMode = "ask"
                repo.setPermMode(it.id, "ask")
                refreshSessions()
            }
        }
    }

    // ---- settings / provider / rules / memory ----

    fun saveSettings(
        provider: String,
        model: String,
        ctxLen: Long,
        system: String,
        key: String,
        temp: String,
        maxIter: String,
    ) {
        val cleanProvider = provider.trim()
        val cleanModel = model.trim()
        providerId = cleanProvider; modelId = cleanModel; systemPrompt = system
        temperature = temp; maxIterations = maxIter
        settings.providerId = cleanProvider
        settings.modelId = cleanModel
        settings.contextLength = ctxLen
        settings.systemPrompt = system
        settings.temperature = temp
        settings.maxIterations = maxIter
        val cleanKey = ApiKeys.normalize(key)
        if (cleanKey.isNotEmpty()) settings.setApiKey(cleanProvider, cleanKey)
        loadModels()
    }

    fun refreshModels(
        provider: String = providerId,
        keyOverride: String = "",
        onResult: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _refreshing.value = true
            val message: Pair<Boolean, String> = try {
                val key = ApiKeys.normalize(keyOverride.ifBlank { settings.getApiKey(provider).orEmpty() })
                ApiKeys.formatHint(key)?.let { throw IllegalArgumentException(it) }
                val merged = engine.refreshModels(provider, key)
                if (provider == providerId) _models.value = merged
                true to "连接成功，共 ${merged.size} 个模型"
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                false to ApiKeys.friendlyError(provider, e)
            } finally {
                _refreshing.value = false
            }
            launch(Dispatchers.Main) { onResult(message.first, message.second) }
        }
    }

    fun loadApiKeyHint(): Boolean = settings.hasApiKey(providerId)

    fun memoryText(): String = repo.getMemory()

    fun saveMemory(text: String) = repo.setMemory(text)

    fun removeRule(id: Long) {
        repo.removeSavedPermissionRule(id)
        _rules.value = repo.savedPermissionRules()
    }

    fun clearRules() {
        repo.clearSavedPermissionRules()
        _rules.value = repo.savedPermissionRules()
    }

    /** Adds a custom action + resource pattern rule (allow / ask / deny) to the saved fallback layer. */
    fun addPermissionRule(action: String, resource: String, effect: String) {
        val a = action.trim()
        if (a.isEmpty()) {
            emitEvent("规则 action 不能为空")
            return
        }
        val r = resource.trim().ifEmpty { "*" }
        val e = if (effect in setOf("allow", "ask", "deny")) effect else "allow"
        repo.addSavedPermissionRule(a, r, e)
        _rules.value = repo.savedPermissionRules()
        emitEvent("已添加规则：$a $r → $e")
    }

    fun clearAllChats() {
        precomputed.clear()
        repo.deleteAllSessions()
        currentSession = null
        currentHasMessages = false
        newChat()
    }

    // ---- chat ----

    /** Expands a leading `/skill-name` into the skill's instructions and keeps file references visible. */
    private fun expandPrompt(raw: String, dir: File): String {
        var text = raw.trim()
        if (text.startsWith("/")) {
            val token = text.substringAfter('/').substringBefore(' ').substringBefore('\n').trim()
            val skill = token.takeIf { it.isNotEmpty() }?.let { Skills.find(dir, it) }
            if (skill != null) {
                val rest = text.substringAfter(token, "").trim().trimStart(':', '：').trim()
                text = buildString {
                    append("请遵循技能「${skill.name}」的说明完成任务。\n\n")
                    append(skill.body)
                    if (rest.isNotEmpty()) append("\n\n用户任务：$rest")
                }
            }
        }
        // `@path` references to workspace files: tell the model it can read them.
        val refs = Regex("@([A-Za-z0-9_./\\-]+)").findAll(text)
            .map { it.groupValues[1] }
            .filter { it.isNotBlank() && File(dir, it).isFile }
            .distinct().take(10).toList()
        if (refs.isNotEmpty()) {
            text += "\n\n（引用的工作区文件：${refs.joinToString("、")}；需要时用 read 读取）"
        }
        return text
    }

    private fun makeConfig(
        session: StoredSession?,
        dir: File,
        mode: AgentMode,
        maxIterOverride: Int? = null,
    ): ResolvedConfig {
        val preset = session?.preset?.let { id -> repo.presets().firstOrNull { it.id == id } }
        val prov = (preset?.providerId?.takeIf { it.isNotBlank() } ?: providerId).trim()
        val mod = (preset?.modelId?.takeIf { it.isNotBlank() } ?: modelId).trim()
        val key = ApiKeys.normalize(
            settings.getApiKey(prov)?.takeIf { it.isNotBlank() }
                ?: apiKey.ifBlank { settings.getApiKey(providerId).orEmpty() }
        )
        if (key.isBlank()) throw IllegalStateException("先在设置里填写 $prov 的 API Key")
        ApiKeys.formatHint(key)?.let { throw IllegalStateException(it) }
        if (mod.isBlank()) throw IllegalStateException("未选择模型：请点输入栏模型名，或到「设置 → 模型与供应商」选择/填写模型 id")
        return ResolvedConfig(
            providerId = prov,
            modelId = mod,
            contextLength = contextLength.toLongOrNull() ?: 131072,
            apiKey = key,
            systemPrompt = preset?.systemPrompt?.takeIf { it.isNotBlank() } ?: systemPrompt.ifBlank { null },
            workspaceDir = dir,
            temperature = preset?.temperature?.toDoubleOrNull() ?: temperature.toDoubleOrNull(),
            sampling = preset?.sampling ?: PresetSampling(),
            maxIterations = maxIterOverride
                ?: preset?.maxIterations?.coerceIn(1, 200)
                ?: maxIterations.toIntOrNull()?.coerceIn(1, 200) ?: 100,
            mode = mode,
            previousSummary = session?.summary,
            memory = repo.getMemory().ifBlank { null },
            goal = session?.goal?.takeIf { !session.goalPaused && it.isNotBlank() },
            skills = Skills.discover(dir),
            allowSubagents = true,
            presetName = preset?.name,
            reasoningEffort = _reasoningEffort.value,
        )
    }

    private fun drainSteer(): List<String> = synchronized(steerLock) {
        val out = steerBuffer.toList()
        steerBuffer.clear()
        out
    }

    private fun sendWhileBusy(text: String, uploads: List<PendingUpload>, mode: String) {
        val session = currentSession ?: return
        val clean = text.trim().ifEmpty { if (uploads.isEmpty()) return else "请看这些附件" }
        if (mode == "steer" && uploads.isEmpty()) {
            // Interject: persisted in the transcript and the model sees it on the next step.
            synchronized(steerLock) { steerBuffer.add(clean) }
            val uid = repo.addMessage(session.id, "user", clean, turnId = activeTurnId)
            withContextMain { _items.value = _items.value + ChatItem(uid, "user", clean) }
            refreshSessions()
        } else {
            // Queue: shown above the composer, auto-sent when this turn finishes.
            _queued.value = _queued.value + QueuedMessage(System.nanoTime(), clean, uploads, "queue")
        }
    }

    private fun withContextMain(block: () -> Unit) {
        Handler(Looper.getMainLooper()).let { h ->
            if (Looper.myLooper() == Looper.getMainLooper()) block() else h.post(block)
        }
    }

    /** Withdraws a queued message; returns its text so the UI can put it back in the input box. */
    fun withdrawQueued(id: Long): String? {
        val list = _queued.value
        val target = list.firstOrNull { it.id == id } ?: return null
        _queued.value = list.filterNot { it.id == id }
        return target.text
    }

    /** Turns a queued text message into a steer message seen on the next model step. */
    fun promoteQueued(id: Long) {
        val q = _queued.value.firstOrNull { it.id == id } ?: return
        if (q.uploads.isNotEmpty()) {
            emitEvent("带附件的排队消息请等待本轮结束后自动发送")
            return
        }
        _queued.value = _queued.value.filterNot { it.id == id }
        sendWhileBusy(q.text, emptyList(), "steer")
    }

    fun setUnread(id: String, unread: Boolean) {
        repo.setUnread(id, unread)
        refreshSessions()
    }

    fun answerQuestion(answer: String) {
        val req = _question.value ?: return
        req.answer.complete(answer)
        _question.value = null
    }

    fun dismissQuestion() {
        val req = _question.value ?: return
        req.answer.complete("")
        _question.value = null
    }

    fun setForeground(visible: Boolean) {
        appForeground = visible
        if (visible) currentSession?.let { Notifier.clear(context, it.id) }
    }

    fun send(text: String, uploads: List<PendingUpload>, queueMode: String = "auto") {
        if (_busy.value) {
            when (queueMode) {
                "now" -> stopAndSend(text, uploads)
                "queue" -> sendWhileBusy(text, uploads, "queue")
                else -> sendWhileBusy(text, uploads, "steer")
            }
            return
        }
        val session0 = currentSession
        val dir0 = workspaceDir()
        val expanded = expandPrompt(text, dir0)
        val prompt = expanded.ifBlank { "请看这些附件" }
        if (currentSession == null || currentSession?.workspaceId != _currentWorkspaceId.value) newChat()
        val session = currentSession ?: return
        // Clear prompt before persisting a message that could never be sent.
        val presetModel = session.preset?.let { id -> repo.presets().firstOrNull { it.id == id }?.modelId }
            ?.takeIf { it.isNotBlank() }
        if (modelId.isBlank() && presetModel == null) {
            emitEvent("未选择模型：请点输入栏的模型名称，或到「设置 → 模型与供应商」选择/填写模型 id")
            return
        }
        val sessionId = session.id
        val mode = effectiveMode()
        val activeWorkspaceDir = workspaceDir()
        bindWorkspace()
        // Background precomputed checkpoint (OpenCode precompute): if it is valid
        // and the context is now due for compaction, apply it instantly instead
        // of paying for a summarization call before this turn.
        precomputed[sessionId]?.let { pre ->
            val curMsgs = repo.messages(sessionId)
            val valid = pre.upto > session.compactedUpto && pre.upto <= pre.baseMaxId &&
                curMsgs.any { it.id == pre.upto && (it.role == "user" || it.role == "assistant") }
            val est = _usage.value.contextUsed.coerceAtLeast(0) + HistoryWindow.estimateTokens(prompt)
            val ctx = contextLength.toLongOrNull() ?: 131072L
            if (!valid) {
                precomputed.remove(sessionId)
            } else if (Compaction.shouldCompact(est, ctx)) {
                repo.setCompaction(sessionId, pre.summary, pre.upto)
                session.summary = pre.summary
                session.compactedUpto = pre.upto
                precomputed.remove(sessionId)
                refreshSessions()
                updateUsage()
            }
        }
        // Prior turns replayed into this request (only those after the last compaction checkpoint).
        val history = repo.messages(sessionId)
            .filter { it.id > session.compactedUpto && (it.role == "user" || it.role == "assistant") }
            .map { ChatTurn(it.role, it.text, it.id) }
        // Todos live in SQLite per session; load them into the tool state for this turn.
        val savedTodos = repo.todos(sessionId)
        Todos.items.clear()
        Todos.items.addAll(savedTodos.map { formatTodoLine(it) })

        val attachmentRefs = uploads.map { encodeAttachment(it.name, it.localPath) }
        val turnId = UUID.randomUUID().toString()
        activeTurnId = turnId
        activeTurnSessionId = sessionId
        val userId = repo.addMessage(sessionId, "user", prompt, attachments = attachmentRefs, turnId = turnId)
        currentHasMessages = true
        if (session.title == "New chat") {
            val title = prompt.take(24).replace('\n', ' ')
            repo.renameSession(sessionId, title)
            session.title = title
        }
        _items.value = _items.value + ChatItem(userId, "user", prompt, attachments = attachmentRefs)
        _streamText.value = ""
        refreshSessions()
        refreshWorkspaces()
        // ---- live work-process trace (visible in the chat while running) ----
        val live = mutableListOf<TraceStep>()
        val liveLock = Any()
        var thinkingIdx = -1
        fun snapshotLive() {
            _liveSteps.value = synchronized(liveLock) { live.toList() }
        }
        fun addLive(step: TraceStep): Int {
            val idx = synchronized(liveLock) { live.add(step); live.size - 1 }
            snapshotLive()
            return idx
        }
        fun replaceLive(idx: Int, step: TraceStep) {
            synchronized(liveLock) { if (idx in live.indices) live[idx] = step }
            snapshotLive()
        }
        fun onTraceEvent(ev: TraceEvent) {
            val now = System.currentTimeMillis()
            synchronized(liveLock) {
                when (ev) {
                    is TraceEvent.ThinkStart -> {
                        live.add(TraceStep(kind = "think", name = "思考", status = "running", ts = now))
                        thinkingIdx = live.lastIndex
                    }
                    is TraceEvent.ThinkDone -> {
                        val idx = if (thinkingIdx in live.indices && live[thinkingIdx].kind == "think" && live[thinkingIdx].status == "running") {
                            thinkingIdx
                        } else {
                            live.indexOfLast { it.kind == "think" && it.status == "running" }
                        }
                        if (idx >= 0) {
                            val old = live[idx]
                            val raw = if (ev.reasoning.isNotBlank()) ev.reasoning else ev.text
                            val detail = raw.replace(Regex("\\s+"), " ").trim().let {
                                if (it.length > 360) it.take(360) + "…" else it
                            }
                            val usage = buildList {
                                ev.inputTokens?.let { add("输入 $it tokens") }
                                ev.outputTokens?.let { add("输出 $it tokens") }
                            }.joinToString(" · ")
                            live[idx] = old.copy(
                                status = "done",
                                detail = detail,
                                result = usage,
                                durationMs = (now - old.ts).coerceAtLeast(0),
                            )
                        }
                        if (thinkingIdx == idx) thinkingIdx = -1
                        runCatching {
                            repo.addStep(
                                sessionId, turnId, "assistant",
                                data = JSONObject()
                                    .put("text", ev.text)
                                    .put("reasoning", ev.reasoning)
                                    .put("inputTokens", ev.inputTokens ?: JSONObject.NULL)
                                    .put("outputTokens", ev.outputTokens ?: JSONObject.NULL)
                                    .toString(),
                            )
                        }
                    }
                    is TraceEvent.ToolStart -> {
                        if (thinkingIdx in live.indices && live[thinkingIdx].status == "running") {
                            val old = live[thinkingIdx]
                            live[thinkingIdx] = old.copy(
                                status = "done",
                                durationMs = (now - old.ts).coerceAtLeast(0),
                            )
                            thinkingIdx = -1
                        }
                        live.add(
                            TraceStep(
                                kind = "tool", name = ev.name, callId = ev.callId,
                                detail = ev.args, status = "running", ts = now,
                            )
                        )
                        runCatching {
                            repo.addStep(sessionId, turnId, "tool_call", ev.callId, ev.name, JSONObject().put("args", ev.args).toString())
                        }
                    }
                    is TraceEvent.ToolDone -> {
                        val idx = findRunningToolLocked(live, ev)
                        if (idx >= 0) {
                            val old = live[idx]
                            live[idx] = old.copy(
                                status = "done",
                                result = ev.result,
                                durationMs = (now - old.ts).coerceAtLeast(0),
                            )
                        }
                        runCatching {
                            repo.addStep(sessionId, turnId, "tool_result", ev.callId, ev.name, JSONObject().put("isError", false).put("output", ev.result).toString())
                        }
                    }
                    is TraceEvent.ToolFailed -> {
                        val idx = findRunningToolLocked(live, TraceEvent.ToolDone(ev.callId, ev.name, ""))
                        if (idx >= 0) {
                            val old = live[idx]
                            live[idx] = old.copy(
                                status = "failed",
                                result = ev.error,
                                durationMs = (now - old.ts).coerceAtLeast(0),
                            )
                        }
                        runCatching {
                            repo.addStep(sessionId, turnId, "tool_result", ev.callId, ev.name, JSONObject().put("isError", true).put("output", ev.error).toString())
                        }
                    }
                    is TraceEvent.Note -> {
                        live.add(TraceStep(kind = "note", name = "注", detail = ev.text, status = "done", ts = now))
                        runCatching { repo.addStep(sessionId, turnId, "note", data = JSONObject().put("text", ev.text).toString()) }
                    }
                }
            }
            snapshotLive()
        }

        // Parsing is deferred until send: keep raw bytes on the pending list
        // while picking, and only start extraction now, inside this turn.
        _liveSteps.value = emptyList()
        val attachIdx = if (uploads.isNotEmpty()) {
            addLive(
                TraceStep(
                    kind = "attach", name = "解析附件", status = "running",
                    detail = uploads.joinToString("、") { it.name },
                    ts = System.currentTimeMillis(),
                )
            )
        } else -1
        _status.value = if (uploads.isEmpty()) "准备中…" else "正在解析附件…"
        _busy.value = true
        AgentRunService.start(context)

        runJob = viewModelScope.launch(Dispatchers.IO) {
            var lastStatus = ""
            var cancelled = false
            try {
                // The agent turn starts here: resolve picked attachments
                // (Ubuntu Python extraction / inline text / uploads fallback)
                // before sending the turn to the model loop.
                val resolvedUploads: List<Upload> = if (uploads.isEmpty()) emptyList() else {
                    _status.value = "正在解析附件…"
                    val started = System.currentTimeMillis()
                    FileToolsWorkspace.workspace = Workspace(activeWorkspaceDir.toPath())
                    val list = uploads.map { p ->
                        try {
                            resolveAttachment(p, activeWorkspaceDir)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Upload.InlineText(
                                p.name,
                                "附件 ${p.name} 解析失败：${e.message ?: e.javaClass.simpleName}"
                            )
                        }
                    }
                    val summary = list.joinToString("；") { u ->
                        when (u) {
                            is Upload.ImageBytes -> "${u.fileName}（图片）"
                            is Upload.ImageUrl -> "${u.fileName}（图片）"
                            is Upload.DocBytes -> "${u.fileName}（文件）"
                            is Upload.InlineText -> {
                                val first = u.text.lineSequence().firstOrNull().orEmpty()
                                if (first.contains("已保存到工作区") || first.contains("无法直接解析")) "${u.fileName} → uploads/"
                                else "${u.fileName}（提取 ${u.text.length} 字）"
                            }
                        }
                    }.take(220)
                    if (attachIdx >= 0) {
                        val old = synchronized(liveLock) { live.getOrNull(attachIdx) }
                        if (old != null) replaceLive(
                            attachIdx,
                            old.copy(
                                status = "done",
                                result = summary,
                                durationMs = (System.currentTimeMillis() - started).coerceAtLeast(0),
                            ),
                        )
                    }
                    list
                }
                if (uploads.isNotEmpty()) _status.value = "准备中…"
                val cfg = makeConfig(session, activeWorkspaceDir, mode)
                val onStatus: (String) -> Unit = { s ->
                    if (s != lastStatus) {
                        lastStatus = s
                        _status.value = s
                        if (s == "完成工具：todoWrite") syncTodosFromCore(sessionId)
                    }
                }
                val onSummary: suspend (String, Long) -> Unit = { summary, upto ->
                    repo.setCompaction(sessionId, summary, upto)
                    session.summary = summary
                    session.compactedUpto = upto
                    precomputed.remove(sessionId)
                }
                // Attachments (images, PDF, extracted Word/Excel/text) ride in
                // the user message, so they go through the full tool loop too.
                val answer = engine.runText(
                    cfg = cfg,
                    prompt = prompt,
                    history = history,
                    uploads = resolvedUploads,
                    sessionId = sessionId,
                    onStatus = onStatus,
                    onTrace = { ev -> onTraceEvent(ev) },
                    onAnswerDelta = { delta -> _streamText.value = _streamText.value + delta },
                    onStreamReset = { _streamText.value = "" },
                    pollSteer = { drainSteer() },
                    onSummary = onSummary,
                )
                val stepsFinal = synchronized(liveLock) { live.toList() }
                val traceList = stepsFinal.map { TraceCodec.encode(it) }
                // Accumulate token totals from the turn's think steps.
                var addIn = 0L; var addOut = 0L
                for (st in stepsFinal) if (st.kind == "think") {
                    val mi = Regex("输入 (\\d+) tokens").find(st.result)?.groupValues?.get(1)?.toLongOrNull()
                    val mo = Regex("输出 (\\d+) tokens").find(st.result)?.groupValues?.get(1)?.toLongOrNull()
                    if (mi != null) addIn += mi
                    if (mo != null) addOut += mo
                }
                if (addIn > 0 || addOut > 0) repo.addUsage(sessionId, addIn, addOut)
                val finalText = answer.ifBlank { "(空回复)" }
                val assistantId = repo.addMessage(sessionId, "assistant", finalText, traceList, turnId = turnId)
                withContext(Dispatchers.Main) {
                    _items.value = _items.value + ChatItem(assistantId, "assistant", finalText, trace = traceList)
                }
                syncTodosFromCore(sessionId)
                updateUsage()
                withContext(Dispatchers.Main) {
                    refreshSessions()
                    refreshWorkspaces()
                }
                // Near the compaction ceiling? Precompute the next checkpoint in the background.
                maybePrecompute(session, activeWorkspaceDir, mode)
                if (!appForeground) {
                    repo.setUnread(sessionId, true)
                    refreshSessions()
                    Notifier.notifyDone(context, sessionId, session.title, finalText)
                }
            } catch (e: Exception) {
                cancelled = e is CancellationException
                val msg = if (cancelled) "已停止" else ApiKeys.chatError(e).take(2000)
                val errorId = runCatching { repo.addMessage(sessionId, "error", msg, turnId = turnId) }.getOrDefault(0L)
                withContext(Dispatchers.Main) {
                    _items.value = _items.value + ChatItem(errorId, "error", msg)
                    refreshSessions()
                    refreshWorkspaces()
                }
                if (!appForeground && !cancelled) {
                    repo.setUnread(sessionId, true)
                    refreshSessions()
                    Notifier.notifyError(context, sessionId, session.title, msg)
                }
                updateUsage()
            } finally {
                // A pending question/approval belongs to this turn; release any
                // blocked tool thread so cancellation cannot leave it hanging.
                _question.value?.let { it.answer.complete(""); _question.value = null }
                _approval.value?.let { it.answer.complete(ApprovalDecision.DENY); _approval.value = null }
                synchronized(steerLock) { steerBuffer.clear() }
                if (activeTurnId == turnId) {
                    activeTurnId = null
                    activeTurnSessionId = null
                }
                AgentRunService.stop(context)
                withContext(Dispatchers.Main) {
                    _status.value = ""
                    _liveSteps.value = emptyList()
                    _streamText.value = ""
                    _busy.value = false
                }
                if (!cancelled) {
                    val next = _queued.value.firstOrNull()
                    if (next != null) {
                        _queued.value = _queued.value.drop(1)
                        viewModelScope.launch(Dispatchers.Main) {
                            delay(120)
                            send(next.text, next.uploads)
                        }
                    }
                }
            }
        }
    }

    /** Stops the running turn and sends [text] right after it has been cancelled. */
    fun stopAndSend(text: String, uploads: List<PendingUpload>) {
        if (!_busy.value) {
            send(text, uploads)
            return
        }
        stop()
        viewModelScope.launch(Dispatchers.Main) {
            var guard = 0
            while (_busy.value && guard++ < 100) delay(50)
            send(text, uploads)
        }
    }

    /**
     * OpenCode-style background precompute: once a session is within reach of
     * the compaction ceiling, summarize older turns on a worker coroutine and
     * keep the result in memory. The next due send applies it instantly.
     */
    private fun maybePrecompute(session: StoredSession, dir: File, mode: AgentMode) {
        if (precomputed.containsKey(session.id) || session.id in precomputeInFlight) return
        val msgs = repo.messages(session.id)
        val history = msgs.filter { it.id > session.compactedUpto && (it.role == "user" || it.role == "assistant") }
        if (history.size < 3) return
        val ctx = contextLength.toLongOrNull() ?: 131072L
        val used = HistoryWindow.estimateTokens(session.summary.orEmpty()) +
            history.sumOf { HistoryWindow.estimateTokens(it.text) + 4 } + 500
        val turns = history.map { ChatTurn(it.role, it.text, it.id) }
        if (!Compaction.shouldPrecompute(used, ctx)) return
        precomputeInFlight.add(session.id)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cfg = makeConfig(session, dir, mode)
                val res = engine.compactNow(cfg, turns) {}
                if (res != null) {
                    val cur = repo.loadSession(session.id)
                    if (cur != null && cur.compactedUpto == session.compactedUpto && res.second > 0) {
                        val baseMax = history.lastOrNull()?.id ?: 0L
                        if (res.second <= baseMax) precomputed[session.id] = PrecomputedSummary(res.first, res.second, baseMax)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                precomputeInFlight.remove(session.id)
            }
        }
    }

    private fun updateUsage() {
        val s = currentSession
        if (s == null) {
            _usage.value = UsageInfo()
            return
        }
        val msgs = repo.messages(s.id)
        val live = msgs.filter { it.id > s.compactedUpto && (it.role == "user" || it.role == "assistant") }
        val used = HistoryWindow.estimateTokens(s.summary.orEmpty()) +
            live.sumOf { HistoryWindow.estimateTokens(it.text) + 4 } + 400
        val u: SessionUsage = repo.usage(s.id)
        _usage.value = UsageInfo(
            contextUsed = used,
            contextLimit = contextLength.toLongOrNull() ?: 131072,
            inputTokens = u.inputTokens,
            outputTokens = u.outputTokens,
            messageCount = msgs.size,
        )
    }

    private fun runSubagentBlocking(description: String, task: String): String {
        return runBlocking {
            val parent = currentSession
            val parentId = parent?.id.orEmpty()
            val wsId = _currentWorkspaceId.value
            val dir = workspaceDir(wsId)
            val mode = _mode.value
            val child = repo.newSubagentSession(parentId, wsId, description, parseModeName(mode))
            repo.addMessage(child.id, "user", task)
            Subagents.depth += 1
            try {
                val cfg = makeConfig(child, dir, mode, maxIterOverride = 20)
                val answer = engine.runChild(cfg, task, child.id) { s ->
                    _status.value = "子代理：$s"
                }
                repo.addMessage(child.id, "assistant", answer.ifBlank { "(子代理无回复)" })
                refreshSessions()
                answer
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Subagent failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                Subagents.depth = (Subagents.depth - 1).coerceAtLeast(0)
            }
        }
    }

    private fun findRunningToolLocked(live: List<TraceStep>, ev: TraceEvent.ToolDone): Int =
        live.indexOfLast { it.kind == "tool" && it.status == "running" && (it.callId == ev.callId || it.name == ev.name) }

    fun stop() {
        // Kill any running shell/Linux command first so the blocking wait ends.
        Shell.cancelActive()
        Linux.cancel?.invoke()
        // Release any tool thread blocked on an approval/question card.
        _approval.value?.let { it.answer.complete(ApprovalDecision.DENY); _approval.value = null }
        _question.value?.let { it.answer.complete(""); _question.value = null }
        runJob?.cancel()
    }

    fun answerApproval(decision: ApprovalDecision) {
        _approval.value?.answer?.complete(decision)
        _approval.value = null
    }

    private fun syncTodosFromCore(sessionId: String) {
        val entries = Todos.items.map { parseTodoLine(it) }
        repo.replaceTodos(sessionId, entries)
        _todos.value = entries
    }

    /**
     * Durable-parts recovery: a turn that has a persisted user message / steps
     * but no final assistant/error row means the process died mid-turn. Mark it
     * with a recoverable notice instead of silently leaving a dangling prompt.
     */
    private fun recoverInterrupted(sessionId: String) {
        val unfinished = runCatching { repo.unfinishedTurns(sessionId) }.getOrDefault(emptyList())
        if (unfinished.isEmpty()) return
        for (tid in unfinished) {
            val steps = runCatching { repo.steps(sessionId, tid) }.getOrDefault(emptyList())
            val note = "上次任务在运行中被中断（已持久化 ${steps.size} 个步骤）。可点「重新生成」或继续发送消息接着做。"
            runCatching { repo.addMessage(sessionId, "error", note, turnId = tid) }
        }
        refreshSessions()
    }

    /**
     * OpenCode keeps full tool outputs for 7 days (`tool-output.ts`); same here.
     * Stale Python/args scratch files left by a killed process are cleared after
     * one day. Runs once at startup.
     */
    private fun cleanupTempFiles() {
        val now = System.currentTimeMillis()
        val day = 24L * 3600 * 1000
        File(context.filesDir, "workspaces").listFiles().orEmpty().forEach { ws ->
            val tmp = File(ws, ".agent-tmp")
            if (!tmp.isDirectory) return@forEach
            // tool-output: keep 7 days; everything else in .agent-tmp is scratch.
            File(tmp, "tool-output").listFiles().orEmpty().forEach {
                if (now - it.lastModified() > 7 * day) it.delete()
            }
            tmp.listFiles().orEmpty().forEach {
                if (it.isFile && it.parentFile?.name != "tool-output" && now - it.lastModified() > day) it.delete()
            }
        }
    }

    // ---- workspace browsing (current workspace of the active chat) ----

    fun workspaceFiles(): List<WorkspaceFile> {
        val dir = workspaceDir()
        val out = mutableListOf<WorkspaceFile>()
        fun walk(current: File, depth: Int) {
            if (depth > 4 || out.size >= 300) return
            current.listFiles().orEmpty().sortedBy { it.name.lowercase() }.forEach { f ->
                val rel = f.relativeTo(dir).path.replace('\\', '/')
                if (f.name.startsWith(".") && f.isDirectory) return@forEach
                if (f.isDirectory) walk(f, depth + 1)
                else out += WorkspaceFile(rel, f.length(), f.lastModified())
            }
        }
        walk(dir, 1)
        return out.sortedByDescending { it.modified }
    }

    fun previewWorkspaceFile(path: String): String = try {
        val dir = workspaceDir()
        // read_docx / read_xlsx resolve through FileToolsWorkspace: bind the active workspace.
        FileToolsWorkspace.workspace = Workspace(dir.toPath())
        val f = resolveWorkspaceFile(path)
        require(f.isFile) { "不是文件" }
        when (f.extension.lowercase()) {
            "docx", "xlsx", "xls", "pptx", "pdf",
            "epub", "odt", "ods", "odp", "sqlite", "sqlite3", "db", "rtf" -> try {
                // Extract via Python inside Ubuntu (same parser as attachments/read tools).
                val ex = DocumentText.extract(path, maxChars = 40_000)
                when {
                    ex == null -> "二进制文件（${humanSize(f.length())}），无法以文本预览。"
                    ex.kind == "pdf-empty" -> "PDF 无法提取文本（可能是扫描件、加密或损坏文件，${humanSize(f.length())}）。可在对话里让 Agent 用 linux_bash 安装 poppler-utils/OCR 处理。"
                    ex.text.isBlank() -> "(空文档)"
                    else -> ex.text.lines().take(400).joinToString("\n")
                }
            } catch (e: Exception) {
                "读取失败：${e.message ?: e}"
            }
            "png", "jpg", "jpeg", "webp", "gif", "bmp", "zip", "apk", "so" -> "二进制文件（${humanSize(f.length())}），无法以文本预览。"
            else -> {
                require(f.length() <= 400_000) { "文件太大（${humanSize(f.length())}），无法预览" }
                if (!f.canRead()) "无法读取文件（权限不足）" else read(path).lines().take(400).joinToString("\n")
            }
        }
    } catch (e: Exception) {
        "读取失败：${e.message ?: e}"
    }

    fun resolveWorkspaceFile(path: String): File {
        val dir = workspaceDir()
        val f = File(dir, path).canonicalFile
        require(f.path.startsWith(dir.canonicalPath)) { "outside workspace" }
        return f
    }

    fun deleteWorkspaceFile(path: String): Boolean = runCatching { resolveWorkspaceFile(path).delete() }.getOrDefault(false)

    fun humanSize(bytes: Long): String = when {
        bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
        bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    // ---- attachments ----

    /** Saves a copy of picked image bytes so thumbnails survive after sending / restart. */
    private fun saveAttachment(bytes: ByteArray, format: String): String? = try {
        val dir = File(context.filesDir, "attachments").apply { mkdirs() }
        val f = File(dir, "${UUID.randomUUID()}.${format.lowercase()}")
        f.writeBytes(bytes)
        f.absolutePath
    } catch (_: Exception) {
        null
    }

    private val imageExts: Set<String> = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")

    /**
     * Reads a picked file on a worker thread and turns it into a pending
     * [PendingUpload] **without parsing it**. Only the bytes are read; images
     * also get a local copy for thumbnails/preview. Extraction starts later,
     * when the user sends the message (see [send] -> [resolveAttachment]), so
     * picking a big PDF/docx is instant and nothing runs until the agent turn.
     */
    fun loadBytes(uri: Uri, displayName: String, onLoaded: (PendingUpload?) -> Unit) {
        viewModelScope.launch {
            _attaching.value += 1
            val result = withContext(Dispatchers.IO) {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes == null) {
                        _items.value = _items.value + ChatItem(0, "error", "附件读取失败：无法打开文件")
                        null
                    } else {
                        val name = displayName.ifBlank { "file" }.replace('|', '_')
                        val ext = name.substringAfterLast('.', "").lowercase()
                        val media = Mime.detectMedia(bytes)
                        // Image preview thumbnails: keep a local copy now; that is
                        // just a file copy, not document parsing.
                        val localPath = if (ext in imageExts || Mime.imageFormat(media.orEmpty()).isNotEmpty()) {
                            val format = if (ext in imageExts) ext else Mime.imageFormat(media.orEmpty())
                            saveAttachment(bytes, format)
                        } else null
                        PendingUpload(name, bytes, localPath)
                    }
                } catch (e: Exception) {
                    _items.value = _items.value + ChatItem(0, "error", "附件读取失败：${e.message ?: e.javaClass.simpleName}")
                    null
                }
            }
            _attaching.value = (_attaching.value - 1).coerceAtLeast(0)
            if (result != null) onLoaded(result)
        }
    }

    /**
     * Resolves one pending attachment into an [Upload] when the message is
     * sent (never while picking):
     * - images (extension/magic bytes) -> vision part;
     * - everything else -> text extraction via Ubuntu Python
     *   (PDF/docx/xlsx/xls/pptx/epub/odt/rtf/sqlite/HTML/UTF-8/GBK/UTF-16/...);
     * - formats Python cannot parse (old .doc, rar/7z, corrupt/encrypted, ...)
     *   are saved under `<workspace>/uploads/` with a hint for run_python /
     *   linux_bash instead of failing the upload.
     */
    private fun resolveAttachment(p: PendingUpload, workspace: File): Upload {
        val name = p.name
        val bytes = p.raw
        val ext = name.substringAfterLast('.', "").lowercase()
        val media = Mime.detectMedia(bytes)
        // 1) Images (extension or magic bytes) -> vision part.
        if (ext in imageExts || Mime.imageFormat(media.orEmpty()).isNotEmpty()) {
            val upload = try { fromBytes(name, bytes) } catch (_: Exception) { null } as? Upload.ImageBytes
            if (upload != null) return upload
        }
        // 2) Everything else is parsed by a Python script in the Ubuntu Linux
        //    environment; the app has no parser of its own.
        val tmpDir = File(workspace, ".agent-tmp").apply { mkdirs() }
        val suffix = if (ext.isNotEmpty() && ext.length <= 8) ".$ext" else ""
        val tmp = File(tmpDir, "ingest_${UUID.randomUUID()}$suffix")
        try {
            tmp.writeBytes(bytes)
            val rel = ".agent-tmp/${tmp.name}"
            val ex = DocumentText.extract(rel, maxChars = 180_000)
            if (ex != null && ex.kind != "pdf-empty" && ex.text.isNotBlank()) {
                val header = when (ex.kind) {
                    "pdf" -> "（PDF 文档 ${name} 的提取文本，共 ${ex.text.length} 字符）"
                    "docx" -> "（Word 文档 ${name} 的提取文本）"
                    "xlsx" -> "（Excel 表格 ${name} 的提取内容）"
                    "pptx" -> "（PowerPoint 演示文稿 ${name} 的提取文本）"
                    "epub" -> "（EPUB 电子书 ${name} 的提取文本）"
                    "odt", "odp" -> "（OpenDocument 文档 ${name} 的提取文本）"
                    "ods" -> "（OpenDocument 表格 ${name} 的提取内容）"
                    "sqlite" -> "（SQLite 数据库 ${name} 的表结构与数据摘录）"
                    else -> ""
                }
                return Upload.InlineText(name, listOf(header, ex.text).filter { it.isNotBlank() }.joinToString("\n"))
            }
            if (ex != null && ex.kind == "pdf-empty") {
                val saved = saveUploadToWorkspace(name, bytes, workspace)
                val hint = buildString {
                    appendLine("附件 ${name}（PDF，${humanSize(bytes.size.toLong())}）没有可提取的文本层（可能是扫描件/图片型 PDF），原文件已保存到工作区 `$saved`。")
                    appendLine("请用工具继续处理：先试 `run_python`（Ubuntu 的 python3 自带 pypdf、openpyxl 等）；图片型 PDF 可在 `linux_bash` 里 `apt-get update && apt-get install -y --no-install-recommends poppler-utils` 后用 `pdftoppm` 转成图片再查看/OCR，或安装 tesseract-ocr。")
                }
                return Upload.InlineText(name, hint)
            }
        } catch (e: Exception) {
            // Parse error (encrypted / corrupt / first-run bootstrap failure):
            // fall through and hand the saved file to the agent.
        } finally {
            tmp.delete()
        }
        // 3) Unknown binary or parse failure: keep the file in the workspace
        //    and tell the agent to inspect it with Python / Ubuntu tools.
        val saved = saveUploadToWorkspace(name, bytes, workspace)
        val listing = zipListing(bytes)
        val hint = buildString {
            appendLine("附件 ${name}（${humanSize(bytes.size.toLong())}）无法直接解析为文本，原文件已保存到工作区 `$saved`。")
            if (listing != null) appendLine("这是压缩包，内含：\n$listing")
            appendLine("请用工具继续读取：先尝试 `run_python`（Ubuntu 的 python3，已装 python-docx、openpyxl、pypdf、xlrd，可用 zipfile 等标准库），或使用 `linux_bash`（真实 Ubuntu 24.04，可 `apt-get update && apt-get install -y --no-install-recommends <工具>`，如 poppler-utils、antiword、catdoc、unzip、libreoffice；也可 pip 安装库）转换后再读。")
        }
        return Upload.InlineText(name, hint)
    }

    /** Copies an attachment into the workspace's uploads/ folder; returns its relative path. */
    private fun saveUploadToWorkspace(name: String, bytes: ByteArray, workspace: File): String {
        val dir = File(workspace, "uploads").apply { mkdirs() }
        val safe = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file" }
        var target = File(dir, safe)
        if (target.exists() && !(target.length() == bytes.size.toLong() && target.readBytes().contentEquals(bytes))) {
            val base = safe.substringBeforeLast('.', safe)
            val ext = if (safe.contains('.')) "." + safe.substringAfterLast('.') else ""
            var n = 1
            while (target.exists()) {
                target = File(dir, "${base}_$n$ext")
                n++
            }
        }
        if (!target.exists()) target.writeBytes(bytes)
        return "uploads/${target.name}"
    }

    /** Names inside a zip/office archive so the model knows what an unknown binary archive contains. */
    private fun zipListing(bytes: ByteArray): String? {
        if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return null
        return try {
            val names = mutableListOf<String>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var guard = 0
                while (guard++ < 100) {
                    val e = zip.nextEntry ?: break
                    names += e.name
                }
            }
            if (names.isEmpty()) null
            else names.take(60).joinToString("\n") { "  - $it" } + if (names.size > 60) "\n  ...（共 ${names.size} 项）" else ""
        } catch (_: Exception) {
            null
        }
    }

    fun queryDisplayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0) ?: "file"
        }
        return uri.lastPathSegment ?: "file"
    }

    fun shareTranscript(): String {
        val title = currentSession?.title?.takeIf { it.isNotBlank() } ?: "chat"
        val text = buildString {
            appendLine("# KotHarness · $title")
            appendLine()
            _items.value.forEach { item ->
                val who = when (item.role) {
                    "user" -> "用户"
                    "assistant" -> "助手"
                    "error" -> "错误"
                    else -> item.role
                }
                val names = item.attachments.map { decodeAttachment(it).name }.filter { it.isNotBlank() }
                if (names.isNotEmpty()) appendLine("$who（附件：${names.joinToString("、")}）：")
                else appendLine("$who：")
                appendLine(item.text.trim())
                appendLine()
            }
        }.trim()
        // Stay well under the Binder transaction limit for huge conversations.
        return if (text.length > 400_000) text.take(400_000) + "\n\n…（内容过长，已截断）" else text
    }

    // ---- transient UI events (toasts) ----
    private val _event = MutableStateFlow<String?>(null)
    val event: StateFlow<String?> = _event.asStateFlow()
    private fun emitEvent(message: String) { _event.value = message }
    fun consumeEvent() { _event.value = null }

    // ---- session management: pin / archive / folders / search / batch ----

    fun setPinned(id: String, pinned: Boolean) {
        repo.setPinned(id, pinned)
        refreshSessions()
    }

    fun setArchived(id: String, archived: Boolean) {
        repo.setArchived(id, archived)
        if (currentSession?.id == id) currentSession?.archived = archived
        refreshSessions()
    }

    fun setFolder(id: String, folderId: String?) {
        repo.setFolder(id, folderId)
        refreshSessions()
    }

    fun createFolder(name: String, emoji: String, color: String) {
        if (name.isBlank()) return
        repo.createFolder(_currentWorkspaceId.value, name, emoji, color)
        refreshFolders()
    }

    fun deleteFolder(id: String) {
        repo.deleteFolder(id)
        refreshFolders()
        refreshSessions()
    }

    fun batchArchive(ids: Collection<String>, archived: Boolean) {
        ids.forEach { repo.setArchived(it, archived) }
        refreshSessions()
    }

    fun batchMove(ids: Collection<String>, folderId: String?) {
        ids.forEach { repo.setFolder(it, folderId) }
        refreshSessions()
    }

    fun batchDelete(ids: Collection<String>) {
        val currentId = currentSession?.id
        ids.forEach { repo.deleteSession(it) }
        if (currentId != null && currentId in ids) {
            currentSession = null
            currentHasMessages = false
            newChat()
        }
        refreshSessions()
        refreshWorkspaces()
    }

    fun searchSessions(query: String): List<StoredSession> =
        if (query.isBlank()) repo.listSessions() else repo.searchSessions(query)

    fun subagentChildren(parentId: String): List<StoredSession> =
        repo.listSessions().filter { it.parentId == parentId }.sortedBy { it.createdAt }

    // ---- per-conversation settings: permission preset, goal, agent preset ----

    fun setPermMode(mode: String) {
        val s = currentSession ?: return
        val safe = if (mode in setOf("ask", "auto", "plan")) mode else "ask"
        s.permMode = safe
        repo.setPermMode(s.id, safe)
        if (safe == "plan" && _mode.value != AgentMode.PLAN) setMode(AgentMode.PLAN)
        emitEvent(
            when (safe) {
                "auto" -> "本对话权限：自动允许执行（危险命令仍会拒绝）"
                "plan" -> "本对话权限：只读 / Plan (只允许只读工具)"
                else -> "本对话权限：每次询问"
            }
        )
    }

    /** Called before sending when the conversation is in the "只读 / Plan" permission preset. */
    private fun effectiveMode(): AgentMode = if (currentSession?.permMode == "plan") AgentMode.PLAN else _mode.value

    fun setGoal(text: String?) {
        val s = currentSession ?: return
        val clean = text?.trim()?.takeIf { it.isNotEmpty() }
        s.goal = clean
        if (clean == null) s.goalPaused = false
        repo.setGoal(s.id, clean, s.goalPaused)
        refreshSessions()
    }

    fun setGoalPaused(paused: Boolean) {
        val s = currentSession ?: return
        s.goalPaused = paused
        repo.setGoal(s.id, s.goal, paused)
        refreshSessions()
    }

    fun selectModel(id: String) {
        if (id.isBlank()) return
        modelId = id
        settings.modelId = id
        emitEvent("已切换模型：$id")
    }

    fun savePreset(p: StoredPreset) {
        repo.savePreset(p)
        refreshPresets()
    }

    /**
     * Imports a SillyTavern-format Chat Completion preset JSON as an Agent preset:
     * enabled prompt blocks become the system prompt, sampling numbers become
     * preset parameters. No built-in templates are added.
     * Returns (ok, message) for direct UI feedback.
     */
    fun importSillyTavernPreset(jsonText: String, fileName: String?): Pair<Boolean, String> {
        return try {
            val parsed = SillyTavernPresetParser.parse(jsonText, fileName)
            var name = parsed.name
            val existingNames = _presets.value.map { it.name }.toSet()
            if (name in existingNames) {
                var i = 2
                while ("$name ($i)" in existingNames) i++
                name = "$name ($i)"
            }
            val temperatureText = parsed.temperature?.let { formatPresetNumber(it) }
            val preset = StoredPreset(
                name = name,
                description = "从酒馆预设 JSON 导入" + if (parsed.warnings.isNotEmpty()) "：" + parsed.warnings.joinToString("；") else "",
                systemPrompt = parsed.systemPrompt,
                temperature = temperatureText,
                sampling = parsed.sampling,
            )
            repo.savePreset(preset)
            refreshPresets()
            val parts = buildList {
                add("系统提示 ${parsed.systemPrompt.length} 字")
                temperatureText?.let { add("温度 $it") }
                parsed.sampling.summary().takeIf { it.isNotBlank() }?.let { add(it) }
                parsed.warnings.forEach { add("提示：$it") }
            }
            true to "已导入预设「$name」（${parts.joinToString("；")}）"
        } catch (e: Exception) {
            false to "导入失败：${e.message ?: "无法解析该 JSON"}"
        }
    }

    fun deletePreset(id: String) {
        repo.deletePreset(id)
        if (repo.defaultPresetId() == id) repo.setDefaultPreset(null)
        repo.clearPresetReferences(id)
        if (currentSession?.preset == id) currentSession?.preset = null
        refreshPresets()
        refreshSessions()
    }

    fun setDefaultPreset(id: String?) {
        repo.setDefaultPreset(id)
        refreshPresets()
    }

    fun defaultPresetId(): String? = repo.defaultPresetId()

    /** Applies (or clears, with null) the preset on the open conversation; false when no session is open. */
    fun applyPresetToCurrent(id: String?): Boolean {
        val s = currentSession ?: return false
        s.preset = id
        _activePresetId.value = id
        repo.setSessionPreset(s.id, id)
        val p = id?.let { pid -> repo.presets().firstOrNull { it.id == pid } }
        if (p != null) {
            s.permMode = p.permissions
            repo.setPermMode(s.id, p.permissions)
        }
        refreshSessions()
        return true
    }

    // ---- message actions: regenerate / edit-resend / fork ----

    private fun reloadCurrentItems() {
        val s = currentSession ?: return
        val msgs = repo.messages(s.id)
        _items.value = msgs.map { ChatItem(it.id, it.role, it.text, it.attachments, it.trace) }
        currentHasMessages = msgs.isNotEmpty()
        updateUsage()
    }

    /** Removes [messageId] and everything after it, then resends [newText] as a fresh user turn. */
    fun editAndResend(messageId: Long, newText: String) {
        if (_busy.value) return
        val s = currentSession ?: return
        val msgs = repo.messages(s.id)
        val idx = msgs.indexOfFirst { it.id == messageId }
        if (idx < 0) return
        val prevId = if (idx == 0) 0L else msgs[idx - 1].id
        precomputed.remove(s.id)
        repo.truncateMessagesAfter(s.id, prevId)
        reloadCurrentItems()
        send(newText, emptyList())
    }

    /** Drops the last assistant/error reply and the last user message, then asks again. */
    fun regenerateLast() {
        if (_busy.value) return
        val s = currentSession ?: return
        val msgs = repo.messages(s.id)
        val lastUser = msgs.indexOfLast { it.role == "user" }
        if (lastUser < 0) return
        val prompt = msgs[lastUser].text
        val prevId = if (lastUser == 0) 0L else msgs[lastUser - 1].id
        precomputed.remove(s.id)
        repo.truncateMessagesAfter(s.id, prevId)
        reloadCurrentItems()
        send(prompt, emptyList())
    }

    /** Forks the current conversation at [messageId] into a new chat and opens it. */
    fun forkFromMessage(messageId: Long) {
        val s = currentSession ?: return
        val forked = repo.forkSession(s.id, messageId) ?: run {
            emitEvent("分叉失败：找不到会话")
            return
        }
        refreshSessions()
        if (forked.workspaceId != _currentWorkspaceId.value) {
            setCurrentWorkspace(forked.workspaceId)
            refreshFolders()
            refreshSkills()
        }
        openChat(forked.id)
        emitEvent("已从该消息分叉为新对话")
    }

    /** Builds a short reference quote to insert into the input for `@` session mentions. */
    fun sessionReference(id: String): String? {
        val s = repo.loadSession(id) ?: return null
        val last = repo.messages(id).lastOrNull {
            it.id > s.compactedUpto && (it.role == "assistant" || it.role == "user")
        } ?: return null
        val who = if (last.role == "user") "用户" else "助手"
        return "引用对话「${s.title.take(30)}」（$who）：\n${last.text.take(1200)}"
    }

    // ---- slash commands ----

    /** `/compress`: manually fold older turns into a checkpoint right now. */
    fun compressNow() {
        if (_busy.value) {
            emitEvent("任务运行中，稍后再压缩")
            return
        }
        val s = currentSession ?: return
        val dir = workspaceDir()
        val history = repo.messages(s.id)
            .filter { it.id > s.compactedUpto && (it.role == "user" || it.role == "assistant") }
            .map { ChatTurn(it.role, it.text, it.id) }
        if (history.size < 2) {
            emitEvent("对话太短，无需压缩")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            _status.value = "正在压缩较早的上下文…"
            try {
                val cfg = makeConfig(s, dir, effectiveMode())
                val res = engine.compactNow(cfg, history) { status -> _status.value = status }
                if (res == null) {
                    emitEvent("没有可压缩的较早轮次")
                } else {
                    val (summary, upto) = res
                    repo.setCompaction(s.id, summary, upto)
                    s.summary = summary
                    s.compactedUpto = upto
                    precomputed.remove(s.id)
                    refreshSessions()
                    updateUsage()
                    emitEvent("已压缩到第 $upto 条消息（保留最近原文）")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitEvent("压缩失败：${e.message ?: e.javaClass.simpleName}")
            } finally {
                withContext(Dispatchers.Main) {
                    _status.value = ""
                    _busy.value = false
                }
            }
        }
    }

    // ---- export / save / translate ----

    /** Builds a ZIP with transcript.md + session.json + messages.json and returns the file. */
    private fun buildSessionExport(session: StoredSession): File {
        val dir = File(workspaceDir(), ".agent-tmp/exports").apply { mkdirs() }
        val safeTitle = session.title.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(24).ifBlank { "chat" }
        val file = File(dir, "kotharness-$safeTitle-${System.currentTimeMillis()}.zip")
        val msgs = repo.messages(session.id)
        val transcript = buildString {
            appendLine("# KotHarness · ${session.title}")
            appendLine()
            msgs.forEach { m ->
                val who = when (m.role) { "user" -> "用户"; "assistant" -> "助手"; "error" -> "错误"; else -> m.role }
                val names = m.attachments.map { decodeAttachment(it).name }.filter { it.isNotBlank() }
                if (names.isNotEmpty()) appendLine("## $who（附件：${names.joinToString("、")}）") else appendLine("## $who")
                appendLine(m.text)
                appendLine()
            }
        }
        val summaryJson = JSONObject().apply {
            put("id", session.id)
            put("title", session.title)
            put("workspaceId", session.workspaceId)
            put("createdAt", session.createdAt)
            put("updatedAt", session.updatedAt)
            put("mode", session.mode)
            put("summary", session.summary ?: JSONObject.NULL)
            put("compactedUpto", session.compactedUpto)
            put("goal", session.goal ?: JSONObject.NULL)
        }
        val messagesJson = JSONArray()
        msgs.forEach { m ->
            messagesJson.put(JSONObject().apply {
                put("id", m.id); put("role", m.role); put("text", m.text)
                put("createdAt", m.createdAt)
                put("attachments", JSONArray(m.attachments))
                put("trace", JSONArray(m.trace))
            })
        }
        ZipOutputStream(file.outputStream().buffered()).use { z ->
            fun put(name: String, content: String) {
                z.putNextEntry(ZipEntry(name)); z.write(content.toByteArray(Charsets.UTF_8)); z.closeEntry()
            }
            put("transcript.md", transcript)
            put("session.json", summaryJson.toString(2))
            put("messages.json", messagesJson.toString(2))
        }
        return file
    }

    fun exportSession(share: Boolean) {
        val s = currentSession ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = buildSessionExport(s)
                withContext(Dispatchers.Main) {
                    if (share) Storage.shareFile(context, file, "分享会话日志", "application/zip")
                    else {
                        val saved = Storage.saveFileToDownloads(context, file, "kotharness-${s.title.take(20)}.zip")
                        emitEvent("已导出到 $saved")
                    }
                }
            } catch (e: Exception) {
                emitEvent("导出失败：${e.message ?: e}")
            }
        }
    }

    fun saveImagePathToGallery(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val saved = Storage.saveImageToGallery(context, File(path), File(path).name)
                emitEvent("已保存到相册：$saved")
            } catch (e: Exception) {
                emitEvent("保存失败：${e.message ?: e}")
            }
        }
    }

    fun saveWorkspaceFileToDownloads(path: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = resolveWorkspaceFile(path)
                val saved = Storage.saveFileToDownloads(context, file)
                emitEvent("已保存到 $saved")
            } catch (e: Exception) {
                emitEvent("保存失败：${e.message ?: e}")
            }
        }
    }

    /** Translates a thinking step to Chinese with a one-shot model call. */
    fun translateText(text: String, onResult: (String?) -> Unit) {
        val s = currentSession
        val dir = workspaceDir()
        viewModelScope.launch(Dispatchers.IO) {
            val out = try {
                val cfg = makeConfig(s, dir, effectiveMode(), maxIterOverride = 4)
                engine.simpleAsk(cfg, "把用户给出的内容翻译成简体中文，保留代码、路径、标识符和技术术语，只输出译文。", text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            withContext(Dispatchers.Main) { onResult(out) }
        }
    }

    // ---- manual multi-tab terminal ----

    fun openTerminalTab(): String {
        val tab = TerminalTab(title = "终端 ${_terminals.value.size + 1}")
        _terminals.value = _terminals.value + tab
        return tab.id
    }

    fun closeTerminalTab(id: String) {
        val tab = _terminals.value.firstOrNull { it.id == id }
        if (tab?.running == true) {
            Linux.cancel?.invoke()
            Shell.cancelActive()
        }
        _terminals.value = _terminals.value.filterNot { it.id == id }
    }

    private fun updateTerminal(id: String, transform: (TerminalTab) -> TerminalTab) {
        _terminals.value = _terminals.value.map { if (it.id == id) transform(it) else it }
    }

    fun runTerminalCommand(tabId: String, command: String) {
        val cmd = command.trim()
        if (cmd.isEmpty()) return
        val tab = _terminals.value.firstOrNull { it.id == tabId } ?: return
        if (tab.running) {
            emitEvent("该终端正在运行命令")
            return
        }
        updateTerminal(tabId) {
            it.copy(lines = it.lines + TerminalLine("$ $cmd", "cmd"), running = true)
        }
        viewModelScope.launch(Dispatchers.IO) {
            val dir = workspaceDir()
            val output = try {
                val runner = Linux.runner
                if (runner != null) runner(cmd, 180)
                else {
                    val p = ProcessBuilder(Shell.commandFor(cmd)).directory(dir).redirectErrorStream(true).start()
                    val out = p.inputStream.bufferedReader().use { it.readText() }
                    if (p.waitFor() == 0) out else "Exit ${p.exitValue()}\n$out"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "错误：${e.message ?: e.javaClass.simpleName}"
            }
            updateTerminal(tabId) {
                it.copy(
                    lines = it.lines + TerminalLine(output.trimEnd().ifBlank { "(无输出)" }, "out"),
                    running = false,
                )
            }
        }
    }

    fun stopTerminal(tabId: String) {
        Linux.cancel?.invoke()
        Shell.cancelActive()
    }

    fun clearTerminal(tabId: String) {
        updateTerminal(tabId) { it.copy(lines = emptyList()) }
    }

    // ---- preferences for chat features ----

    fun defaultPermMode(): String = settings.defaultPermMode

    fun setDefaultPermMode(mode: String) {
        settings.defaultPermMode = mode
    }

    fun saveMemoryAndPrompt() { /* kept for SettingsScreen compatibility */ }

    // ---- automation (scheduled tasks) ----

    private fun refreshTasks() {
        _scheduledTasks.value = repo.scheduledTasks()
    }

    fun createScheduledTask(name: String, prompt: String, intervalMinutes: Int) {
        if (prompt.isBlank()) return
        val task = repo.createScheduledTask(_currentWorkspaceId.value, name, prompt, intervalMinutes)
        refreshTasks()
        viewModelScope.launch(Dispatchers.IO) { runCatching { AutomationScheduler.scheduleTask(context, task) } }
    }

    fun setTaskEnabled(id: String, enabled: Boolean) {
        repo.setTaskEnabled(id, enabled)
        refreshTasks()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { AutomationScheduler.scheduleNext(context, id) }
        }
    }

    fun deleteScheduledTask(id: String) {
        repo.deleteScheduledTask(id)
        refreshTasks()
        viewModelScope.launch(Dispatchers.IO) { runCatching { AutomationScheduler.cancel(context, id) } }
    }

    fun taskRuns(id: String): List<TaskRun> = repo.taskRuns(id)

    fun scheduledSessionId(id: String): String? = repo.scheduledTasks().firstOrNull { it.id == id }?.sessionId

    fun runScheduledTaskNow(id: String) {
        viewModelScope.launch(Dispatchers.IO) { executeScheduledTask(id) }
    }

    private suspend fun runDueTasks() {
        val now = System.currentTimeMillis()
        val due = repo.scheduledTasks().filter { it.enabled && (it.nextRun ?: Long.MAX_VALUE) <= now }
        for (t in due) executeScheduledTask(t.id)
    }

    private suspend fun executeScheduledTask(taskId: String) {
        try {
            AutomationRunner.run(context, taskId, markUnread = !appForeground)
        } finally {
            refreshSessions()
            refreshTasks()
        }
    }

    // ---- diagnostics / backup ----

    fun diagnosticsText(): String = buildString {
        appendLine("KotHarness 诊断信息")
        appendLine("device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) · ${android.os.Build.SUPPORTED_ABIS.joinToString()}")
        appendLine("provider: $providerId · model: $modelId · context: $contextLength · maxSteps: $maxIterations")
        appendLine("workspaces: ${repo.workspaces().size} · sessions: ${repo.listSessions().size} · rules: ${repo.permissionRules().size}")
        appendLine("defaultPerm: ${settings.defaultPermMode} · memoryChars: ${repo.getMemory().length} · skills: ${_skills.value.size} · presets: ${_presets.value.size}")
        appendLine("ubuntuRootfs: ${File(context.filesDir, "linux/rootfs/etc/os-release").isFile} · pythonReady: ${File(context.filesDir, "linux/rootfs/usr/bin/python3").isFile}")
    }

    /** Zips agent.db + workspaces into an export file under cache and returns it. */
    fun exportBackup(): File {
        val dir = File(context.filesDir, ".agent-tmp/backups").apply { mkdirs() }
        val out = File(dir, "kotharness-backup-${System.currentTimeMillis()}.zip")
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            fun addFile(entryName: String, file: File) {
                if (!file.isFile) return
                z.putNextEntry(ZipEntry(entryName))
                file.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
            // Flush WAL so agent.db snapshot is consistent.
            runCatching { repo.checkpoint() }
            context.getDatabasePath("agent.db").let { db ->
                addFile("databases/agent.db", db)
                addFile("databases/agent.db-wal", File(db.path + "-wal"))
            }
            val wsRoot = File(context.filesDir, "workspaces")
            wsRoot.walkTopDown().onEnter { it.name != ".agent-tmp" }.forEach { f ->
                if (f.isFile) {
                    val rel = f.relativeTo(wsRoot).path.replace('\\', '/')
                    if (rel.length < 200) addFile("workspaces/$rel", f)
                }
            }
            val attRoot = File(context.filesDir, "attachments")
            if (attRoot.isDirectory) {
                attRoot.walkTopDown().forEach { f ->
                    if (f.isFile) {
                        val rel = f.relativeTo(attRoot).path.replace('\\', '/')
                        if (rel.length < 200) addFile("attachments/$rel", f)
                    }
                }
            }
        }
        return out
    }

    fun backupAndShare() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = exportBackup()
                withContext(Dispatchers.Main) { Storage.shareFile(context, file, "分享数据备份", "application/zip") }
            } catch (e: Exception) {
                emitEvent("备份失败：${e.message ?: e}")
            }
        }
    }

    /**
     * Restores a backup ZIP selected from the system picker. Validates and
     * stages the archive first, then replaces SQLite + workspaces + attachments
     * and relaunches MainActivity so every ViewModel reads the restored data.
     */
    fun restoreBackup(uri: Uri, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        viewModelScope.launch(Dispatchers.IO) {
            if (_busy.value) {
                withContext(Dispatchers.Main) { onResult(false, "当前任务正在运行，请等待结束或停止后再恢复") }
                return@launch
            }
            try {
                val summary = BackupRestore.restore(context, uri) {
                    repo.close()
                    runCatching { AgentRunService.stop(context) }
                    runCatching { AutomationScheduler.cancelAll(context) }
                }
                withContext(Dispatchers.Main) {
                    onResult(true, "已恢复 ${summary.sessions} 个会话、${summary.workspaceFiles} 个工作区文件，正在重新加载…")
                    val launch = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    }
                    runCatching { context.startActivity(launch) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { onResult(false, "恢复失败：${e.message ?: e}") }
            }
        }
    }

    private fun parseMode(raw: String): AgentMode =
        if (raw.equals("plan", ignoreCase = true)) AgentMode.PLAN else AgentMode.BUILD

    private fun parseModeName(mode: AgentMode): String =
        if (mode == AgentMode.PLAN) "plan" else "build"
}
