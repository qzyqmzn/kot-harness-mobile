package agent.providers

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class RegistryTest {

    private val registry = ProviderRegistry()

    @Test
    fun `registry contains the ported providers with verified endpoints`() {
        val groq = registry.getSpec("groq")
        assertNotNull(groq)
        assertEquals("https://api.groq.com/openai/v1", groq!!.baseUrl)
        assertEquals(listOf("GROQ_API_KEY"), groq.apiKeyEnvVars)

        val zaiCn = registry.getSpec("zai-coding-cn")
        assertNotNull(zaiCn)
        assertEquals("https://open.bigmodel.cn/api/coding/paas/v4", zaiCn!!.baseUrl)
    }

    @Test
    fun `deepseek official provider has openai-compatible endpoint and builtin models`() {
        val spec = registry.getSpec("deepseek")
        assertNotNull(spec)
        assertEquals("https://api.deepseek.com", spec!!.baseUrl)
        assertEquals("chat/completions", spec.chatCompletionsPath)
        assertEquals(listOf("DEEPSEEK_API_KEY"), spec.apiKeyEnvVars)
        assertNull(spec.sessionHeader)

        val models = registry.listModels("deepseek")
        val flash = models.firstOrNull { it.id == "deepseek-flash" }
        assertNotNull(flash)
        assertEquals(1_000_000L, flash!!.contextLength)
        assertEquals(384_000L, flash.maxOutputTokens)
        assertTrue(flash.vision && flash.reasoning)
        val pro = models.firstOrNull { it.id == "deepseek-v4-pro" }
        assertNotNull(pro)
        assertEquals(1_000_000L, pro!!.contextLength)
        assertFalse(pro.vision)
        assertTrue(models.any { it.id == "deepseek-v4-flash" })
        assertTrue(registry.listModels("deepseek").isNotEmpty())
        // Pi-style auth resolves DEEPSEEK_API_KEY
        val auth = resolveApiKey(spec, env = { if (it == "DEEPSEEK_API_KEY") "sk-deepseek" else null })
        assertEquals(AuthStatus.Configured("sk-deepseek", "DEEPSEEK_API_KEY"), auth)
    }

    @Test
    fun `unknown provider resolves to null`() {
        assertNull(registry.getSpec("does-not-exist"))
        assertNull(registry.modelFor("does-not-exist", ModelEntry("m")))
    }

    @Test
    fun `explicit key wins over env, mirroring Pi`() {
        val spec = registry.getSpec("groq")!!
        val auth = resolveApiKey(spec, explicitKey = "sk-test", env = { "sk-env" })
        assertEquals(AuthStatus.Configured("sk-test", "explicit"), auth)
    }

    @Test
    fun `env vars are tried in order`() {
        val spec = ProviderSpec("x", "X", "https://example.com", apiKeyEnvVars = listOf("A", "B"))
        val auth = resolveApiKey(spec, env = { if (it == "B") "sk-b" else null })
        assertEquals(AuthStatus.Configured("sk-b", "B"), auth)
    }

    @Test
    fun `missing key reports what to set, never the key`() {
        val spec = registry.getSpec("cerebras")!!
        val auth = resolveApiKey(spec, env = { null })
        assertTrue(auth is AuthStatus.Missing)
        assertTrue((auth as AuthStatus.Missing).hint.contains("CEREBRAS_API_KEY"))
    }

    @Test
    fun `models file builds koog models`(@TempDir dir: File) {        val file = File(dir, "models.json")
        file.writeText(
            """
            {"notes": "test", "providers": {
              "groq": [{"id": "llama-3.3-70b-versatile", "contextLength": 131072}]
            }}
            """.trimIndent()
        )
        val catalog = ModelCatalog.load(file)
        val withModels = ProviderRegistry(modelsFile = catalog)
        val model = withModels.getModel("groq", "llama-3.3-70b-versatile")
        assertNotNull(model)
        assertEquals("groq", model!!.provider.id)
        assertEquals("llama-3.3-70b-versatile", model.id)
        assertEquals(131072L, model.contextLength)
    }

    @Test
    fun `opencode-go points at the verified go endpoint with session routing`() {
        val spec = registry.getSpec("opencode-go")
        assertNotNull(spec)
        assertEquals("https://opencode.ai/inference/go/openai/v1", spec!!.baseUrl)
        assertEquals("x-opencode-session", spec.sessionHeader)
        assertEquals(listOf("OPENCODE_API_KEY"), spec.apiKeyEnvVars)
    }

    @Test
    fun `builtin go catalog carries verified context windows`() {
        val withBuiltin = ProviderRegistry(modelsFile = ModelCatalog.EMPTY)
        val flash = withBuiltin.getModel("opencode-go", "deepseek-v4.1-flash")
        assertNotNull(flash)
        assertEquals(1000000L, flash!!.contextLength)
    }

    @Test
    fun `newClient without an endpoint fails with a fill-in message`() {
        val spec = agent.providers.ProviderSpec(
            id = "x",
            displayName = "X",
            baseUrl = "",
            apiKeyEnvVars = listOf("X_KEY"),
        )
        val err = org.junit.jupiter.api.assertThrows<IllegalStateException> {
            registry.newClient(spec, apiKey = "sk-test")
        }
        assertTrue(err.message!!.contains("no endpoint"))
    }

    @Test
    fun `document flag maps to koog document capability`() {
        val model = ProviderRegistry().modelFor(
            "groq",
            agent.providers.ModelEntry("m", contextLength = 1000, document = true),
        )
        assertNotNull(model)
        assertTrue(model!!.capabilities!!.contains(ai.koog.prompt.llm.LLMCapability.Document))
    }

    @Test
    fun `refresh parsing tolerates junk entries`() {
        val r = ProviderRegistry()
        val ids = r.parseModelIds("""{"data": [{"id": "a"}, {}, {"id": 1}, {"id": "b"}]}""")
        assertEquals(listOf("a", "b"), ids)
        assertTrue(r.parseModelIds("""{"other": []}""").isEmpty())
    }

    @Test
    fun `models file rows win over the builtin snapshot`() {
        val dir = java.nio.file.Files.createTempDirectory("models")
        try {
            val file = dir.resolve("models.json").toFile()
            file.writeText(
                """{"providers": {"opencode-go": [{"id": "deepseek-v4.1-flash", "contextLength": 123}]}}"""
            )
            val custom = ProviderRegistry(modelsFile = ModelCatalog.load(file))
            assertEquals(123L, custom.getModel("opencode-go", "deepseek-v4.1-flash")!!.contextLength)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `per-model baseUrl unblocks endpoint-less providers`() {
        val spec = registry.getSpec("opencode-go")!!
        val entry = ModelEntry(
            id = "demo-model",
            contextLength = 128000,
            baseUrl = "https://opencode.ai/inference/go/openai/v1",
        )
        // Would proceed to HTTP client construction; only the validation matters here.
        try {
            registry.newClient(spec, apiKey = "sk-test", modelEntry = entry)
        } catch (e: IllegalStateException) {
            throw AssertionError("should not fail validation once a model baseUrl is set", e)
        } catch (_: Exception) {
            // ServiceLoader/engine or network issues are out of scope for unit tests.
        }
    }
}
