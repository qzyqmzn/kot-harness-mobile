package agent.providers

/**
 * One provider entry: an OpenAI-chat-completions-compatible endpoint plus how
 * its API key resolves. This is the Kotlin port of Pi's `createProvider`
 * input (`packages/ai/src/models.ts`) for the providers that share Pi's
 * `openai-completions` wire protocol.
 *
 * Pi reference: `packages/ai/src/providers/<id>.ts`, each a ~15 line factory
 * of `createProvider({ id, name, baseUrl, auth: envApiKeyAuth(...), ... })`.
 */
data class ProviderSpec(
    /** Stable id, e.g. "groq". Mirrors Pi's provider id. */
    val id: String,
    /** Human display name, e.g. "Groq". */
    val displayName: String,
    /** Endpoint root, e.g. "https://api.groq.com/openai/v1". */
    val baseUrl: String,
    /** Path appended to [baseUrl]. Pi posts to `<baseUrl>/chat/completions`. */
    val chatCompletionsPath: String = "chat/completions",
    /** Env vars tried in order, e.g. ["GROQ_API_KEY"]. Mirrors Pi's env list. */
    val apiKeyEnvVars: List<String>,
    /**
     * Per-request routing header, e.g. OpenCode's `x-opencode-session`.
     * Mirrors Pi's `withOpenCodeSessionHeader`: sent only when the caller
     * supplies a session id. Null = no extra header.
     */
    val sessionHeader: String? = null,
)
