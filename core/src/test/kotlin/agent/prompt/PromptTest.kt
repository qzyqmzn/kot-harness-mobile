package agent.prompt

import ai.koog.agents.core.tools.reflect.asTool
import agent.tools.linuxBash
import agent.tools.read
import agent.tools.runPython
import agent.tools.todoWrite
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PromptTest {

    @Test
    fun `system prompt injects tool guidance only for available tools`() {
        val withTools = AgentPrompt.system(
            "deepseek-v4.1-flash",
            "/data/user/0/dev.kotharness.mobile/files/workspace",
            setOf("read", "write", "edit", "bash", "todowrite"),
        )
        assertTrue(withTools.contains("KotHarness"))
        assertTrue(withTools.contains("edit tool"))
        assertTrue(withTools.contains("todowrite"))
        assertTrue(withTools.contains("Ubuntu 24.04"))
        assertTrue(withTools.contains("/data/user/0/dev.kotharness.mobile/files/workspace"))

        val bare = AgentPrompt.system("m", "/ws", setOf("read"))
        assertFalse(bare.contains("todowrite first"))
        assertFalse(bare.contains("Use edit"))
    }

    @Test
    fun `model family variants append their tail`() {
        val base = AgentPrompt.system("deepseek-v4.1-flash", "/ws", setOf("read"))
        val claude = AgentPrompt.system("claude-sonnet-4-5", "/ws", setOf("read"))
        val gpt = AgentPrompt.system("gpt-5.2", "/ws", setOf("read"))
        assertTrue(claude.contains("# Code comments"))
        assertFalse(base.contains("# Code comments"))
        assertTrue(gpt.contains("# Final answer"))
    }

    @Test
    fun `history that fits is kept verbatim`() {
        val turns = listOf(
            ChatTurn("user", "hello"),
            ChatTurn("assistant", "hi there"),
        )
        val fitted = HistoryWindow.fit(turns, tokenBudget = 1000)
        assertEquals(turns, fitted.turns)
        assertEquals(0, fitted.dropped)
        assertNull(fitted.digest)
    }

    @Test
    fun `history over budget drops oldest turns and keeps a digest`() {
        val turns = listOf(
            ChatTurn("user", "first question " + "a".repeat(400)),
            ChatTurn("assistant", "first answer " + "b".repeat(400)),
            ChatTurn("user", "second question"),
            ChatTurn("assistant", "second answer"),
        )
        val fitted = HistoryWindow.fit(turns, tokenBudget = 60)
        assertEquals(2, fitted.dropped)
        assertEquals(2, fitted.turns.size)
        assertEquals("user", fitted.turns.first().role)
        assertEquals("second question", fitted.turns.first().text)
        assertNotNull(fitted.digest)
        assertTrue(fitted.digest!!.contains("first question"))
    }

    @Test
    fun `trimmed history never starts with an orphan assistant reply`() {
        val turns = listOf(
            ChatTurn("user", "q1"),
            ChatTurn("assistant", "a1"),
            ChatTurn("user", "q2 " + "x".repeat(200)),
            ChatTurn("assistant", "a2 " + "y".repeat(200)),
        )
        val fitted = HistoryWindow.fit(turns, tokenBudget = 30)
        assertTrue(fitted.turns.isEmpty() || fitted.turns.first().role == "user")
        assertNotNull(fitted.digest)
    }

    @Test
    fun `tool descriptors carry the opencode-style descriptions`() {
        val read = ::read.asTool().descriptor
        assertEquals("read", read.name)
        assertTrue(read.description.contains("1-based line number"))
        val readParams = read.requiredParameters + read.optionalParameters
        assertTrue(readParams.any { it.name == "path" && it.description.contains("workspace") })
        assertTrue(readParams.any { it.name == "offset" && it.description.isNotBlank() })

        val python = ::runPython.asTool().descriptor
        assertTrue(python.description.contains("Ubuntu"), python.description)
        val pythonParams = python.requiredParameters + python.optionalParameters
        assertTrue(pythonParams.any { it.name == "code" && it.description.isNotBlank() })

        val linux = ::linuxBash.asTool().descriptor
        assertTrue(linux.description.contains("Ubuntu 24.04"))

        val todo = ::todoWrite.asTool().descriptor
        assertTrue(todo.description.contains("full list"))
    }
}
