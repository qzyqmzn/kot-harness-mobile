package agent.android

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One visible step of the agent's work process (OpenCode / dsh style trace):
 * thinking rounds, tool calls with their arguments and output preview, and
 * attachment/context notes. Persisted per assistant message in
 * `messages.trace` as JSON strings so the process card survives restarts and
 * old plain-string traces still decode.
 */
@Serializable
data class TraceStep(
    val kind: String,          // "think" | "tool" | "attach" | "note"
    val name: String = "",
    val callId: String = "",   // tool-call id from Koog (matches start/done events; not shown)
    val detail: String = "",   // arguments summary (tool) / reasoning or note text
    val status: String = "done", // "running" | "done" | "failed"
    val result: String = "",   // output preview / error / usage
    val durationMs: Long = 0,
    val ts: Long = 0,
) {
    val isRunning: Boolean get() = status == "running"
    val isFailed: Boolean get() = status == "failed"
}

/** Live events emitted by PhoneAgent during an agent turn. */
sealed interface TraceEvent {
    data object ThinkStart : TraceEvent
    data class ThinkDone(
        val reasoning: String,
        val text: String,
        val inputTokens: Int?,
        val outputTokens: Int?,
    ) : TraceEvent

    data class ToolStart(val callId: String, val name: String, val args: String) : TraceEvent
    data class ToolDone(val callId: String, val name: String, val result: String) : TraceEvent
    data class ToolFailed(val callId: String, val name: String, val error: String) : TraceEvent
    data class Note(val text: String) : TraceEvent
}

object TraceCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(step: TraceStep): String = json.encodeToString(TraceStep.serializer(), step)

    fun decodeAll(raw: List<String>): List<TraceStep> = raw.mapNotNull { r ->
        val t = r.trim()
        if (t.startsWith("{")) {
            runCatching { json.decodeFromString(TraceStep.serializer(), t) }.getOrNull()
        } else {
            legacy(t)
        }
    }

    /** Pre-trace-format messages stored strings like "调用工具：read" / "工具失败：read". */
    private fun legacy(s: String): TraceStep? = when {
        s.isBlank() -> null
        s.startsWith("工具失败：") -> TraceStep(kind = "tool", name = s.removePrefix("工具失败："), status = "failed")
        s.startsWith("调用工具：") -> TraceStep(kind = "tool", name = s.removePrefix("调用工具："), status = "done")
        else -> TraceStep(kind = "note", name = "过程", detail = s)
    }
}
