package agent.android.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * SQLite schema for the phone agent, mirroring OpenCode's SQLite-backed
 * session store: workspaces containing sessions, messages (with trace +
 * attachments), per-session todos, persisted "always allow" permission rules
 * and small key/value data (long-term memory + migration markers).
 */
class AgentDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "agent.db", null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(CREATE_WORKSPACES)
        db.execSQL(CREATE_SESSIONS)
        db.execSQL(CREATE_MESSAGES)
        db.execSQL("CREATE INDEX idx_messages_session ON messages(session_id, id)")
        db.execSQL(CREATE_TODOS)
        db.execSQL("CREATE TABLE permission_rules (tool TEXT PRIMARY KEY, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE kv (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        createV3Tables(db)
        createV5Tables(db)
        seedDefaultWorkspace(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // v2: workspaces + sessions.workspace_id (Codex-style workspace -> conversations).
            db.execSQL(CREATE_WORKSPACES)
            db.execSQL("ALTER TABLE sessions ADD COLUMN workspace_id TEXT NOT NULL DEFAULT ''")
            seedDefaultWorkspace(db)
            db.execSQL("UPDATE sessions SET workspace_id = 'default' WHERE workspace_id = '' OR workspace_id IS NULL")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_sessions_workspace ON sessions(workspace_id, updated_at)")
        }
        if (oldVersion < 3) {
            // v3: session management (pins/archives/folders/lineage/presets/goals), usage totals, agent presets.
            val cols = listOf(
                "pinned INTEGER NOT NULL DEFAULT 0",
                "archived INTEGER NOT NULL DEFAULT 0",
                "folder_id TEXT",
                "parent_id TEXT",
                "unread INTEGER NOT NULL DEFAULT 0",
                "pending_kind TEXT",
                "perm_mode TEXT NOT NULL DEFAULT 'ask'",
                "goal TEXT",
                "goal_paused INTEGER NOT NULL DEFAULT 0",
                "preset TEXT",
            )
            cols.forEach { col ->
                try { db.execSQL("ALTER TABLE sessions ADD COLUMN $col") } catch (_: Exception) { }
            }
            createV3Tables(db)
        }
        if (oldVersion < 4) {
            // v4: automation tables were added after some installs had already reached v3.
            createV3Tables(db)
        }
        if (oldVersion < 5) {
            // v5: action + resource permission rules, persisted per-step parts, session turn ids.
            createV5Tables(db)
        }
        if (oldVersion < 6) {
            // v6: imported sampling parameters (JSON) for agent presets.
            try {
                db.execSQL("ALTER TABLE agent_presets ADD COLUMN sampling_json TEXT NOT NULL DEFAULT ''")
            } catch (_: Exception) {
            }
        }
    }

    private fun createV5Tables(db: SQLiteDatabase) {
        db.execSQL(CREATE_PERMISSION_SAVED)
        db.execSQL(CREATE_STEPS)
        try {
            // Migrate legacy tool-wide "always allow" rows into action + "*" rules.
            db.execSQL(
                "INSERT OR IGNORE INTO permission_saved(action, resource, effect, created_at) " +
                    "SELECT tool, '*', 'allow', created_at FROM permission_rules"
            )
        } catch (_: Exception) {
        }
        try {
            db.execSQL("ALTER TABLE messages ADD COLUMN turn_id TEXT")
        } catch (_: Exception) {
        }
    }

    private fun createV3Tables(db: SQLiteDatabase) {
        db.execSQL(CREATE_FOLDERS)
        db.execSQL(CREATE_USAGE)
        db.execSQL(CREATE_PRESETS)
        db.execSQL(CREATE_TASKS)
        db.execSQL(CREATE_TASK_RUNS)
    }

    private fun seedDefaultWorkspace(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        db.execSQL(
            "INSERT OR IGNORE INTO workspaces(id, name, created_at, updated_at) VALUES ('default', '默认工作区', $now, $now)"
        )
    }

    companion object {
        const val DB_VERSION = 6

        private const val CREATE_WORKSPACES = """
            CREATE TABLE IF NOT EXISTS workspaces (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
        """

        private const val CREATE_SESSIONS = """
            CREATE TABLE sessions (
                id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                summary TEXT,
                compacted_upto INTEGER NOT NULL DEFAULT 0,
                mode TEXT NOT NULL DEFAULT 'build',
                workspace_id TEXT NOT NULL DEFAULT 'default',
                pinned INTEGER NOT NULL DEFAULT 0,
                archived INTEGER NOT NULL DEFAULT 0,
                folder_id TEXT,
                parent_id TEXT,
                unread INTEGER NOT NULL DEFAULT 0,
                pending_kind TEXT,
                perm_mode TEXT NOT NULL DEFAULT 'ask',
                goal TEXT,
                goal_paused INTEGER NOT NULL DEFAULT 0,
                preset TEXT
            )
        """

        private const val CREATE_FOLDERS = """
            CREATE TABLE IF NOT EXISTS session_folders (
                id TEXT PRIMARY KEY,
                workspace_id TEXT NOT NULL,
                name TEXT NOT NULL,
                emoji TEXT NOT NULL DEFAULT '',
                color TEXT NOT NULL DEFAULT '',
                sort_order INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )
        """

        private const val CREATE_USAGE = """
            CREATE TABLE IF NOT EXISTS session_usage (
                session_id TEXT PRIMARY KEY,
                input_tokens INTEGER NOT NULL DEFAULT 0,
                output_tokens INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
        """

        private const val CREATE_TASKS = """
            CREATE TABLE IF NOT EXISTS scheduled_tasks (
                id TEXT PRIMARY KEY,
                session_id TEXT,
                workspace_id TEXT NOT NULL,
                name TEXT NOT NULL,
                prompt TEXT NOT NULL,
                interval_minutes INTEGER NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                last_run INTEGER,
                next_run INTEGER,
                created_at INTEGER NOT NULL
            )
        """

        private const val CREATE_TASK_RUNS = """
            CREATE TABLE IF NOT EXISTS task_runs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                task_id TEXT NOT NULL,
                started_at INTEGER NOT NULL,
                finished_at INTEGER,
                status TEXT NOT NULL,
                result TEXT NOT NULL DEFAULT ''
            )
        """

        private const val CREATE_PRESETS = """
            CREATE TABLE IF NOT EXISTS agent_presets (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                system_prompt TEXT NOT NULL DEFAULT '',
                provider_id TEXT,
                model_id TEXT,
                temperature TEXT,
                max_iterations INTEGER,
                permissions TEXT NOT NULL DEFAULT 'ask',
                sampling_json TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )
        """

        private const val CREATE_MESSAGES = """
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
                role TEXT NOT NULL,
                text TEXT NOT NULL,
                trace TEXT NOT NULL DEFAULT '[]',
                attachments TEXT NOT NULL DEFAULT '[]',
                created_at INTEGER NOT NULL,
                turn_id TEXT
            )
        """

        private const val CREATE_PERMISSION_SAVED = """
            CREATE TABLE IF NOT EXISTS permission_saved (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                action TEXT NOT NULL,
                resource TEXT NOT NULL,
                effect TEXT NOT NULL DEFAULT 'allow',
                created_at INTEGER NOT NULL,
                UNIQUE(action, resource, effect)
            )
        """

        private const val CREATE_STEPS = """
            CREATE TABLE IF NOT EXISTS session_steps (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id TEXT NOT NULL,
                turn_id TEXT NOT NULL,
                step_index INTEGER NOT NULL DEFAULT 0,
                type TEXT NOT NULL,
                call_id TEXT,
                name TEXT,
                data TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
        """

        private const val CREATE_TODOS = """
            CREATE TABLE todos (
                session_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
                position INTEGER NOT NULL,
                content TEXT NOT NULL,
                status TEXT NOT NULL,
                PRIMARY KEY (session_id, position)
            )
        """
    }
}
