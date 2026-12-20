package agent.providers

/**
 * Built-in model tables for the two OpenCode providers, snapshot from
 * models.dev (experimental v2 catalog, 2026-12-09) cross-checked against a
 * live `GET {base}/models` with a real key.
 *
 * Only `chat-completions` rows are included: every row below shares one
 * endpoint, which is why these providers work with the generic client.
 * Anthropic-/Responses-protocol models are intentionally absent.
 *
 * models.json (user file) still wins on id conflicts; live `/models`
 * refresh appends unknown ids with empty metadata.
 */
object BuiltinModels {

    private fun m(id: String, ctx: Long, vision: Boolean = false) =
        ModelEntry(id = id, contextLength = ctx, vision = vision)

    /** https://opencode.ai/inference/go/openai/v1 — requires x-opencode-session. */
    val OPENCODE_GO: List<ModelEntry> = listOf(
        m("beam-contributor", 1048576),
        m("beam-free", 1048576),
        m("cat-jam-free", 1048576),
        m("deepseek-v4-pro", 1000000),
        m("deepseek-v4.1-flash", 1000000, vision = true),
        m("glm-5.2", 1000000),
        m("glm-5.3", 1000000),
        m("glm-5.3-flash", 1000000, vision = true),
        m("glm-5.4", 1000000, vision = true),
        m("hungerg-free", 1000000, vision = true),
        m("hy3", 256000),
        m("hy4", 1048576, vision = true),
        m("hy4-flash", 1048576, vision = true),
        m("hy4-preview", 1048576),
        m("iceman-contributor-free", 262144),
        m("kimi-k3", 1048576, vision = true),
        m("kimi-k3.1-pro", 1048576, vision = true),
        m("longcat-2.0", 1000000),
        m("longcat-2.5", 1000000, vision = true),
        m("longcat-2.5-free", 1000000, vision = true),
        m("longcat-2.5-preview-free", 1000000),
        m("mimo-v2.5", 1000000, vision = true),
        m("mimo-v2.5-pro", 1048576),
        m("mimo-v2.6-flash", 1048576, vision = true),
        m("mimo-v2.6-pro", 1048576, vision = true),
        m("minimax-m3.1-flash", 1000000, vision = true),
        m("minimax-m3.1-flash-free", 1000000, vision = true),
        m("minimax-m4", 1000000, vision = true),
        m("space-bunny", 1048576),
        m("step-5", 1000000, vision = true),
        m("step-5-preview", 1000000, vision = true),
        m("step-5-preview-free", 1000000, vision = true),
    )

    /** https://opencode.ai/inference/openai/v1 — requires x-opencode-session. */
    val OPENCODE: List<ModelEntry> = listOf(
        m("amazon-ergo-1.0", 1048576),
        m("beam-free", 1048576),
        m("big-pickle", 200000),
        m("cat-jam-free", 1048576),
        m("deepseek-v4-flash", 1000000),
        m("deepseek-v4-flash-free", 200000),
        m("deepseek-v4-flash-vision-exp", 1000000, vision = true),
        m("deepseek-v4-pro", 1000000),
        m("deepseek-v4.1-flash", 1000000, vision = true),
        m("deepseek-v4.1-flash-free", 200000, vision = true),
        m("deepseek-v4.1-flash-ultra-fast", 1000000, vision = true),
        m("exo-free", 1048576),
        m("fledge-alpha-free", 1048576),
        m("flint-40b-free", 262144),
        m("glm-4.6", 202752),
        m("glm-4.7", 202752),
        m("glm-4.7-free", 202752),
        m("glm-5", 202752),
        m("glm-5-free", 202752),
        m("glm-5.1", 204800),
        m("glm-5.2", 1000000),
        m("glm-5.3", 1000000),
        m("glm-5.3-flash", 1000000, vision = true),
        m("glm-5.3-flash-free", 200000, vision = true),
        m("grok-code", 256000),
        m("hy3-free", 190000),
        m("hy3-preview-free", 256000),
        m("hy4-flash-free", 1048576, vision = true),
        m("iceman-free", 262144),
        m("inkling-2-small-free", 1048576),
        m("kimi-k2", 262144),
        m("kimi-k2-thinking", 262144),
        m("kimi-k2.5", 262144, vision = true),
        m("kimi-k2.5-free", 262144, vision = true),
        m("kimi-k2.6", 262144, vision = true),
        m("kimi-k3", 1048576, vision = true),
        m("kimi-k3.1-pro", 1048576, vision = true),
        m("laguna-s-2.1-free", 256000),
        m("ling-2.6-flash-free", 262100),
        m("ling-3.0-flash-fin-free", 262144),
        m("ling-3.0-flash-free", 262144),
        m("ling-3.0-tiny-free", 262144),
        m("ling-3.1-flash-free", 262144),
        m("ll-alpha-free", 262144),
        m("longcat-2.0-free", 1000000),
        m("longcat-2.5-free", 1000000, vision = true),
        m("longcat-2.5-preview-free", 1000000),
        m("mimo-v2-flash-free", 262144),
        m("mimo-v2-omni-free", 262144),
        m("mimo-v2-pro-free", 1048576),
        m("mimo-v2.5-free", 200000, vision = true),
        m("mimo-v2.6-flash-free", 200000, vision = true),
        m("minimax-m2.1", 204800),
        m("minimax-m2.5", 204800),
        m("minimax-m2.7", 204800),
        m("minimax-m3", 512000, vision = true),
        m("minimax-m3.1-flash-free", 1000000, vision = true),
        m("mistral-large-4", 524288, vision = true),
        m("nemotron-3-super-free", 204800),
        m("nemotron-3-ultra-free", 1000000),
        m("nemotron-3.5-lightning-free", 262144),
        m("nemotron-3.5-super-vl-free", 1048576, vision = true),
        m("north-mini-code-free", 256000),
        m("pulse-alpha-free", 1048576),
        m("qwen3-coder", 262144),
        m("qwen3.8-max", 262144, vision = true),
        m("qwen3.8-omni-flash", 1000000, vision = true),
        m("ring-2.6-1t-free", 262000),
        m("seaglass-alpha-free", 1048576),
        m("space-bunny-free", 1048576),
        m("step-5-preview-free", 1000000, vision = true),
        m("tidepool-alpha-free", 1048576),
        m("trinity-large-preview-free", 131072),
        m("x-preview-f-free", 1000000),
    )

    /**
     * DeepSeek official API (https://api.deepseek.com, verified against
     * api-docs.deepseek.com pricing / thinking-mode docs).
     * - deepseek-flash: DeepSeek-V4.1-Flash-1214, 1M context, 384K max output,
     *   thinking enabled by default, vision supported.
     * - deepseek-v4-pro: DeepSeek-V4-Pro-0813, 1M context, 384K max output,
     *   thinking enabled by default, no vision.
     * - deepseek-v4-flash / deepseek-v4-flash-vision-exp: legacy names still
     *   accepted by the API and routed to the current flash model.
     */
    val DEEPSEEK: List<ModelEntry> = listOf(
        ModelEntry("deepseek-flash", contextLength = 1_000_000, maxOutputTokens = 384_000, vision = true, reasoning = true),
        ModelEntry("deepseek-v4-pro", contextLength = 1_000_000, maxOutputTokens = 384_000, reasoning = true),
        ModelEntry("deepseek-v4-flash", contextLength = 1_000_000, maxOutputTokens = 384_000, vision = true, reasoning = true),
        ModelEntry("deepseek-v4-flash-vision-exp", contextLength = 1_000_000, maxOutputTokens = 384_000, vision = true, reasoning = true),
    )

    fun forProvider(id: String): List<ModelEntry> = when (id) {
        "opencode-go" -> OPENCODE_GO
        "opencode" -> OPENCODE
        "deepseek" -> DEEPSEEK
        else -> emptyList()
    }
}
