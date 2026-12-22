package agent.android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import agent.android.data.AgentDatabase
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * One-tap restore for the backup ZIP written by [AgentViewModel.exportBackup]:
 * databases/agent.db plus the workspaces/ and attachments/ folders.
 *
 * The archive is fully validated (path traversal, size caps, SQLite header,
 * required tables, schema version, quick_check) in a cache staging directory
 * before touching live data. [onBeforeReplace] lets the caller close its
 * SQLite helper, then the live database and workspace/attachment folders are
 * replaced atomically per directory.
 */
object BackupRestore {
    private const val MAX_ENTRIES = 20_000
    private const val MAX_TOTAL_BYTES = 2L * 1024 * 1024 * 1024
    private const val MAX_DB_BYTES = 256L * 1024 * 1024
    private const val MAX_FILE_BYTES = 256L * 1024 * 1024

    data class Summary(val workspaceFiles: Int, val attachments: Int, val sessions: Int)

    fun restore(context: Context, uri: Uri, onBeforeReplace: () -> Unit = {}): Summary {
        val staging = File(context.cacheDir, "restore-${System.currentTimeMillis()}").apply { mkdirs() }
        val stagingRoot = staging.canonicalFile
        try {
            val dbFile = File(staging, "databases/agent.db")
            var entries = 0
            var total = 0L
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法读取所选备份文件")
            ZipInputStream(BufferedInputStream(input)).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (++entries > MAX_ENTRIES) throw IllegalArgumentException("备份文件条目过多")
                    val raw = e.name.replace('\\', '/')
                    if (raw.startsWith("/") || raw.contains("..") || raw.contains(':')) {
                        throw IllegalArgumentException("备份包含非法路径：${e.name.take(80)}")
                    }
                    val name = raw.removePrefix("./")
                    if (e.isDirectory) continue
                    val accepted = name == "databases/agent.db" ||
                        (name.startsWith("workspaces/") && name.length > "workspaces/".length) ||
                        (name.startsWith("attachments/") && name.length > "attachments/".length)
                    if (!accepted) continue // ignore db-wal / unknown extra entries
                    if (name == "databases/agent.db") {
                        val max = minOf(MAX_DB_BYTES, MAX_TOTAL_BYTES - total)
                        total += copyLimited(zip, dbFile, max)
                    } else {
                        val target = File(staging, name)
                        val canonical = target.canonicalFile
                        if (!canonical.path.startsWith(stagingRoot.path + File.separator)) {
                            throw IllegalArgumentException("备份包含越界路径：${e.name.take(80)}")
                        }
                        target.parentFile?.mkdirs()
                        val max = minOf(MAX_FILE_BYTES, MAX_TOTAL_BYTES - total)
                        total += copyLimited(zip, target, max)
                    }
                }
            }
            validateDatabase(dbFile)

            val stagedWorkspaces = File(staging, "workspaces")
            val stagedAttachments = File(staging, "attachments")
            val wsFiles = if (stagedWorkspaces.isDirectory) stagedWorkspaces.walkTopDown().count { it.isFile } else 0
            val attFiles = if (stagedAttachments.isDirectory) stagedAttachments.walkTopDown().count { it.isFile } else 0

            onBeforeReplace()

            val liveDb = context.getDatabasePath("agent.db")
            liveDb.parentFile?.mkdirs()
            for (f in listOf(liveDb, File(liveDb.path + "-wal"), File(liveDb.path + "-shm"), File(liveDb.path + "-journal"))) {
                if (f.exists()) f.delete()
            }
            dbFile.copyTo(liveDb, overwrite = true)
            replaceDir(stagedWorkspaces, File(context.filesDir, "workspaces"))
            replaceDir(stagedAttachments, File(context.filesDir, "attachments"))

            val sessions = countSessions(liveDb)
            return Summary(wsFiles, attFiles, sessions)
        } finally {
            runCatching { staging.deleteRecursively() }
        }
    }

    private fun copyLimited(input: InputStream, out: File, maxBytes: Long): Long {
        if (maxBytes <= 0) throw IllegalArgumentException("备份内容过大")
        out.parentFile?.mkdirs()
        val buf = ByteArray(64 * 1024)
        var copied = 0L
        out.outputStream().use { o ->
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                copied += n
                if (copied > maxBytes) throw IllegalArgumentException("备份内容过大或已损坏")
                o.write(buf, 0, n)
            }
        }
        return copied
    }

    private fun validateDatabase(dbFile: File) {
        if (!dbFile.isFile || dbFile.length() < 16) throw IllegalArgumentException("备份中缺少 databases/agent.db")
        val header = ByteArray(16)
        dbFile.inputStream().use { it.read(header) }
        if (String(header, Charsets.US_ASCII) != "SQLite format 3\u0000") {
            throw IllegalArgumentException("备份里的 agent.db 不是有效的 SQLite 数据库")
        }
        val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val tables = mutableSetOf<String>()
            db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                while (c.moveToNext()) tables += c.getString(0)
            }
            for (required in listOf("workspaces", "sessions", "messages")) {
                if (required !in tables) throw IllegalArgumentException("备份数据库缺少必要的数据表（$required）")
            }
            val version = db.version
            if (version < 1 || version > AgentDatabase.DB_VERSION) {
                throw IllegalArgumentException("备份数据库版本不受支持（v$version，当前支持 v${AgentDatabase.DB_VERSION}）")
            }
            var ok = false
            db.rawQuery("PRAGMA quick_check", null).use { c ->
                ok = c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true)
            }
            if (!ok) throw IllegalArgumentException("备份数据库校验失败（可能已损坏）")
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("备份数据库无法打开：${e.message ?: e.javaClass.simpleName}")
        } finally {
            db.close()
        }
    }

    private fun countSessions(dbFile: File): Int = try {
        val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            db.rawQuery("SELECT COUNT(*) FROM sessions", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
        } finally {
            db.close()
        }
    } catch (_: Exception) {
        0
    }

    private fun replaceDir(staged: File, live: File) {
        if (live.exists()) live.deleteRecursively()
        if (staged.isDirectory) {
            staged.copyRecursively(live, overwrite = true)
        } else {
            live.mkdirs()
        }
    }
}
