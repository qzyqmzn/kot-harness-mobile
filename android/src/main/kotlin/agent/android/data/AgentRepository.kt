package agent.android.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import agent.prompt.PresetSampling
import java.io.File
import java.util.UUID

@Serializable
data class StoredMessage(
    val id: Long = 0,
    val role: String,
    val text: String,
    /** Compact tool trace for this turn, e.g. "调用工具：read". */
    val trace: List<String> = emptyList(),
    /** Attachment refs: "name" for inline docs, "name|/abs/path" for local images. */
    val attachments: List<String> = emptyList(),
    val createdAt: Long = 0,
    /** Groups the user message, steps and final assistant reply of one agent turn. */
    val turnId: String? = null,
)

/** One persisted step/part of an agent turn (durable per-step history for fork/revert/recovery). */
data class StoredStep(
    val id: Long = 0,
    val sessionId: String = "",
    val turnId: String = "",
    val stepIndex: Int = 0,
    val type: String = "", // "assistant" | "tool_call" | "tool_result" | "note"
    val callId: String? = null,
    val name: String? = null,
    val data: String = "{}",
    val createdAt: Long = 0,
)

data class SavedPermRule(
    val id: Long = 0,
    val action: String = "",
    val resource: String = "*",
    val effect: String = "allow",
    val createdAt: Long = 0,
)

@Serializable
data class StoredWorkspace(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "工作区",
    val createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis(),
    val sessionCount: Int = 0,
)

@Serializable
data class StoredSession(
    val id: String = UUID.randomUUID().toString(),
    var title: String = "New chat",
    val createdAt: Long = System.currentTimeMillis(),
    var updatedAt: Long = System.currentTimeMillis(),
    var summary: String? = null,
    /** Messages with id <= compactedUpto are represented by [summary]. */
    var compactedUpto: Long = 0,
    /** "build" or "plan" (OpenCode-style agent profile). */
    var mode: String = "build",
    val messageCount: Int = 0,
    var workspaceId: String = "default",
    var pinned: Boolean = false,
    var archived: Boolean = false,
    var folderId: String? = null,
    var parentId: String? = null,
    var unread: Boolean = false,
    var pendingKind: String? = null,
    /** Permission preset for this conversation: "ask" (default), "auto" (allow mutating tools except dangerous deny), "readonly" is Plan mode. */
    var permMode: String = "ask",
    var goal: String? = null,
    var goalPaused: Boolean = false,
    var preset: String? = null,
)

@Serializable
data class StoredFolder(
    val id: String = UUID.randomUUID().toString(),
    val workspaceId: String = "default",
    var name: String = "文件夹",
    var emoji: String = "",
    var color: String = "",
    var sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

data class SessionUsage(val inputTokens: Long = 0, val outputTokens: Long = 0)

data class ScheduledTask(
    val id: String = UUID.randomUUID().toString(),
    val sessionId: String? = null,
    val workspaceId: String = "default",
    val name: String = "定时任务",
    val prompt: String = "",
    val intervalMinutes: Int = 60,
    val enabled: Boolean = true,
    val lastRun: Long? = null,
    val nextRun: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

data class TaskRun(
    val id: Long = 0,
    val taskId: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val status: String = "ok",
    val result: String = "",
)

@Serializable
data class StoredPreset(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "预设",
    var description: String = "",
    var systemPrompt: String = "",
    var providerId: String? = null,
    var modelId: String? = null,
    var temperature: String? = null,
    var maxIterations: Int? = null,
    var permissions: String = "ask",
    val sampling: PresetSampling = PresetSampling(),
    val createdAt: Long = System.currentTimeMillis(),
)

/** One persisted todo entry (OpenCode todo statuses). */
data class TodoEntry(val content: String, val status: String) {
    companion object {
        const val PENDING = "pending"
        const val IN_PROGRESS = "in_progress"
        const val COMPLETED = "completed"
        const val CANCELLED = "cancelled"
    }
}

fun parseTodoLine(line: String): TodoEntry {
    val t = line.trim()
    val status = when {
        t.startsWith("[~]") -> TodoEntry.IN_PROGRESS
        t.startsWith("[x]") || t.startsWith("[X]") -> TodoEntry.COMPLETED
        t.startsWith("[-]") -> TodoEntry.CANCELLED
        else -> TodoEntry.PENDING
    }
    val content = when {
        t.startsWith("[") && t.length > 3 && t[2] == ']' -> t.substring(3).trim()
        else -> t
    }
    return TodoEntry(content.ifBlank { t }, status)
}

fun formatTodoLine(entry: TodoEntry): String {
    val mark = when (entry.status) {
        TodoEntry.IN_PROGRESS -> "[~]"
        TodoEntry.COMPLETED -> "[x]"
        TodoEntry.CANCELLED -> "[-]"
        else -> "[ ]"
    }
    return "$mark ${entry.content}"
}

/**
 * All persistent agent data lives in SQLite (see [AgentDatabase]).
 *
 * Hierarchy (like Codex): workspace (a real folder under files/workspaces/<id>)
 * -> conversations (sessions) -> messages. On first launch the old
 * one-JSON-file-per-session store under files/agent/sessions is imported once
 * into the default workspace and kept as `sessions_legacy_backup`.
 */
class AgentRepository(private val db: AgentDatabase) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val readable: SQLiteDatabase get() = db.readableDatabase
    private val writable: SQLiteDatabase get() = db.writableDatabase

    /** Close the SQLite helper before replacing the database file during restore. */
    fun close() {
        runCatching { db.close() }
    }

    // ---- workspaces ----

    fun workspaces(): List<StoredWorkspace> {
        val out = mutableListOf<StoredWorkspace>()
        readable.rawQuery(
            """
            SELECT w.id, w.name, w.created_at, w.updated_at,
                   (SELECT COUNT(*) FROM sessions s WHERE s.workspace_id = w.id) AS cnt
            FROM workspaces w ORDER BY w.updated_at DESC, w.created_at ASC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out += StoredWorkspace(
                    id = c.getString(0), name = c.getString(1),
                    createdAt = c.getLong(2), updatedAt = c.getLong(3), sessionCount = c.getInt(4),
                )
            }
        }
        return out
    }

    fun loadWorkspace(id: String): StoredWorkspace? =
        readable.rawQuery(
            """
            SELECT w.id, w.name, w.created_at, w.updated_at,
                   (SELECT COUNT(*) FROM sessions s WHERE s.workspace_id = w.id) AS cnt
            FROM workspaces w WHERE w.id = ?
            """.trimIndent(),
            arrayOf(id),
        ).use { c ->
            if (c.moveToFirst()) StoredWorkspace(
                id = c.getString(0), name = c.getString(1),
                createdAt = c.getLong(2), updatedAt = c.getLong(3), sessionCount = c.getInt(4),
            ) else null
        }

    fun ensureDefaultWorkspace(): StoredWorkspace {
        loadWorkspace("default")?.let { return it }
        val now = System.currentTimeMillis()
        writable.insertWithOnConflict("workspaces", null, ContentValues().apply {
            put("id", "default"); put("name", "默认工作区"); put("created_at", now); put("updated_at", now)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        return loadWorkspace("default") ?: StoredWorkspace(id = "default", name = "默认工作区")
    }

    fun createWorkspace(name: String): StoredWorkspace {
        val now = System.currentTimeMillis()
        val w = StoredWorkspace(id = UUID.randomUUID().toString(), name = name.trim().ifBlank { "工作区" }.take(40), createdAt = now, updatedAt = now)
        writable.insertOrThrow("workspaces", null, ContentValues().apply {
            put("id", w.id); put("name", w.name); put("created_at", w.createdAt); put("updated_at", w.updatedAt)
        })
        return w
    }

    fun renameWorkspace(id: String, name: String) {
        writable.update("workspaces", ContentValues().apply {
            put("name", name); put("updated_at", System.currentTimeMillis())
        }, "id = ?", arrayOf(id))
    }

    fun touchWorkspace(id: String) {
        writable.update("workspaces", ContentValues().apply { put("updated_at", System.currentTimeMillis()) }, "id = ?", arrayOf(id))
    }

    fun deleteWorkspace(id: String) {
        writable.beginTransaction()
        try {
            writable.execSQL("DELETE FROM messages WHERE session_id IN (SELECT id FROM sessions WHERE workspace_id = ?)", arrayOf(id))
            writable.execSQL("DELETE FROM todos WHERE session_id IN (SELECT id FROM sessions WHERE workspace_id = ?)", arrayOf(id))
            writable.delete("sessions", "workspace_id = ?", arrayOf(id))
            writable.delete("workspaces", "id = ?", arrayOf(id))
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
    }

    // ---- sessions ----

    private val SESSION_COLS =
        "s.id, s.title, s.created_at, s.updated_at, s.summary, s.compacted_upto, s.mode, s.workspace_id, " +
            "s.pinned, s.archived, s.folder_id, s.parent_id, s.unread, s.pending_kind, s.perm_mode, " +
            "s.goal, s.goal_paused, s.preset, (SELECT COUNT(*) FROM messages m WHERE m.session_id = s.id) AS cnt"

    /** All sessions across workspaces, or only those in [workspaceId]. */
    fun listSessions(workspaceId: String? = null): List<StoredSession> {
        val out = mutableListOf<StoredSession>()
        val sql = "SELECT $SESSION_COLS FROM sessions s ${if (workspaceId != null) "WHERE s.workspace_id = ?" else ""} " +
            "ORDER BY s.pinned DESC, s.updated_at DESC"
        readable.rawQuery(sql, if (workspaceId != null) arrayOf(workspaceId) else null).use { c ->
            while (c.moveToNext()) out += c.toSession()
        }
        return out
    }

    /** Full-text-ish search over titles and message text. */
    fun searchSessions(query: String, workspaceId: String? = null): List<StoredSession> {
        val q = "%${query.trim().replace("%", "\\%").replace("_", "\\_")}%"
        val out = mutableListOf<StoredSession>()
        val sql = "SELECT $SESSION_COLS FROM sessions s WHERE (s.title LIKE ? ESCAPE '\\' OR EXISTS (" +
            "SELECT 1 FROM messages m WHERE m.session_id = s.id AND m.text LIKE ? ESCAPE '\\'))" +
            (if (workspaceId != null) " AND s.workspace_id = ?" else "") +
            " ORDER BY s.pinned DESC, s.updated_at DESC"
        val args = if (workspaceId != null) arrayOf(q, q, workspaceId) else arrayOf(q, q)
        readable.rawQuery(sql, args).use { c -> while (c.moveToNext()) out += c.toSession() }
        return out
    }

    fun loadSession(id: String): StoredSession? =
        readable.rawQuery("SELECT $SESSION_COLS FROM sessions s WHERE s.id = ?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) c.toSession() else null
        }

    fun newSession(workspaceId: String = "default", mode: String = "build"): StoredSession {
        val now = System.currentTimeMillis()
        val s = StoredSession(id = UUID.randomUUID().toString(), createdAt = now, updatedAt = now, mode = mode, workspaceId = workspaceId)
        writable.insertOrThrow("sessions", null, ContentValues().apply {
            put("id", s.id); put("title", s.title); put("created_at", s.createdAt)
            put("updated_at", s.updatedAt); put("mode", s.mode); put("compacted_upto", 0)
            put("workspace_id", s.workspaceId); put("perm_mode", "ask")
        })
        touchWorkspace(workspaceId)
        return s
    }

    /** Child session created by the `subagent` tool; parent_id drives the subagent tree. */
    fun newSubagentSession(parentId: String, workspaceId: String, title: String, mode: String): StoredSession {
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val t = "子代理 · ${title.take(40)}"
        writable.insertOrThrow("sessions", null, ContentValues().apply {
            put("id", id); put("title", t); put("created_at", now); put("updated_at", now)
            put("mode", mode); put("compacted_upto", 0); put("workspace_id", workspaceId)
            put("parent_id", parentId); put("perm_mode", "ask")
        })
        touchWorkspace(workspaceId)
        return StoredSession(id = id, title = t, createdAt = now, updatedAt = now, mode = mode, workspaceId = workspaceId, parentId = parentId)
    }

    fun renameSession(id: String, title: String) {
        writable.update("sessions", ContentValues().apply {
            put("title", title); put("updated_at", System.currentTimeMillis())
        }, "id = ?", arrayOf(id))
    }

    fun setSessionMode(id: String, mode: String) {
        writable.update("sessions", ContentValues().apply { put("mode", mode) }, "id = ?", arrayOf(id))
    }

    fun setPinned(id: String, pinned: Boolean) {
        writable.update("sessions", ContentValues().apply { put("pinned", if (pinned) 1 else 0) }, "id = ?", arrayOf(id))
    }

    fun setArchived(id: String, archived: Boolean) {
        writable.update("sessions", ContentValues().apply {
            put("archived", if (archived) 1 else 0)
            if (archived) put("pinned", 0)
        }, "id = ?", arrayOf(id))
    }

    fun setFolder(id: String, folderId: String?) {
        writable.update("sessions", ContentValues().apply {
            if (folderId == null) putNull("folder_id") else put("folder_id", folderId)
        }, "id = ?", arrayOf(id))
    }

    fun setUnread(id: String, unread: Boolean) {
        writable.update("sessions", ContentValues().apply { put("unread", if (unread) 1 else 0) }, "id = ?", arrayOf(id))
    }

    fun setPendingKind(id: String, kind: String?) {
        writable.update("sessions", ContentValues().apply {
            if (kind == null) putNull("pending_kind") else put("pending_kind", kind)
        }, "id = ?", arrayOf(id))
    }

    fun setPermMode(id: String, mode: String) {
        writable.update("sessions", ContentValues().apply { put("perm_mode", mode) }, "id = ?", arrayOf(id))
    }

    fun setGoal(id: String, goal: String?, paused: Boolean = false) {
        writable.update("sessions", ContentValues().apply {
            if (goal == null) putNull("goal") else put("goal", goal)
            put("goal_paused", if (paused) 1 else 0)
        }, "id = ?", arrayOf(id))
    }

    fun setSessionPreset(id: String, presetId: String?) {
        writable.update("sessions", ContentValues().apply {
            if (presetId == null) putNull("preset") else put("preset", presetId)
        }, "id = ?", arrayOf(id))
    }

    // ---- session folders ----

    fun folders(workspaceId: String): List<StoredFolder> {
        val out = mutableListOf<StoredFolder>()
        readable.rawQuery(
            "SELECT id, workspace_id, name, emoji, color, sort_order, created_at FROM session_folders WHERE workspace_id = ? ORDER BY sort_order ASC, created_at ASC",
            arrayOf(workspaceId),
        ).use { c ->
            while (c.moveToNext()) out += StoredFolder(
                id = c.getString(0), workspaceId = c.getString(1), name = c.getString(2),
                emoji = c.getString(3).orEmpty(), color = c.getString(4).orEmpty(),
                sortOrder = c.getInt(5), createdAt = c.getLong(6),
            )
        }
        return out
    }

    fun createFolder(workspaceId: String, name: String, emoji: String, color: String): StoredFolder {
        val f = StoredFolder(workspaceId = workspaceId, name = name.trim().ifBlank { "文件夹" }.take(30), emoji = emoji.take(4), color = color.take(16))
        writable.insertOrThrow("session_folders", null, ContentValues().apply {
            put("id", f.id); put("workspace_id", f.workspaceId); put("name", f.name)
            put("emoji", f.emoji); put("color", f.color); put("sort_order", 0); put("created_at", f.createdAt)
        })
        return f
    }

    fun renameFolder(id: String, name: String) {
        writable.update("session_folders", ContentValues().apply { put("name", name.trim().take(30)) }, "id = ?", arrayOf(id))
    }

    fun deleteFolder(id: String) {
        writable.beginTransaction()
        try {
            val cv = ContentValues().apply { putNull("folder_id") }
            writable.update("sessions", cv, "folder_id = ?", arrayOf(id))
            writable.delete("session_folders", "id = ?", arrayOf(id))
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
    }

    // ---- usage totals ----

    fun usage(sessionId: String): SessionUsage =
        readable.rawQuery("SELECT input_tokens, output_tokens FROM session_usage WHERE session_id = ?", arrayOf(sessionId)).use { c ->
            if (c.moveToFirst()) SessionUsage(c.getLong(0), c.getLong(1)) else SessionUsage()
        }

    /** Flush SQLite WAL so a file copy of agent.db includes recent writes (backup export). */
    fun checkpoint() {
        runCatching { readable.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() } }
    }

    fun addUsage(sessionId: String, input: Long, output: Long) {        if (input <= 0 && output <= 0) return
        writable.execSQL(
            "INSERT INTO session_usage(session_id, input_tokens, output_tokens, updated_at) VALUES (?, ?, ?, ?) " +
                "ON CONFLICT(session_id) DO UPDATE SET input_tokens = input_tokens + excluded.input_tokens, " +
                "output_tokens = output_tokens + excluded.output_tokens, updated_at = excluded.updated_at",
            arrayOf(sessionId, input, output, System.currentTimeMillis()),
        )
    }

    // ---- agent presets ----

    fun presets(): List<StoredPreset> {
        val out = mutableListOf<StoredPreset>()
        readable.rawQuery(
            "SELECT id, name, description, system_prompt, provider_id, model_id, temperature, max_iterations, permissions, created_at, sampling_json FROM agent_presets ORDER BY created_at ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) out += StoredPreset(
                id = c.getString(0), name = c.getString(1), description = c.getString(2).orEmpty(),
                systemPrompt = c.getString(3).orEmpty(),
                providerId = if (c.isNull(4)) null else c.getString(4),
                modelId = if (c.isNull(5)) null else c.getString(5),
                temperature = if (c.isNull(6)) null else c.getString(6),
                maxIterations = if (c.isNull(7)) null else c.getInt(7),
                permissions = c.getString(8) ?: "ask",
                createdAt = c.getLong(9),
                sampling = decodeSampling(if (c.isNull(10)) "" else c.getString(10).orEmpty()),
            )
        }
        return out
    }

    private fun decodeSampling(raw: String): PresetSampling {
        if (raw.isBlank()) return PresetSampling()
        return runCatching { json.decodeFromString<PresetSampling>(raw) }.getOrElse { PresetSampling() }
    }

    fun savePreset(p: StoredPreset) {
        writable.insertWithOnConflict("agent_presets", null, ContentValues().apply {
            put("id", p.id); put("name", p.name); put("description", p.description)
            put("system_prompt", p.systemPrompt)
            if (p.providerId == null) putNull("provider_id") else put("provider_id", p.providerId)
            if (p.modelId == null) putNull("model_id") else put("model_id", p.modelId)
            if (p.temperature == null) putNull("temperature") else put("temperature", p.temperature)
            if (p.maxIterations == null) putNull("max_iterations") else put("max_iterations", p.maxIterations)
            put("permissions", p.permissions)
            put("sampling_json", if (p.sampling.isEmpty()) "" else json.encodeToString(p.sampling))
            put("created_at", p.createdAt)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deletePreset(id: String) {
        writable.delete("agent_presets", "id = ?", arrayOf(id))
    }

    /** Clears sessions pointing at a preset that is being deleted. */
    fun clearPresetReferences(id: String) {
        writable.update("sessions", ContentValues().apply { putNull("preset") }, "preset = ?", arrayOf(id))
    }

    fun setDefaultPreset(id: String?) {
        if (id == null) setValue("default_preset", "") else setValue("default_preset", id)
    }

    fun defaultPresetId(): String? = getValue("default_preset")?.takeIf { it.isNotBlank() }

    // ---- message editing / forking ----

    /** Deletes messages with id > [keepUpToId] (used by edit&resend and regenerate); returns kept count. */
    fun truncateMessagesAfter(sessionId: String, keepUpToId: Long) {
        writable.delete("messages", "session_id = ? AND id > ?", arrayOf(sessionId, keepUpToId.toString()))
        // Steps of removed turns go with the messages (durable parts stay consistent).
        writable.execSQL(
            "DELETE FROM session_steps WHERE session_id = ? AND turn_id NOT IN " +
                "(SELECT DISTINCT turn_id FROM messages WHERE session_id = ? AND turn_id IS NOT NULL)",
            arrayOf(sessionId, sessionId),
        )
        val maxId = readable.rawQuery("SELECT MAX(id) FROM messages WHERE session_id = ?", arrayOf(sessionId)).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        }
        writable.execSQL(
            "UPDATE sessions SET summary = CASE WHEN compacted_upto > ? THEN NULL ELSE summary END, " +
                "compacted_upto = CASE WHEN compacted_upto > ? THEN 0 ELSE compacted_upto END WHERE id = ?",
            arrayOf(maxId, maxId, sessionId),
        )
        writable.update("sessions", ContentValues().apply { put("updated_at", System.currentTimeMillis()) }, "id = ?", arrayOf(sessionId))
    }

    /** Copies messages up to [uptoMessageId] into a new fork session in the same workspace. */
    fun forkSession(sessionId: String, uptoMessageId: Long, newTitle: String? = null): StoredSession? {
        val src = loadSession(sessionId) ?: return null
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val title = newTitle ?: "${src.title.take(36)} · 分叉"
        writable.beginTransaction()
        try {
            writable.insertOrThrow("sessions", null, ContentValues().apply {
                put("id", id); put("title", title); put("created_at", now); put("updated_at", now)
                put("mode", src.mode); put("compacted_upto", 0); put("workspace_id", src.workspaceId)
                put("perm_mode", src.permMode); put("goal", src.goal)
            })
            val msgs = messages(sessionId).filter { it.id <= uptoMessageId && it.id > src.compactedUpto }
            msgs.forEach { m ->
                writable.insert("messages", null, ContentValues().apply {
                    put("session_id", id); put("role", m.role); put("text", m.text)
                    put("trace", json.encodeToString(m.trace)); put("attachments", json.encodeToString(m.attachments))
                    put("created_at", m.createdAt)
                    if (m.turnId == null) putNull("turn_id") else put("turn_id", m.turnId)
                })
            }
            // Copy durable per-step parts for the forked turns.
            msgs.mapNotNull { it.turnId }.distinct().forEach { turnId ->
                steps(sessionId, turnId).forEach { st ->
                    writable.insert("session_steps", null, ContentValues().apply {
                        put("session_id", id); put("turn_id", turnId); put("step_index", st.stepIndex)
                        put("type", st.type)
                        if (st.callId == null) putNull("call_id") else put("call_id", st.callId)
                        if (st.name == null) putNull("name") else put("name", st.name)
                        put("data", st.data); put("created_at", st.createdAt)
                    })
                }
            }
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
        touchWorkspace(src.workspaceId)
        return loadSession(id)
    }

    fun deleteSession(id: String) {
        writable.beginTransaction()
        try {
            writable.delete("messages", "session_id = ?", arrayOf(id))
            writable.delete("todos", "session_id = ?", arrayOf(id))
            writable.delete("session_steps", "session_id = ?", arrayOf(id))
            writable.delete("session_usage", "session_id = ?", arrayOf(id))
            writable.delete("sessions", "id = ?", arrayOf(id))
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
    }

    fun deleteAllSessions() {
        writable.beginTransaction()
        try {
            writable.delete("messages", null, null)
            writable.delete("todos", null, null)
            writable.delete("session_steps", null, null)
            writable.delete("session_usage", null, null)
            writable.delete("sessions", null, null)
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
    }

    /** Deletes draft sessions that never received a message (keeps the drawer clean). */
    fun deleteEmptySessions() {
        writable.beginTransaction()
        try {
            writable.execSQL("DELETE FROM todos WHERE session_id NOT IN (SELECT DISTINCT session_id FROM messages)")
            writable.execSQL("DELETE FROM session_steps WHERE session_id NOT IN (SELECT DISTINCT session_id FROM messages)")
            writable.execSQL("DELETE FROM sessions WHERE id NOT IN (SELECT DISTINCT session_id FROM messages)")
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
    }

    fun setCompaction(sessionId: String, summary: String, compactedUpto: Long) {
        writable.update("sessions", ContentValues().apply {
            put("summary", summary); put("compacted_upto", compactedUpto)
        }, "id = ?", arrayOf(sessionId))
    }

    // ---- messages ----

    fun messages(sessionId: String): List<StoredMessage> {
        val out = mutableListOf<StoredMessage>()
        readable.rawQuery(
            "SELECT id, role, text, trace, attachments, created_at, turn_id FROM messages WHERE session_id = ? ORDER BY id ASC",
            arrayOf(sessionId),
        ).use { c ->
            while (c.moveToNext()) {
                out += StoredMessage(
                    id = c.getLong(0),
                    role = c.getString(1),
                    text = c.getString(2),
                    trace = decodeList(c.getString(3)),
                    attachments = decodeList(c.getString(4)),
                    createdAt = c.getLong(5),
                    turnId = if (c.isNull(6)) null else c.getString(6),
                )
            }
        }
        return out
    }

    /** Appends a message; bumps the session and its workspace; returns the row id. */
    fun addMessage(
        sessionId: String,
        role: String,
        text: String,
        trace: List<String> = emptyList(),
        attachments: List<String> = emptyList(),
        turnId: String? = null,
    ): Long {
        val now = System.currentTimeMillis()
        val id = writable.insertOrThrow("messages", null, ContentValues().apply {
            put("session_id", sessionId); put("role", role); put("text", text)
            put("trace", json.encodeToString(trace)); put("attachments", json.encodeToString(attachments))
            put("created_at", now)
            if (turnId == null) putNull("turn_id") else put("turn_id", turnId)
        })
        writable.update("sessions", ContentValues().apply { put("updated_at", now) }, "id = ?", arrayOf(sessionId))
        writable.execSQL(
            "UPDATE workspaces SET updated_at = ? WHERE id = (SELECT workspace_id FROM sessions WHERE id = ?)",
            arrayOf(now, sessionId),
        )
        return id
    }

    // ---- persisted agent-turn steps / parts (fork / revert / recovery foundation) ----

    private fun nextStepIndex(sessionId: String, turnId: String): Int =
        readable.rawQuery(
            "SELECT COALESCE(MAX(step_index), -1) + 1 FROM session_steps WHERE session_id = ? AND turn_id = ?",
            arrayOf(sessionId, turnId),
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun addStep(
        sessionId: String,
        turnId: String,
        type: String,
        callId: String? = null,
        name: String? = null,
        data: String = "{}",
    ): Long {
        val now = System.currentTimeMillis()
        val idx = nextStepIndex(sessionId, turnId)
        return writable.insertOrThrow("session_steps", null, ContentValues().apply {
            put("session_id", sessionId); put("turn_id", turnId); put("step_index", idx)
            put("type", type)
            if (callId == null) putNull("call_id") else put("call_id", callId)
            if (name == null) putNull("name") else put("name", name)
            put("data", data); put("created_at", now)
        })
    }

    fun steps(sessionId: String, turnId: String): List<StoredStep> {
        val out = mutableListOf<StoredStep>()
        readable.rawQuery(
            "SELECT id, session_id, turn_id, step_index, type, call_id, name, data, created_at FROM session_steps " +
                "WHERE session_id = ? AND turn_id = ? ORDER BY step_index ASC, id ASC",
            arrayOf(sessionId, turnId),
        ).use { c ->
            while (c.moveToNext()) out += StoredStep(
                id = c.getLong(0), sessionId = c.getString(1), turnId = c.getString(2),
                stepIndex = c.getInt(3), type = c.getString(4),
                callId = if (c.isNull(5)) null else c.getString(5),
                name = if (c.isNull(6)) null else c.getString(6),
                data = c.getString(7), createdAt = c.getLong(8),
            )
        }
        return out
    }

    fun latestSteps(sessionId: String, limit: Int = 100): List<StoredStep> {
        val out = mutableListOf<StoredStep>()
        readable.rawQuery(
            "SELECT id, session_id, turn_id, step_index, type, call_id, name, data, created_at FROM session_steps " +
                "WHERE session_id = ? ORDER BY id DESC LIMIT ?",
            arrayOf(sessionId, limit.toString()),
        ).use { c ->
            while (c.moveToNext()) out += StoredStep(
                id = c.getLong(0), sessionId = c.getString(1), turnId = c.getString(2),
                stepIndex = c.getInt(3), type = c.getString(4),
                callId = if (c.isNull(5)) null else c.getString(5),
                name = if (c.isNull(6)) null else c.getString(6),
                data = c.getString(7), createdAt = c.getLong(8),
            )
        }
        return out.reversed()
    }

    /** Turn ids that have a user message but no final assistant/error message (interrupted turns). */
    fun unfinishedTurns(sessionId: String): List<String> {
        val out = mutableListOf<String>()
        readable.rawQuery(
            "SELECT DISTINCT m.turn_id FROM messages m WHERE m.session_id = ? AND m.role = 'user' AND m.turn_id IS NOT NULL " +
                "AND NOT EXISTS (SELECT 1 FROM messages x WHERE x.session_id = m.session_id AND x.turn_id = m.turn_id AND x.role IN ('assistant','error'))",
            arrayOf(sessionId),
        ).use { c -> while (c.moveToNext()) out += c.getString(0) }
        return out
    }

    // ---- todos ----

    fun todos(sessionId: String): List<TodoEntry> {
        val out = mutableListOf<TodoEntry>()
        readable.rawQuery(
            "SELECT content, status FROM todos WHERE session_id = ? ORDER BY position ASC",
            arrayOf(sessionId),
        ).use { c -> while (c.moveToNext()) out += TodoEntry(c.getString(0), c.getString(1)) }
        return out
    }

    fun replaceTodos(sessionId: String, items: List<TodoEntry>) {
        writable.beginTransaction()
        try {
            writable.delete("todos", "session_id = ?", arrayOf(sessionId))
            items.forEachIndexed { i, t ->
                writable.insertOrThrow("todos", null, ContentValues().apply {
                    put("session_id", sessionId); put("position", i)
                    put("content", t.content); put("status", t.status)
                })
            }
            writable.setTransactionSuccessful()
        } finally {
            writable.endTransaction()
        }
    }

    // ---- permission rules ("always allow", action + resource patterns) ----

    fun savedPermissionRules(): List<SavedPermRule> {
        val out = mutableListOf<SavedPermRule>()
        readable.rawQuery(
            "SELECT id, action, resource, effect, created_at FROM permission_saved ORDER BY created_at ASC, id ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) out += SavedPermRule(
                id = c.getLong(0), action = c.getString(1), resource = c.getString(2),
                effect = c.getString(3), createdAt = c.getLong(4),
            )
        }
        return out
    }

    fun addSavedPermissionRule(action: String, resource: String = "*", effect: String = "allow") {
        writable.insertWithOnConflict("permission_saved", null, ContentValues().apply {
            put("action", action); put("resource", resource); put("effect", effect)
            put("created_at", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun removeSavedPermissionRule(id: Long) {
        writable.delete("permission_saved", "id = ?", arrayOf(id.toString()))
    }

    fun clearSavedPermissionRules() {
        writable.delete("permission_saved", null, null)
    }

    fun permissionRules(): List<String> {
        val out = mutableListOf<String>()
        readable.rawQuery("SELECT tool FROM permission_rules ORDER BY created_at ASC", null).use { c ->
            while (c.moveToNext()) out += c.getString(0)
        }
        return out
    }

    fun isAlwaysAllowed(tool: String): Boolean =
        readable.rawQuery("SELECT 1 FROM permission_rules WHERE tool = ?", arrayOf(tool)).use { it.moveToFirst() }

    fun allowAlways(tool: String) {
        writable.insertWithOnConflict("permission_rules", null, ContentValues().apply {
            put("tool", tool); put("created_at", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun removeRule(tool: String) {
        writable.delete("permission_rules", "tool = ?", arrayOf(tool))
    }

    fun clearRules() {
        writable.delete("permission_rules", null, null)
    }

    // ---- kv (long-term memory etc.) ----

    fun getValue(key: String): String? =
        readable.rawQuery("SELECT value FROM kv WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    fun setValue(key: String, value: String) {
        writable.insertWithOnConflict("kv", null, ContentValues().apply {
            put("key", key); put("value", value)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getMemory(): String = getValue("memory").orEmpty()

    fun setMemory(text: String) = setValue("memory", text)

    // ---- scheduled tasks (automation) ----

    fun scheduledTasks(): List<ScheduledTask> {
        val out = mutableListOf<ScheduledTask>()
        readable.rawQuery(
            "SELECT id, session_id, workspace_id, name, prompt, interval_minutes, enabled, last_run, next_run, created_at FROM scheduled_tasks ORDER BY created_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) out += ScheduledTask(
                id = c.getString(0),
                sessionId = if (c.isNull(1)) null else c.getString(1),
                workspaceId = c.getString(2),
                name = c.getString(3),
                prompt = c.getString(4),
                intervalMinutes = c.getInt(5).coerceAtLeast(1),
                enabled = c.getInt(6) != 0,
                lastRun = if (c.isNull(7)) null else c.getLong(7),
                nextRun = if (c.isNull(8)) null else c.getLong(8),
                createdAt = c.getLong(9),
            )
        }
        return out
    }

    fun createScheduledTask(workspaceId: String, name: String, prompt: String, intervalMinutes: Int): ScheduledTask {
        val now = System.currentTimeMillis()
        val task = ScheduledTask(
            id = UUID.randomUUID().toString(), workspaceId = workspaceId,
            name = name.trim().ifBlank { "定时任务" }.take(50), prompt = prompt.trim(),
            intervalMinutes = intervalMinutes.coerceIn(1, 7 * 24 * 60), enabled = true,
            nextRun = now + intervalMinutes.coerceIn(1, 7 * 24 * 60) * 60_000L, createdAt = now,
        )
        writable.insertOrThrow("scheduled_tasks", null, ContentValues().apply {
            put("id", task.id); put("workspace_id", task.workspaceId); put("name", task.name)
            put("prompt", task.prompt); put("interval_minutes", task.intervalMinutes)
            put("enabled", 1); put("next_run", task.nextRun); put("created_at", task.createdAt)
        })
        return task
    }

    fun setTaskEnabled(id: String, enabled: Boolean) {
        writable.update("scheduled_tasks", ContentValues().apply {
            put("enabled", if (enabled) 1 else 0)
            if (enabled) put("next_run", System.currentTimeMillis() + 1000L)
        }, "id = ?", arrayOf(id))
    }

    fun deleteScheduledTask(id: String) {
        writable.delete("scheduled_tasks", "id = ?", arrayOf(id))
        writable.delete("task_runs", "task_id = ?", arrayOf(id))
    }

    fun updateTaskRun(id: String, lastRun: Long, nextRun: Long, sessionId: String?) {
        writable.update("scheduled_tasks", ContentValues().apply {
            put("last_run", lastRun); put("next_run", nextRun)
            if (sessionId != null) put("session_id", sessionId)
        }, "id = ?", arrayOf(id))
    }

    fun addTaskRun(taskId: String, startedAt: Long, finishedAt: Long, status: String, result: String) {
        writable.insert("task_runs", null, ContentValues().apply {
            put("task_id", taskId); put("started_at", startedAt); put("finished_at", finishedAt)
            put("status", status); put("result", result.take(800))
        })
    }

    fun taskRuns(taskId: String, limit: Int = 5): List<TaskRun> {
        val out = mutableListOf<TaskRun>()
        readable.rawQuery(
            "SELECT id, task_id, started_at, finished_at, status, result FROM task_runs WHERE task_id = ? ORDER BY started_at DESC LIMIT ?",
            arrayOf(taskId, limit.toString()),
        ).use { c ->
            while (c.moveToNext()) out += TaskRun(
                id = c.getLong(0), taskId = c.getString(1), startedAt = c.getLong(2),
                finishedAt = if (c.isNull(3)) null else c.getLong(3),
                status = c.getString(4), result = c.getString(5).orEmpty(),
            )
        }
        return out
    }

    // ---- legacy JSON import ----

    @Serializable
    private data class LegacyMessage(val role: String, val text: String, val trace: List<String> = emptyList())
    @Serializable
    private data class LegacySession(val id: String, val title: String = "New chat", val createdAt: Long = 0, val messages: List<LegacyMessage> = emptyList())

    /** Imports old files/agent/sessions JSON files once into the default workspace; idempotent. */
    fun migrateLegacyIfNeeded(filesDir: File) {
        if (getValue("legacy_json_migrated") == "1") return
        ensureDefaultWorkspace()
        val dir = File(filesDir, "agent/sessions")
        if (dir.isDirectory) {
            val files = dir.listFiles { f -> f.extension == "json" }.orEmpty()
            for (f in files) {
                val legacy = runCatching { json.decodeFromString<LegacySession>(f.readText()) }.getOrNull() ?: continue
                val exists = readable.rawQuery("SELECT 1 FROM sessions WHERE id = ?", arrayOf(legacy.id)).use { it.moveToFirst() }
                if (exists) continue
                val created = if (legacy.createdAt > 0) legacy.createdAt else f.lastModified()
                writable.insertWithOnConflict("sessions", null, ContentValues().apply {
                    put("id", legacy.id); put("title", legacy.title)
                    put("created_at", created); put("updated_at", created); put("mode", "build")
                    put("workspace_id", "default")
                }, SQLiteDatabase.CONFLICT_IGNORE)
                legacy.messages.forEachIndexed { i, m ->
                    writable.insert("messages", null, ContentValues().apply {
                        put("session_id", legacy.id); put("role", m.role); put("text", m.text)
                        put("trace", json.encodeToString(m.trace)); put("attachments", "[]")
                        put("created_at", created + i)
                    })
                }
            }
            if (files.isNotEmpty()) {
                runCatching { dir.renameTo(File(filesDir, "agent/sessions_legacy_backup")) }
            }
        }
        setValue("legacy_json_migrated", "1")
    }

    private fun Cursor.toSession(): StoredSession = StoredSession(
        id = getString(0),
        title = getString(1),
        createdAt = getLong(2),
        updatedAt = getLong(3),
        summary = if (isNull(4)) null else getString(4),
        compactedUpto = getLong(5),
        mode = getString(6) ?: "build",
        workspaceId = getString(7) ?: "default",
        pinned = getInt(8) != 0,
        archived = getInt(9) != 0,
        folderId = if (isNull(10)) null else getString(10),
        parentId = if (isNull(11)) null else getString(11),
        unread = getInt(12) != 0,
        pendingKind = if (isNull(13)) null else getString(13),
        permMode = (getString(14) ?: "ask").ifBlank { "ask" },
        goal = if (isNull(15)) null else getString(15),
        goalPaused = getInt(16) != 0,
        preset = if (isNull(17)) null else getString(17),
        messageCount = getInt(18),
    )

    private fun decodeList(raw: String?): List<String> =
        if (raw.isNullOrBlank()) emptyList() else runCatching { json.decodeFromString<List<String>>(raw) }.getOrElse { emptyList() }
}
