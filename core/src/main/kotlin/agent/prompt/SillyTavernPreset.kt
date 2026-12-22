package agent.prompt

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Extra sampling parameters carried over from an imported preset. */
@Serializable
data class PresetSampling(
    val topP: Double? = null,
    val topK: Int? = null,
    val frequencyPenalty: Double? = null,
    val presencePenalty: Double? = null,
    val maxTokens: Int? = null,
    val contextLength: Long? = null,
) {
    fun isEmpty(): Boolean =
        topP == null && topK == null && frequencyPenalty == null &&
            presencePenalty == null && maxTokens == null && contextLength == null

    /** Short human-readable summary for the preset list. */
    fun summary(): String = listOfNotNull(
        topP?.let { "top_p ${formatPresetNumber(it)}" },
        topK?.takeIf { it > 0 }?.let { "top_k $it" },
        frequencyPenalty?.let { "frequency_penalty ${formatPresetNumber(it)}" },
        presencePenalty?.let { "presence_penalty ${formatPresetNumber(it)}" },
        maxTokens?.let { "max_tokens $it" },
    ).joinToString(" · ")
}

/** Trims trailing ".0" so 1.0 shows as "1" in UI summaries. */
fun formatPresetNumber(value: Double): String =
    if (value.isFinite() && value == value.toLong().toDouble()) value.toLong().toString()
    else value.toString().trimEnd('0').trimEnd('.')

/** Result of reading a SillyTavern Chat Completion preset JSON. */
data class SillyTavernPreset(
    val name: String,
    val systemPrompt: String,
    val temperature: Double? = null,
    val sampling: PresetSampling = PresetSampling(),
    val warnings: List<String> = emptyList(),
)

/**
 * Reads the plain JSON preset format exported by SillyTavern's Chat Completion
 * preset manager: `prompts` + `prompt_order` + sampling fields.
 *
 * The parser only extracts configuration that already exists in the file:
 * enabled non-marker prompt blocks become the system prompt, and numeric
 * sampling fields are kept as parameters. Marker prompts (chat history,
 * character description, world info, example dialogue) are skipped because
 * their content is supplied by the chat at runtime.
 */
object SillyTavernPresetParser {
    private const val MAX_JSON_CHARS = 4 * 1024 * 1024
    private const val MAX_NAME_CHARS = 60
    private const val MAX_PROMPT_CHARS = 300_000

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val recognizedFields = listOf(
        "prompts", "prompt_order", "system_prompt", "temperature", "temp",
        "top_p", "top_k", "openai_max_tokens", "openai_max_context",
        "max_tokens", "max_context", "frequency_penalty", "presence_penalty",
        "chat_completion_source", "sampler_order", "rep_pen",
    )

    private val markerIdentifiers = setOf(
        "chatHistory", "dialogueExamples", "worldInfoBefore", "worldInfoAfter",
        "charDescription", "charPersonality", "scenario", "personaDescription",
    )

    fun parse(raw: String, fileName: String? = null): SillyTavernPreset {
        val text = raw.trim().removePrefix("\uFEFF").trim()
        if (text.isEmpty()) throw IllegalArgumentException("文件内容为空")
        if (text.length > MAX_JSON_CHARS) {
            throw IllegalArgumentException("JSON 文件过大（上限 ${MAX_JSON_CHARS / 1024 / 1024} MB）")
        }
        val root = try {
            json.parseToJsonElement(text) as? JsonObject
                ?: throw IllegalArgumentException("JSON 顶层必须是对象（{...}）")
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("不是有效的 JSON：${e.message?.take(120) ?: "解析失败"}")
        }
        if (recognizedFields.none { it in root }) {
            throw IllegalArgumentException(
                "未识别到酒馆预设字段（需要 prompts / prompt_order / system_prompt / temperature 等）"
            )
        }

        val fallbackName = fileName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.substringBeforeLast('.')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val name = (root.string("name") ?: root.string("preset_name") ?: fallbackName ?: "酒馆预设")
            .trim()
            .take(MAX_NAME_CHARS)
            .ifBlank { "酒馆预设" }

        val promptObjects = (root["prompts"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            .orEmpty()
        val byIdentifier = promptObjects.mapNotNull { p ->
            promptIdentifier(p)?.let { it to p }
        }.toMap()

        val blocks = mutableListOf<String>()
        val usedIds = mutableSetOf<String>()
        val order = extractPromptOrder(root)
        if (order.isNotEmpty()) {
            for ((identifier, enabled) in order) {
                if (!enabled) continue
                val prompt = byIdentifier[identifier] ?: continue
                if (isMarker(prompt, identifier)) continue
                val content = prompt.string("content")?.trim().orEmpty()
                if (content.isEmpty()) continue
                if (usedIds.add(identifier)) blocks += content
            }
        }
        // A prompt_order that references identifiers missing from `prompts` (or
        // no prompt_order at all) falls back to the prompt array's own order.
        val orderMatched = order.any { it.first in byIdentifier }
        if (!orderMatched) {
            for (p in promptObjects) {
                val identifier = promptIdentifier(p) ?: continue
                if (isMarker(p, identifier)) continue
                val content = p.string("content")?.trim().orEmpty()
                if (content.isEmpty()) continue
                if (usedIds.add(identifier)) blocks += content
            }
        }

        // Some older presets keep the whole instruction in a root system_prompt.
        val legacyPrompt = root.string("system_prompt")?.trim().orEmpty()
        if (legacyPrompt.isNotEmpty() && blocks.none { it == legacyPrompt }) {
            blocks.add(0, legacyPrompt)
        }

        val warnings = mutableListOf<String>()
        if (blocks.isEmpty()) {
            warnings += "未找到系统提示词（prompt 内容为空或已禁用）"
        }
        val systemPrompt = blocks.joinToString("\n\n")
        if (systemPrompt.length > MAX_PROMPT_CHARS) {
            throw IllegalArgumentException("系统提示词过长（${systemPrompt.length} 字，上限 $MAX_PROMPT_CHARS 字）")
        }
        if (Regex("""\{\{\s*(char|user|persona|description|scenario|original|group)\s*\}\}""").containsMatchIn(systemPrompt)) {
            warnings += "包含 {{char}} 等酒馆宏，已按原文保留"
        }

        val temperature = root.number("temperature", "temp")
        val topP = root.number("top_p")?.takeIf { it > 0.0 && it <= 1.0 }
        val topK = root.number("top_k")?.toInt()?.takeIf { it > 0 }
        val frequencyPenalty = root.number("frequency_penalty", "freq_pen")
        val presencePenalty = root.number("presence_penalty", "presence_pen")
        val maxTokens = root.number("openai_max_tokens", "max_tokens", "max_new_tokens")
            ?.toInt()?.takeIf { it > 0 }?.coerceAtMost(1_000_000)
        val contextLength = root.number("openai_max_context", "max_context", "context_length")
            ?.toLong()?.takeIf { it >= 256 }

        return SillyTavernPreset(
            name = name,
            systemPrompt = systemPrompt,
            temperature = temperature,
            sampling = PresetSampling(
                topP = topP,
                topK = topK,
                frequencyPenalty = frequencyPenalty,
                presencePenalty = presencePenalty,
                maxTokens = maxTokens,
                contextLength = contextLength,
            ),
            warnings = warnings,
        )
    }

    /** Returns (identifier, enabled) pairs in display order, or empty if unavailable. */
    private fun extractPromptOrder(root: JsonObject): List<Pair<String, Boolean>> {
        val raw = root["prompt_order"] as? JsonArray ?: return emptyList()
        val entries: JsonArray = when {
            raw.firstOrNull()?.let { it as? JsonObject }?.containsKey("order") == true -> {
                val wrappers = raw.mapNotNull { it as? JsonObject }
                val chosen = wrappers.firstOrNull { it.number("character_id")?.toLong() == 100000L }
                    ?: wrappers.firstOrNull()
                chosen?.get("order") as? JsonArray ?: return emptyList()
            }
            else -> raw
        }
        return entries.mapNotNull { entry ->
            val o = entry as? JsonObject ?: return@mapNotNull null
            val id = o.string("identifier")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val enabled = (o["enabled"] as? JsonPrimitive)?.let { p ->
                if (p is JsonNull) true else p.content.toBooleanStrictOrNull() ?: true
            } ?: true
            id to enabled
        }
    }

    private fun promptIdentifier(p: JsonObject): String? =
        p.string("identifier")?.trim()?.takeIf { it.isNotEmpty() }
            ?: p.string("name")?.trim()?.takeIf { it.isNotEmpty() }

    private fun isMarker(p: JsonObject, identifier: String): Boolean {
        val explicit = (p["marker"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
        return explicit == true || identifier in markerIdentifiers
    }

    private fun JsonObject.string(key: String): String? {
        val p = this[key] as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return if (p.isString) p.content else p.content
    }

    private fun JsonObject.number(vararg keys: String): Double? {
        for (key in keys) {
            val p = this[key] as? JsonPrimitive ?: continue
            if (p is JsonNull) continue
            val value = p.content.trim().toDoubleOrNull() ?: continue
            if (value.isFinite()) return value
        }
        return null
    }
}
