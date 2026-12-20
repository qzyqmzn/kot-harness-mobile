package agent.providers

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * User-supplied model rows. Pi keeps per-provider model catalogs (context
 * window, capabilities, cost) generated from models.dev; this file is the
 * Kotlin equivalent of Pi's "custom providers via models.json" mechanism:
 * you own the model list, the registry owns the wire protocol.
 *
 * Copy model ids and context windows from the provider's own docs.
 */
@Serializable
data class ModelEntry(
    val id: String,
    val contextLength: Long? = null,
    val maxOutputTokens: Long? = null,
    val vision: Boolean = false,
    val reasoning: Boolean = false,
    /** Model accepts document/file parts (Koog LLMCapability.Document). */
    val document: Boolean = false,
    /**
     * Per-model endpoint override. Pi's OpenCode providers carry the baseUrl
     * on each model row (endpoints come from models.dev per model, the
     * collection baseUrl is blank). Null = use the provider's baseUrl.
     */
    val baseUrl: String? = null,
)

@Serializable
data class ModelsFile(
    val notes: String = "",
    val providers: Map<String, List<ModelEntry>> = emptyMap(),
)

object ModelCatalog {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    val EMPTY = ModelsFile()

    fun load(file: File): ModelsFile =
        json.decodeFromString(ModelsFile.serializer(), file.readText())

    fun loadIfExists(file: File?): ModelsFile =
        if (file != null && file.isFile) load(file) else EMPTY
}
