package agent.prompt

/** One earlier conversation turn replayed into the next request. [id] is the SQLite row id (0 when unsaved). */
data class ChatTurn(val role: String, val text: String, val id: Long = 0)

/** Result of fitting history into a token budget. */
data class FittedHistory(
    val turns: List<ChatTurn>,
    val dropped: Int,
    /** Compact digest of dropped turns, or null when nothing was dropped. */
    val digest: String?,
)

/**
 * OpenCode auto-compacts long sessions by summarizing older turns and keeping
 * recent ones verbatim (`session/compaction.ts`). This is the cheap phone-safe
 * half of that policy: keep the newest turns that fit the budget and hand the
 * caller a short deterministic digest of everything older to put in the
 * system prompt, so multi-hour sessions never blow the model's context window.
 */
object HistoryWindow {
    /** Conservative token estimate: CJK/full-width ~1 token/char, everything else ~1 token/3.5 chars. */
    fun estimateTokens(text: String): Int {
        var cjk = 0
        var other = 0
        for (ch in text) {
            if (ch.code >= 0x2E80) cjk++ else other++
        }
        return cjk + (other + 3) / 4
    }

    /**
     * @param tokenBudget total tokens allowed for replayed history (prompt and
     *   tool output of the current turn are budgeted separately by the caller)
     * @param maxDigestChars cap for the digest text placed in the system prompt
     */
    fun fit(
        turns: List<ChatTurn>,
        tokenBudget: Int,
        maxDigestChars: Int = 1500,
    ): FittedHistory {
        if (turns.isEmpty()) return FittedHistory(emptyList(), 0, null)
        var used = 0
        var keepFrom = turns.size
        for (i in turns.indices.reversed()) {
            val cost = estimateTokens(turns[i].text) + 4
            if (used + cost > tokenBudget) break
            used += cost
            keepFrom = i
        }
        if (keepFrom == 0) return FittedHistory(turns, 0, null)
        if (tokenBudget <= 0) keepFrom = turns.size
        // Start the replay on a user turn so the model never sees an assistant
        // reply whose prompting user message was dropped.
        while (keepFrom < turns.size && turns[keepFrom].role != "user") keepFrom++
        if (keepFrom >= turns.size) {
            return FittedHistory(emptyList(), turns.size, digestOf(turns, maxDigestChars))
        }
        val omitted = turns.subList(0, keepFrom)
        return FittedHistory(turns.subList(keepFrom, turns.size), keepFrom, digestOf(omitted, maxDigestChars))
    }

    private fun digestOf(turns: List<ChatTurn>, maxChars: Int): String? {
        if (turns.isEmpty()) return null
        val sb = StringBuilder()
        for (turn in turns) {
            val who = if (turn.role == "user") "User" else "Assistant"
            val text = turn.text.replace(Regex("\\s+"), " ").trim().take(160)
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("- ").append(who).append(": ").append(text)
            if (sb.length >= maxChars) break
        }
        return if (sb.length > maxChars) sb.substring(0, maxChars) + " …" else sb.toString()
    }
}
