package agent.prompt

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SillyTavernPresetTest {
    @Test
    fun `parses chat completion preset with prompt order and sampling`() {
        val json = """
            {
              "name": "我的预设",
              "temperature": 0.7,
              "top_p": 0.9,
              "top_k": 40,
              "frequency_penalty": 0.2,
              "presence_penalty": 0.1,
              "openai_max_tokens": 1024,
              "openai_max_context": 8192,
              "prompts": [
                {"identifier": "main", "name": "Main Prompt", "system_prompt": true, "role": "system", "content": "You are {{char}}."},
                {"identifier": "disabled_rule", "content": "should not appear"},
                {"identifier": "chatHistory", "marker": true},
                {"identifier": "custom", "role": "system", "content": "Be concise."}
              ],
              "prompt_order": [{
                "character_id": 100000,
                "order": [
                  {"identifier": "main", "enabled": true},
                  {"identifier": "chatHistory", "enabled": true},
                  {"identifier": "disabled_rule", "enabled": false},
                  {"identifier": "custom", "enabled": true}
                ]
              }]
            }
        """.trimIndent()

        val p = SillyTavernPresetParser.parse(json, "ignored.json")
        assertEquals("我的预设", p.name)
        assertEquals("You are {{char}}.\n\nBe concise.", p.systemPrompt)
        assertFalse(p.systemPrompt.contains("should not appear"))
        assertEquals(0.7, p.temperature)
        assertEquals(0.9, p.sampling.topP)
        assertEquals(40, p.sampling.topK)
        assertEquals(0.2, p.sampling.frequencyPenalty)
        assertEquals(0.1, p.sampling.presencePenalty)
        assertEquals(1024, p.sampling.maxTokens)
        assertEquals(8192L, p.sampling.contextLength)
        assertTrue(p.warnings.any { it.contains("酒馆宏") }, p.warnings.toString())
    }

    @Test
    fun `supports direct prompt order list string numbers and filename fallback`() {
        val json = """
            {
              "temp": "0.6",
              "top_p": "0.95",
              "max_tokens": "512",
              "prompts": [
                {"identifier": "main", "content": "System A"},
                {"identifier": "extra", "content": "System B"},
                {"identifier": "charDescription", "content": "marker content must be skipped"}
              ],
              "prompt_order": [
                {"identifier": "extra", "enabled": true},
                {"identifier": "main", "enabled": true},
                {"identifier": "charDescription", "enabled": true}
              ]
            }
        """.trimIndent()

        val p = SillyTavernPresetParser.parse(json, "C:\\presets\\my-preset.json")
        assertEquals("my-preset", p.name)
        assertEquals("System B\n\nSystem A", p.systemPrompt)
        assertFalse(p.systemPrompt.contains("marker content"))
        assertEquals(0.6, p.temperature)
        assertEquals(0.95, p.sampling.topP)
        assertEquals(512, p.sampling.maxTokens)
        assertNull(p.sampling.topK)
    }

    @Test
    fun `legacy root system prompt is prepended and array order used without prompt order`() {
        val json = """
            {
              "name": "旧预设",
              "system_prompt": "Legacy root",
              "temperature": 1,
              "prompts": [
                {"identifier": "main", "content": "Main"},
                {"identifier": "worldInfoBefore", "marker": true}
              ],
              "prompt_order": []
            }
        """.trimIndent()
        val p = SillyTavernPresetParser.parse(json)
        assertEquals("Legacy root\n\nMain", p.systemPrompt)
        assertEquals("1", formatPresetNumber(p.temperature!!))
    }

    @Test
    fun `prefers global dummy character order when several exist`() {
        val json = """
            {
              "prompts": [
                {"identifier": "main", "content": "Global main"},
                {"identifier": "custom", "content": "Character custom"}
              ],
              "prompt_order": [
                {"character_id": 100001, "order": [{"identifier": "custom", "enabled": true}]},
                {"character_id": 100000, "order": [{"identifier": "main", "enabled": true}]}
              ]
            }
        """.trimIndent()
        val p = SillyTavernPresetParser.parse(json)
        assertEquals("Global main", p.systemPrompt)
    }

    @Test
    fun `unmatched prompt order falls back to prompt array`() {
        val json = """
            {
              "prompts": [{"identifier": "custom", "content": "Only prompt"}],
              "prompt_order": [{"identifier": "main", "enabled": true}]
            }
        """.trimIndent()
        val p = SillyTavernPresetParser.parse(json)
        assertEquals("Only prompt", p.systemPrompt)
    }

    @Test
    fun `preset with only sampling fields imports without prompt and warns`() {
        val p = SillyTavernPresetParser.parse("""{"temperature": 0.8, "max_tokens": 0}""", "sampling.json")
        assertEquals("sampling", p.name)
        assertEquals("", p.systemPrompt)
        assertEquals(0.8, p.temperature)
        assertNull(p.sampling.maxTokens)
        assertTrue(p.warnings.any { it.contains("未找到系统提示词") }, p.warnings.toString())
    }

    @Test
    fun `rejects empty invalid top level and unrelated json with readable errors`() {
        assertTrue(assertThrows<IllegalArgumentException> { SillyTavernPresetParser.parse("  \n") }.message!!.contains("空"))
        assertTrue(assertThrows<IllegalArgumentException> { SillyTavernPresetParser.parse("{oops") }.message!!.contains("JSON"))
        assertTrue(assertThrows<IllegalArgumentException> { SillyTavernPresetParser.parse("[1, 2]") }.message!!.contains("顶层"))
        assertTrue(assertThrows<IllegalArgumentException> { SillyTavernPresetParser.parse("""{"foo": 1}""") }.message!!.contains("未识别"))
    }

    @Test
    fun `sampling summary and number formatting`() {
        assertEquals("1", formatPresetNumber(1.0))
        assertEquals("0.95", formatPresetNumber(0.95))
        val s = PresetSampling(topP = 0.9, topK = 20, maxTokens = 4096, frequencyPenalty = 0.5)
        assertEquals("top_p 0.9 · top_k 20 · frequency_penalty 0.5 · max_tokens 4096", s.summary())
        assertFalse(s.isEmpty())
        assertTrue(PresetSampling().isEmpty())
    }
}
