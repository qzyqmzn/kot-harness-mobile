package agent.providers

import ai.koog.http.client.HttpClientFactoryResolver
import ai.koog.http.client.KoogHttpClient
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLModel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URI

/**
 * The `Models` collection, ported. Pi's `Models` holds providers and routes
 * every request to the provider that owns the model; here each provider gets a
 * [PiCompatClient] and [PromptExecutorBuilder] dispatches by provider, which is
 * Koog's equivalent of the same routing.
 */
class ProviderRegistry(
    val specs: List<ProviderSpec> = PiProviders.ALL,
    val modelsFile: ModelsFile = ModelCatalog.EMPTY,
    val httpClientFactory: () -> KoogHttpClient.Factory = HttpClientFactoryResolver::resolve,
) {
    fun getSpec(providerId: String): ProviderSpec? =
        specs.find { it.id == providerId }

    /**
     * Merge order: user models.json rows win, then built-in tables
     * ([BuiltinModels], snapshot of models.dev), so a hand edit always
     * overrides a stale snapshot.
     */
    fun listModels(providerId: String): List<ModelEntry> {
        val user = modelsFile.providers[providerId].orEmpty()
        val known = user.map { it.id }.toSet()
        return user + BuiltinModels.forProvider(providerId).filter { it.id !in known }
    }

    fun modelFor(providerId: String, entry: ModelEntry): LLModel? {
        val spec = getSpec(providerId) ?: return null
        return LLModel(
            provider = PiProvider(spec.id, spec.displayName),
            id = entry.id,
            capabilities = buildList {
                add(LLMCapability.Completion)
                add(LLMCapability.Temperature)
                add(LLMCapability.Tools)
                add(LLMCapability.ToolChoice)
                // OpenAILLMClient.determineParams requires an endpoint capability.
                add(LLMCapability.OpenAIEndpoint.Completions)
                if (entry.vision) add(LLMCapability.Vision.Image)
                if (entry.reasoning) add(LLMCapability.Thinking)
                if (entry.document) add(LLMCapability.Document)
            },
            contextLength = entry.contextLength,
            maxOutputTokens = entry.maxOutputTokens,
        )
    }

    fun getModel(providerId: String, modelId: String): LLModel? =
        listModels(providerId).find { it.id == modelId }?.let { modelFor(providerId, it) }

    fun resolveAuth(spec: ProviderSpec, explicitKey: String? = null): AuthStatus =
        resolveApiKey(spec, explicitKey)

    /**
     * Pi equivalent of dispatching one request through the owning provider.
     * [modelEntry] may carry a per-model baseUrl. [sessionId] is attached as
     * the provider's routing header when one is declared (Pi's
     * `x-opencode-session` semantics: header only when a session id
     * is present; Go rejects requests without it).
     */
    fun newClient(
        spec: ProviderSpec,
        apiKey: String,
        modelEntry: ModelEntry? = null,
        sessionId: String? = null,
    ): PiCompatClient {
        val baseUrl = modelEntry?.baseUrl?.ifBlank { null } ?: spec.baseUrl.ifBlank { null }
            ?: error("provider '${spec.id}' has no endpoint configured")
        val cleanKey = ApiKeys.normalize(apiKey)
        val headers = if (spec.sessionHeader != null && sessionId != null) {
            mapOf(spec.sessionHeader to sessionId)
        } else {
            emptyMap()
        }
        val catalog = listModels(spec.id).mapNotNull { modelFor(spec.id, it) }
        return PiCompatClient(
            spec = spec,
            apiKey = cleanKey,
            httpClientFactory = httpClientFactory(),
            catalog = catalog,
            baseUrlOverride = baseUrl,
            extraHeaders = headers,
        )
    }

    /**
     * Pull the provider's live `/models` listing (OpenAI shape
     * `{"data": [{"id": ...}]}`) and merge it over the known catalog:
     * known rows keep their context/vision metadata, unknown ids come back
     * as stubs the user fills in. Pi does the same via `models.refresh()`.
     */
    fun refreshModels(spec: ProviderSpec, apiKey: String): List<ModelEntry> {
        val base = spec.baseUrl.ifBlank {
            throw IllegalStateException("provider '${spec.id}' has no endpoint to refresh")
        }
        val key = ApiKeys.normalize(apiKey)
        if (key.isEmpty()) throw IllegalArgumentException("请先填写 API Key")
        val body = try {
            val conn = URI("$base/models").toURL().openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000
            conn.readTimeout = 30_000
            conn.requestMethod = "GET"
            conn.setRequestProperty("Authorization", "Bearer $key")
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }
            if (code !in 200..299) {
                throw IllegalStateException("refresh failed: HTTP $code")
            }
            text.orEmpty()
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException("refresh failed for '${spec.id}': ${e.message}")
        }
        val ids = parseModelIds(body)
        val known = listModels(spec.id).associateBy { it.id }
        return (known.values.toList() +
            ids.filter { it !in known }.map { ModelEntry(it) })
            .sortedBy { it.id }
    }

    internal fun parseModelIds(body: String): List<String> = try {
        Json.parseToJsonElement(body).jsonObject["data"]?.jsonArray
            ?.mapNotNull {
                runCatching {
                    it.jsonObject["id"]?.jsonPrimitive
                        ?.takeIf { e -> e.isString }?.content
                }.getOrNull()
            }.orEmpty()
    } catch (e: Exception) {
        throw IllegalArgumentException("could not parse models list")
    }

    /**
     * MultiLLMPromptExecutor (commonMain) instead of PromptExecutorBuilder:
     * the builder is JVM-only and missing from the Android artifact.
     */
    fun newExecutor(vararg clients: LLMClient): PromptExecutor =
        MultiLLMPromptExecutor(*clients)
}
