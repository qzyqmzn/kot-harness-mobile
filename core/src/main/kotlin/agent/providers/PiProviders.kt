package agent.providers

/**
 * The built-in provider table: every Pi provider that speaks plain
 * OpenAI `chat/completions` and needs nothing but baseUrl + API key.
 *
 * Each row verified against Pi (`packages/ai/src/providers/<id>.ts` for the
 * baseUrl, `envApiKeyAuth(...)` call for the env vars):
 * - groq, cerebras, together, baseten, nvidia, huggingface, ant-ling,
 *   moonshotai(+cn), kimi-coding, qwen-token-plan x4, xiaomi x4, zai(+cn)
 *
 * Deliberately NOT here (different wire protocol or auth, same as Pi):
 * - xai, meta: Pi uses `openai-responses` for them, not chat completions.
 * - minimax(+cn), vercel-ai-gateway: Pi uses `anthropic-messages`.
 * - fireworks: Pi dispatches per model (OpenAI- and Anthropic-compatible).
 * - openai-codex, github-copilot: OAuth/subscription flows.
 * - azure, bedrock, vertex: ambient/IAM credentials, no plain env key.
 * - radius, typesafe: custom decision/classifier APIs.
 * - openai, anthropic, google, openrouter, mistral, ollama, bedrock:
 *   already covered by Koog itself, use Koog's clients directly.
 * - deepseek: official DeepSeek API is plain OpenAI chat-completions, added below.
 */
object PiProviders {

    val ALL: List<ProviderSpec> = listOf(
        // DeepSeek official API (OpenAI-compatible):
        // POST https://api.deepseek.com/chat/completions, GET https://api.deepseek.com/models
        // Docs: https://api-docs.deepseek.com (models deepseek-flash / deepseek-v4-pro).
        ProviderSpec(
            id = "deepseek",
            displayName = "DeepSeek 官方",
            baseUrl = "https://api.deepseek.com",
            apiKeyEnvVars = listOf("DEEPSEEK_API_KEY"),
        ),
        ProviderSpec(
            id = "groq",
            displayName = "Groq",
            baseUrl = "https://api.groq.com/openai/v1",
            apiKeyEnvVars = listOf("GROQ_API_KEY"),
        ),
        ProviderSpec(
            id = "cerebras",
            displayName = "Cerebras",
            baseUrl = "https://api.cerebras.ai/v1",
            apiKeyEnvVars = listOf("CEREBRAS_API_KEY"),
        ),
        ProviderSpec(
            id = "together",
            displayName = "Together AI",
            baseUrl = "https://api.together.ai/v1",
            apiKeyEnvVars = listOf("TOGETHER_API_KEY"),
        ),
        ProviderSpec(
            id = "baseten",
            displayName = "Baseten",
            baseUrl = "https://inference.baseten.co/v1",
            apiKeyEnvVars = listOf("BASETEN_API_KEY"),
        ),
        ProviderSpec(
            id = "nvidia",
            displayName = "NVIDIA NIM",
            baseUrl = "https://integrate.api.nvidia.com/v1",
            apiKeyEnvVars = listOf("NVIDIA_API_KEY"),
        ),
        ProviderSpec(
            id = "huggingface",
            displayName = "Hugging Face",
            baseUrl = "https://router.huggingface.co/v1",
            apiKeyEnvVars = listOf("HF_TOKEN"),
        ),
        ProviderSpec(
            id = "ant-ling",
            displayName = "Ant Ling",
            baseUrl = "https://api.ant-ling.com/v1",
            apiKeyEnvVars = listOf("ANT_LING_API_KEY"),
        ),
        ProviderSpec(
            id = "moonshotai",
            displayName = "Moonshot AI",
            baseUrl = "https://api.moonshot.ai/v1",
            apiKeyEnvVars = listOf("MOONSHOT_API_KEY"),
        ),
        ProviderSpec(
            id = "moonshotai-cn",
            displayName = "Moonshot AI (China)",
            baseUrl = "https://api.moonshot.cn/v1",
            apiKeyEnvVars = listOf("MOONSHOT_API_KEY"),
        ),
        ProviderSpec(
            id = "kimi-coding",
            displayName = "Kimi For Coding",
            baseUrl = "https://api.kimi.com/coding/v1",
            apiKeyEnvVars = listOf("KIMI_API_KEY"),
        ),
        ProviderSpec(
            id = "qwen-token-plan-team",
            displayName = "Qwen Token Plan (Team)",
            baseUrl = "https://token-plan.maas.qwencloudapi.com/compatible-mode/v1",
            apiKeyEnvVars = listOf("QWEN_TOKEN_PLAN_TEAM_API_KEY"),
        ),
        ProviderSpec(
            id = "qwen-token-plan-individual",
            displayName = "Qwen Token Plan (Individual)",
            baseUrl = "https://token-plan.maas.qwencloudapi.com/compatible-mode/v1",
            apiKeyEnvVars = listOf("QWEN_TOKEN_PLAN_INDIVIDUAL_API_KEY"),
        ),
        ProviderSpec(
            id = "qwen-token-plan-team-cn",
            displayName = "Qwen Token Plan (Team, China)",
            baseUrl = "https://token-plan.maas.qianwenaiapi.com/compatible-mode/v1",
            apiKeyEnvVars = listOf("QWEN_TOKEN_PLAN_TEAM_CN_API_KEY"),
        ),
        ProviderSpec(
            id = "qwen-token-plan-individual-cn",
            displayName = "Qwen Token Plan (Individual, China)",
            baseUrl = "https://token-plan.maas.qianwenaiapi.com/compatible-mode/v1",
            apiKeyEnvVars = listOf("QWEN_TOKEN_PLAN_INDIVIDUAL_CN_API_KEY"),
        ),
        ProviderSpec(
            id = "xiaomi",
            displayName = "Xiaomi MiMo",
            baseUrl = "https://api.xiaomimimo.com/v1",
            apiKeyEnvVars = listOf("XIAOMI_API_KEY"),
        ),
        ProviderSpec(
            id = "xiaomi-token-plan-cn",
            displayName = "Xiaomi Token Plan (China)",
            baseUrl = "https://token-plan-cn.xiaomimimo.com/v1",
            apiKeyEnvVars = listOf("XIAOMI_TOKEN_PLAN_CN_API_KEY"),
        ),
        ProviderSpec(
            id = "xiaomi-token-plan-ams",
            displayName = "Xiaomi Token Plan (Amsterdam)",
            baseUrl = "https://token-plan-ams.xiaomimimo.com/v1",
            apiKeyEnvVars = listOf("XIAOMI_TOKEN_PLAN_AMS_API_KEY"),
        ),
        ProviderSpec(
            id = "zai",
            displayName = "Z.AI",
            baseUrl = "https://api.z.ai/api/coding/paas/v4",
            apiKeyEnvVars = listOf("ZAI_API_KEY"),
        ),
        ProviderSpec(
            id = "zai-coding-cn",
            displayName = "Z.AI Coding (China)",
            baseUrl = "https://open.bigmodel.cn/api/coding/paas/v4",
            apiKeyEnvVars = listOf("ZAI_CODING_CN_API_KEY"),
        ),
        // OpenCode Zen/Go endpoints verified live 2026-12-09
        // (GET {base}/models 200 with a real key; chat completions require
        // x-opencode-session, MissingSessionID otherwise). The chat-completions
        // subset shares one baseUrl each; other protocols need other clients.
        ProviderSpec(
            id = "opencode",
            displayName = "OpenCode Zen",
            baseUrl = "https://opencode.ai/inference/openai/v1",
            apiKeyEnvVars = listOf("OPENCODE_API_KEY"),
            sessionHeader = "x-opencode-session",
        ),
        ProviderSpec(
            id = "opencode-go",
            displayName = "OpenCode Go",
            baseUrl = "https://opencode.ai/inference/go/openai/v1",
            apiKeyEnvVars = listOf("OPENCODE_API_KEY"),
            sessionHeader = "x-opencode-session",
        ),
    )

    fun find(id: String): ProviderSpec? = ALL.find { it.id == id }
}
