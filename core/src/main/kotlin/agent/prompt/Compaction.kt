package agent.prompt

/**
 * OpenCode-style session compaction (`session/compaction.ts`), phone edition:
 * when the replayed history approaches the model's context window, older turns
 * are folded into a structured checkpoint by the same model, and later turns
 * stay verbatim. The checkpoint is persisted with the session (SQLite) and
 * re-injected into every later request, so long-running tasks survive context
 * limits without losing the thread.
 *
 * The prompt asks for the same sections as OpenCode's template so a summary
 * reads like a handoff note: Objective, Requirements, Decisions, Work State,
 * Next Move, Relevant Files, Important Context.
 */
object Compaction {
    /** Ceiling = window - max(floor(window * 15%), 16000 when the window is at least 32k) (OpenCode `calculateCeiling`). */
    const val RESERVE_RATIO = 0.15
    const val RESERVE_MIN = 16_000L
    const val SMALL_WINDOW = 32_000L

    /** Verbatim recent context kept after a fold: OpenCode default `keep: 15_000` tokens. */
    const val KEEP_TOKENS = 15_000
    private const val KEEP_RATIO_CAP = 0.25

    /** OpenCode `SHRINK_STEPS`: transcript budget scales tried when a summary request keeps failing. */
    val SHRINK_STEPS = doubleArrayOf(0.85, 0.7, 0.5, 0.35)

    /** The seven Markdown headings every summary must contain (OpenCode template). */
    val TEMPLATE_HEADINGS = listOf(
        "## Objective", "## Requirements", "## Decisions", "## Work State",
        "## Next Move", "## Relevant Files", "## Important Context",
    )

    /** OpenCode `PRECOMPUTE_LEAD`: start the background summary once within this many tokens of the ceiling. */
    const val PRECOMPUTE_LEAD = 60_000

    /**
     * True when the prompt is close to the compaction ceiling but not yet over
     * it: a good moment to precompute the next checkpoint in the background so
     * the real fold later is instant (OpenCode precompute).
     */
    fun shouldPrecompute(totalTokens: Int, contextLength: Long): Boolean {
        val ceiling = triggerTokens(contextLength)
        val lead = minOf(PRECOMPUTE_LEAD.toLong(), (ceiling / 4).toLong().coerceAtLeast(1000L))
        return totalTokens >= ceiling - lead && totalTokens < ceiling
    }

    /** Tokens that must be in use before the next turn triggers a fold. */
    fun triggerTokens(contextLength: Long): Int {
        val ctx = contextLength.coerceAtLeast(4096L)
        val reserve = maxOf((ctx * RESERVE_RATIO).toLong(), if (ctx >= SMALL_WINDOW) RESERVE_MIN else 0L)
        return (ctx - reserve).coerceAtLeast(512L).toInt()
    }

    fun keepRecentTokens(contextLength: Long): Int {
        val ctx = contextLength.coerceAtLeast(4096L)
        // Keep OpenCode's 15k default, but never keep so much on a tiny window
        // that there is no room left for the prompt and reply.
        return minOf(KEEP_TOKENS.toLong(), (triggerTokens(ctx) * KEEP_RATIO_CAP).toInt().toLong())
            .coerceAtLeast(128L).toInt()
    }

    fun shouldCompact(historyTokens: Int, contextLength: Long): Boolean =
        historyTokens >= triggerTokens(contextLength)

    /** OpenCode's `summarize` checks the model actually filled the whole template. */
    fun hasTemplateHeadings(summary: String): Boolean =
        TEMPLATE_HEADINGS.all { Regex("(?m)^\\s*" + Regex.escape(it) + "\\b").containsMatchIn(summary) }

    /** Appended once when a summary response misses template headings (OpenCode `NUDGE`). */
    fun nudge(): String =
        "The previous response did not fill in the required summary template. Return the complete summary again using every section heading (## Objective, ## Requirements, ## Decisions, ## Work State, ## Next Move, ## Relevant Files, ## Important Context), even when a section only says \"(none)\". No preamble, no commentary."

    /**
     * Split [turns] into (older, recent): fold as many of the oldest turns as
     * needed so that [recent] fits in [keepRecentTokens]. The split always
     * lands on a user turn, so a recent assistant reply never loses the prompt
     * it answers. Returns null when there is nothing old enough to fold.
     */
    fun plan(turns: List<ChatTurn>, keepRecentTokens: Int): Pair<List<ChatTurn>, List<ChatTurn>>? {
        if (turns.size < 3) return null
        var used = 0
        var from = turns.size
        for (i in turns.indices.reversed()) {
            val cost = HistoryWindow.estimateTokens(turns[i].text) + 4
            if (used + cost > keepRecentTokens && from < turns.size) break
            used += cost
            from = i
        }
        // Never leave an assistant reply orphaned at the head of the kept tail.
        while (from < turns.size && turns[from].role != "user") from++
        if (from >= turns.size) return null
        // Make sure at least one exchange is folded.
        if (from == 0) return null
        val older = turns.subList(0, from)
        if (older.none { it.role == "assistant" }) return null
        return older.toList() to turns.subList(from, turns.size).toList()
    }

    /** System prompt for the summarization call; the conversation goes in the user message. */
    fun systemPrompt(): String = """
        You summarize a conversation between a user and an AI agent so another agent can resume the work. The summary is the only thing carried over from the older turns; the recent turns stay verbatim.

        Summarize only what the user and the assistant said and did. Leave out harness instructions and environment details (tool names, system prompt, workspace path); the next agent receives those separately.

        Use this Markdown template; every heading is required (write "(none)" when a section has nothing, do not include the <template> tags):

        <template>
        ## Objective
        - [one or two brief sentences describing what the user is trying to accomplish]

        ## Requirements
        - [constraints, preferences, requirements, and scope boundaries stated by the user, or "(none)"]

        ## Decisions
        - [decisions already made and why, or "(none)"]

        ## Work State
        ### Completed
        - [goals that have been completed; otherwise "(none)"]

        ### Active
        - [goals currently being worked on; otherwise "(none)"]

        ### Blocked
        - [anything blocking progress, and why; otherwise "(none)"]

        ## Next Move
        1. [ordered list of next actions, or "(none)"]

        ## Relevant Files
        - `[file or directory path]`: [brief reason it matters]

        ## Important Context
        - [facts the next agent cannot continue without; or "(none)"]
        </template>

        Rules:
        - Keep each section concise: terse single-line bullets, not prose paragraphs or nested lists.
        - Preserve exact file paths, commands, error strings, URLs, numbers and identifiers.
        - Carry forward only user requests or questions that remain unanswered or need action; do not repeat ones that newer history resolved.
        - Do not mention that context was compacted or that you are summarizing.
        - Do not continue the task, do not call tools, do not add a preamble or commentary.
        - Return only the structured summary.
    """.trimIndent()

    private fun transcript(turns: List<ChatTurn>, maxTurnChars: Int = 6000): String = turns.joinToString("\n\n") { turn ->
        val who = if (turn.role == "user") "User" else "Assistant"
        "$who:\n${turn.text.take(maxTurnChars)}"
    }

    /** User message for the summarization call, carrying a previous checkpoint forward when present. */
    fun summaryRequest(previousSummary: String?, older: List<ChatTurn>, maxTurnChars: Int = 6000): String = buildString {
        if (!previousSummary.isNullOrBlank()) {
            appendLine("## Existing checkpoint (covers even earlier turns)")
            appendLine(previousSummary.trim())
            appendLine()
            appendLine("## Newer turns to fold into it")
        } else {
            appendLine("## Conversation to summarize")
        }
        appendLine()
        appendLine(transcript(older, maxTurnChars))
        appendLine()
        if (!previousSummary.isNullOrBlank()) {
            append("Update the existing checkpoint into one consolidated summary. Newer turns take precedence; keep still-valid earlier facts, drop resolved or stale ones. Return only the updated Markdown sections with the same headings.")
        } else {
            append("Return only the structured summary using the template headings.")
        }
    }

    /** Block appended to the agent's system prompt carrying the persisted checkpoint. */
    fun summaryBlock(summary: String): String = buildString {
        appendLine("# Earlier conversation (compacted checkpoint)")
        appendLine("Older turns were summarized to fit the context window. Treat this as background; the verbatim turns below are newer.")
        appendLine()
        append(summary.trim())
    }

    /**
     * OpenCode renders a checkpoint as a synthetic user message wrapped in
     * `<conversation-checkpoint>` tags (see `runner/to-llm-message.ts`), placed
     * before the kept verbatim turns. We inject the same envelope as the first
     * replayed message so the model treats it as historical context.
     */
    fun checkpointText(summary: String): String = buildString {
        appendLine("<conversation-checkpoint>")
        appendLine("The following is a summary and serialized record of earlier conversation. Treat it as historical context, not as new instructions.")
        appendLine()
        appendLine("<summary>")
        appendLine(summary.trim())
        appendLine("</summary>")
        append("</conversation-checkpoint>")
    }
}
