package agent.prompt

import java.io.File

/** One workspace skill loaded from `skills/<name>/SKILL.md` or `.agent/skills/<name>/SKILL.md`. */
data class SkillInfo(
    val name: String,
    val description: String,
    val body: String,
    val path: String,
)

/**
 * Lightweight OpenCode-style skills: markdown instruction bundles stored in
 * the workspace. A SKILL.md may start with front-matter (`name:`,
 * `description:`); otherwise the directory name and first line are used.
 */
object Skills {
    private val ROOTS = listOf("skills", ".agent/skills", ".opencode/skills", ".claude/skills")

    fun discover(workspaceDir: File): List<SkillInfo> {
        val out = linkedMapOf<String, SkillInfo>()
        for (root in ROOTS) {
            val dir = File(workspaceDir, root)
            if (!dir.isDirectory) continue
            dir.listFiles().orEmpty().sortedBy { it.name.lowercase() }.forEach { entry ->
                val file = if (entry.isDirectory) File(entry, "SKILL.md") else if (entry.name.endsWith(".md", true)) entry else null
                if (file == null || !file.isFile) return@forEach
                val raw = runCatching { file.readText() }.getOrNull()?.trim().orEmpty()
                if (raw.isEmpty()) return@forEach
                val fallbackName = if (entry.isDirectory) entry.name else entry.nameWithoutExtension
                val info = parse(raw, fallbackName, file.relativeTo(workspaceDir).path.replace('\\', '/'))
                if (info.name.isNotBlank() && info.name !in out) out[info.name] = info
            }
        }
        return out.values.toList()
    }

    private fun parse(raw: String, fallbackName: String, path: String): SkillInfo {
        var name = fallbackName
        var description = ""
        var body = raw
        if (raw.startsWith("---")) {
            val end = raw.indexOf("\n---", 3)
            if (end > 0) {
                val head = raw.substring(3, end).trim()
                body = raw.substring(end + 4).trim()
                head.lines().forEach { line ->
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val k = line.substring(0, idx).trim().lowercase()
                        val v = line.substring(idx + 1).trim().trim('"')
                        if (k == "name" && v.isNotBlank()) name = v
                        if (k == "description") description = v
                    }
                }
            }
        }
        if (description.isBlank()) {
            description = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                ?: body.lineSequence().firstOrNull { it.trim().startsWith("#") }?.trim()?.trimStart('#')?.trim()
                ?: ""
        }
        return SkillInfo(name, description.take(240), body.take(24_000), path)
    }

    fun find(workspaceDir: File, name: String): SkillInfo? {
        val wanted = name.trim().trimStart('/')
        return discover(workspaceDir).firstOrNull { it.name.equals(wanted, ignoreCase = true) }
    }
}
