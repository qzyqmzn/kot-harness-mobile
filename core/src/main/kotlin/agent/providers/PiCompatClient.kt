package agent.providers

import ai.koog.http.client.KoogHttpClient
import ai.koog.prompt.executor.clients.ConnectionTimeoutConfig
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import ai.koog.prompt.executor.clients.openai.base.OpenAICompatibleToolDescriptorSchemaGenerator
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.utils.time.KoogClock
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy

/**
 * Pi-style provider identity. Koog's [LLMProvider] is an open class with one
 * predefined object per built-in provider; third-party endpoints get their own
 * instance here, the same pattern Koog itself uses.
 */
class PiProvider(id: String, display: String) : LLMProvider(id, display)

/**
 * One client class for every [ProviderSpec] in the registry.
 *
 * Pi equivalent: `createProvider({ ..., api: openAICompletionsApi() })` — all
 * these providers share one wire implementation, only baseUrl/auth differ.
 * Same idea here: subclass Koog's [OpenAILLMClient] (itself built on
 * `AbstractOpenAILLMClient`), point it at the provider's baseUrl, and report
 * the Pi-style provider identity.
 *
 * The HTTP client is built here (instead of Koog's fixed-header helper) so
 * providers like OpenCode can add their per-request routing header
 * (`x-opencode-session`, mirroring Pi's `withOpenCodeSessionHeader`) and so a
 * model row can override the endpoint (mirroring Pi's per-model baseUrl).
 */
class PiCompatClient(
    val spec: ProviderSpec,
    apiKey: String,
    httpClientFactory: KoogHttpClient.Factory,
    clock: KoogClock = KoogClock.System,
    private val catalog: List<LLModel> = emptyList(),
    baseUrlOverride: String? = null,
    extraHeaders: Map<String, String> = emptyMap(),
    timeoutConfig: ConnectionTimeoutConfig = ConnectionTimeoutConfig(),
    toolsConverter: OpenAICompatibleToolDescriptorSchemaGenerator = OpenAICompatibleToolDescriptorSchemaGenerator(),
) : OpenAILLMClient(
    settings = OpenAIClientSettings(
        baseUrl = baseUrlOverride?.ifBlank { null } ?: spec.baseUrl,
        chatCompletionsPath = spec.chatCompletionsPath,
    ),
    httpClient = httpClientFactory.create(
        clientName = "PiCompatClient/${spec.id}",
        baseUrl = baseUrlOverride?.ifBlank { null } ?: spec.baseUrl,
        headers = mapOf("Authorization" to "Bearer $apiKey") + extraHeaders,
        queryParameters = emptyMap(),
        requestTimeoutMillis = timeoutConfig.requestTimeoutMillis,
        connectTimeoutMillis = timeoutConfig.connectTimeoutMillis,
        socketTimeoutMillis = timeoutConfig.socketTimeoutMillis,
        json = defaultJson,
    ),
    clock = clock,
    toolsConverter = toolsConverter,
) {
    override fun llmProvider(): LLMProvider = PiProvider(spec.id, spec.displayName)

    /**
     * Pi's catalog reads are synchronous against the last-known list; same here.
     * Live `/models` refresh is intentionally left out of v1 (Pi does it via
     * `models.refresh()`; add it when a provider's models endpoint is needed).
     */
    override suspend fun models(): List<LLModel> = catalog

    private companion object {
        // Same wire format as Koog's own OpenAI clients.
        @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
        val defaultJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
            explicitNulls = false
            namingStrategy = JsonNamingStrategy.SnakeCase
        }

        @Suppress("unused")
        private val staticLogger = KotlinLogging.logger { }
    }
}
