package agent.prompt

import java.io.File

/**
 * OpenCode-style instruction discovery: project conventions live in an
 * `AGENTS.md` at the workspace root and are injected into the system prompt
 * (OpenCode: `session/instructions.ts`, AGENTS.md / CLAUDE.md discovery).
 * Also loads a short user-managed memory note. Both are optional and capped so
 * a stray huge file cannot crowd out the conversation.
 */
object Instructions {
    const val MAX_CHARS = 8_000

    val FILE_NAMES = listOf("AGENTS.md", "CLAUDE.md")

    fun loadWorkspaceInstructions(workspaceDir: File): String? {
        for (name in FILE_NAMES) {
            val f = File(workspaceDir, name)
            if (f.isFile) {
                val text = runCatching { f.readText() }.getOrNull()?.trim()
                if (!text.isNullOrEmpty()) return text.take(MAX_CHARS)
            }
        }
        return null
    }

    fun instructionsBlock(text: String): String = buildString {
        appendLine("# Project instructions (from the workspace AGENTS.md)")
        appendLine("Follow these conventions for this workspace. They come from the user's project, not from the harness.")
        appendLine()
        append(text.trim())
    }

    fun memoryBlock(text: String): String = buildString {
        appendLine("# Long-term memory")
        appendLine("Notes the user asked you to remember across sessions:")
        appendLine()
        append(text.trim())
    }
}
