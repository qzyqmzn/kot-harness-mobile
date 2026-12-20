package agent.prompt

import agent.tools.ApprovalDecision
import agent.tools.Approvals
import agent.tools.FileToolsWorkspace
import agent.tools.PermEffect
import agent.tools.PermRule
import agent.tools.PermissionPolicy
import agent.tools.Workspace
import agent.tools.grep
import agent.tools.stripHtml
import agent.tools.webFetch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path

class StrategyTest {

    private fun turn(role: String, text: String, id: Long = 0) = ChatTurn(role, text, id)

    @Test
    fun `compaction plan keeps recent turns and folds old exchanges at a user boundary`() {
        val turns = listOf(
            turn("user", "q1 " + "a".repeat(600), 1),
            turn("assistant", "a1 " + "b".repeat(600), 2),
            turn("user", "q2 " + "c".repeat(600), 3),
            turn("assistant", "a2 " + "d".repeat(600), 4),
            turn("user", "q3 latest", 5),
        )
        val (older, recent) = Compaction.plan(turns, keepRecentTokens = 20)!!
        assertEquals(4, older.size)
        assertEquals("q3 latest", recent.single().text)
        assertEquals(5, recent.single().id)
        // A split that would leave an assistant reply orphaned moves it into the folded part.
        val (older2, recent2) = Compaction.plan(turns, keepRecentTokens = 170)!!
        assertEquals("user", recent2.first().role)
        assertTrue(older2.all { it.role == "user" || it.role == "assistant" })
    }

    @Test
    fun `compaction plan refuses when there is nothing old enough`() {
        assertNull(Compaction.plan(listOf(turn("user", "hi"), turn("assistant", "hello")), 1000))
        assertNull(Compaction.plan(emptyList(), 100))
    }

    @Test
    fun `compaction prompt carries template and previous checkpoint`() {
        val system = Compaction.systemPrompt()
        assertTrue(system.contains("## Objective"))
        assertTrue(system.contains("## Work State"))
        assertTrue(system.contains("## Next Move"))
        val first = Compaction.summaryRequest(null, listOf(turn("user", "write report"), turn("assistant", "started")))
        assertTrue(first.contains("Conversation to summarize"))
        assertTrue(first.contains("User:\nwrite report"))
        val update = Compaction.summaryRequest("## Objective\n- report", listOf(turn("user", "more")))
        assertTrue(update.contains("Existing checkpoint"))
        assertTrue(update.contains("consolidated summary"))
    }

    @Test
    fun `compaction ceiling matches opencode reserve formula`() {
        // OpenCode calculateCeiling: window - max(floor(window * 0.15), 16000 when window >= 32k).
        assertEquals(84_000, Compaction.triggerTokens(100_000))
        assertEquals(1_000_000 - 150_000, Compaction.triggerTokens(1_000_000))
        assertEquals(8_192 - 1_228, Compaction.triggerTokens(8_192))
        assertFalse(Compaction.shouldCompact(1000, 100_000))
        assertFalse(Compaction.shouldCompact(50_000, 100_000))
        assertTrue(Compaction.shouldCompact(84_000, 100_000))
        assertTrue(Compaction.triggerTokens(8192) > 0)
        assertTrue(Compaction.keepRecentTokens(8192) < Compaction.triggerTokens(8192))
        // Default verbatim keep is 15k tokens, capped down on small windows.
        assertEquals(15_000, Compaction.keepRecentTokens(200_000))
        assertTrue(Compaction.keepRecentTokens(1_000_000) <= 15_000)
    }

    @Test
    fun `summary template check and nudge match opencode`() {
        val good = Compaction.TEMPLATE_HEADINGS.joinToString("\n") { "$it\n- x" }
        assertTrue(Compaction.hasTemplateHeadings(good))
        assertFalse(Compaction.hasTemplateHeadings("## Objective\n- x"))
        assertFalse(Compaction.hasTemplateHeadings("plain prose summary"))
        assertTrue(Compaction.nudge().contains("## Work State"))
        // Shrink steps retry smaller transcripts after failures.
        assertEquals(4, Compaction.SHRINK_STEPS.size)
        assertTrue(Compaction.SHRINK_STEPS.last() < 0.5)
    }

    @Test
    fun `overflow and media limit errors are classified for recovery`() {
        assertEquals(RecoveryKind.CONTEXT_OVERFLOW, ErrorRecovery.classify(RuntimeException("This model's maximum context length is 128000 tokens")))
        assertEquals(RecoveryKind.CONTEXT_OVERFLOW, ErrorRecovery.classify(RuntimeException("HTTP 413 Payload Too Large")))
        assertEquals(RecoveryKind.MEDIA_LIMIT, ErrorRecovery.classify(RuntimeException("At most 10 images are supported per request")))
        assertEquals(RecoveryKind.MEDIA_LIMIT, ErrorRecovery.classify(RuntimeException("Too many images in the conversation")))
        assertEquals(RecoveryKind.NONE, ErrorRecovery.classify(RuntimeException("HTTP 401 Unauthorized")))
        assertEquals(RecoveryKind.NONE, ErrorRecovery.classify(RuntimeException("connection reset")))
    }

    @Test
    fun `background precompute window sits just below the compaction ceiling`() {
        val limit = 100_000L
        val ceiling = Compaction.triggerTokens(limit)
        assertFalse(Compaction.shouldPrecompute((ceiling * 0.5).toInt(), limit))
        assertTrue(Compaction.shouldPrecompute(ceiling - 5_000, limit))
        assertFalse(Compaction.shouldPrecompute(ceiling, limit))
        assertTrue(Compaction.shouldPrecompute(8_192 - 1_500, 8_192))
    }

    @Test
    fun `chat turn ids survive history fitting`() {
        val fitted = HistoryWindow.fit(listOf(turn("user", "a", 7), turn("assistant", "b", 8)), 1000)
        assertEquals(listOf(7L, 8L), fitted.turns.map { it.id })
    }

    @Test
    fun `instructions load from workspace AGENTS md and cap size`(@TempDir dir: Path) {
        assertNull(Instructions.loadWorkspaceInstructions(dir.toFile()))
        dir.resolve("AGENTS.md").toFile().writeText("# Rules\nUse 2-space indent.")
        assertEquals("# Rules\nUse 2-space indent.", Instructions.loadWorkspaceInstructions(dir.toFile()))
        assertTrue(Instructions.instructionsBlock("x").contains("AGENTS.md"))
        assertTrue(Instructions.memoryBlock("likes tea").contains("Long-term memory"))
    }

    @Test
    fun `system prompt adds skills goal and new tool guidance`() {
        val text = AgentPrompt.system(
            "m", "/ws", setOf("read", "websearch", "question", "subagent", "patch", "skill"),
            goal = "ship the mobile app",
            skills = listOf(SkillInfo("lab-report", "Write lab reports", "body", "skills/lab-report/SKILL.md")),
        )
        assertTrue(text.contains("# Current goal") && text.contains("ship the mobile app"), text.take(200))
        assertTrue(text.contains("# Available skills") && text.contains("lab-report: Write lab reports"))
        assertTrue(text.contains("websearch") && text.contains("question") && text.contains("subagent") && text.contains("patch"))
    }

    @Test
    fun `system prompt carries plan mode, memory and project instructions`() {
        val plan = AgentPrompt.system(
            "deepseek-v4.1-flash", "/ws", PLAN_MODE_TOOLS,
            mode = AgentMode.PLAN, memory = "prefers metric units", instructions = "Use tabs",
        )
        assertTrue(plan.contains("# Plan mode"))
        assertTrue(plan.contains("prefers metric units"))
        assertTrue(plan.contains("Use tabs"))
        assertFalse(plan.contains("Use the write tool"))
        val build = AgentPrompt.system("m", "/ws", setOf("read", "write", "edit", "webfetch"))
        assertFalse(build.contains("# Plan mode"))
        assertTrue(build.contains("webfetch"))
    }

    @Test
    fun `retry policy retries transient failures and not permanent ones`() {
        assertTrue(RetryPolicy.isRetryable(IOException("Software caused connection abort")))
        assertTrue(RetryPolicy.isRetryable(RuntimeException("HTTP 503 Service Unavailable")))
        assertTrue(RetryPolicy.isRetryable(RuntimeException("Request timed out")))
        assertFalse(RetryPolicy.isRetryable(RuntimeException("HTTP 401 Unauthorized")))
        assertFalse(RetryPolicy.isRetryable(RuntimeException("invalid_api_key")))
        assertFalse(RetryPolicy.isRetryable(CancellationException("stopped")))
    }

    @Test
    fun `with retry succeeds after transient errors`() = runBlocking {
        var calls = 0
        val retries = mutableListOf<Int>()
        val result = RetryPolicy.withRetry(longArrayOf(1, 1, 1), onRetry = { n, _, _ -> retries += n }) {
            calls++
            if (calls < 3) throw IOException("connection reset")
            "ok"
        }
        assertEquals("ok", result)
        assertEquals(listOf(1, 2), retries)
        assertThrows<IOException> {
            runBlocking {
                RetryPolicy.withRetry(longArrayOf(1, 1)) { throw IOException("connection reset") }
            }
        }
    }

    @Test
    fun `approval decisions allow always saves an action rule and deny fails closed`(@TempDir dir: Path) {
        val saved = mutableListOf<PermRule>()
        val oldAsk = Approvals.ask
        val oldSaved = Approvals.savedRules
        val oldSession = Approvals.sessionRules
        val oldRemember = Approvals.rememberRule
        try {
            Approvals.savedRules = { saved.toList() }
            Approvals.sessionRules = { emptyList() }
            Approvals.rememberRule = { rule -> saved += rule }
            var asked = 0
            Approvals.ask = { _, _ -> asked++; ApprovalDecision.ALLOW_ALWAYS }
            Approvals.check("write", "a.txt")
            assertEquals(1, asked)
            assertTrue(saved.any { it.action == "write" && it.resource == "*" && it.effect == PermEffect.ALLOW })
            Approvals.check("write", "b.txt")
            assertEquals(1, asked)
            // dangerous commands stay denied even with a saved rule or auto preset
            assertThrows<IllegalStateException> { Approvals.check("bash", "rm -rf /") }
            Approvals.savedRules = { emptyList() }
            Approvals.sessionRules = { PermissionPolicy.modeRules("auto") }
            Approvals.check("write", "auto-ok.txt")
            assertEquals(1, asked)
            assertThrows<IllegalStateException> { Approvals.check("bash", "rm -rf /") }
            Approvals.sessionRules = { emptyList() }
            Approvals.ask = { _, _ -> ApprovalDecision.DENY }
            assertThrows<IllegalStateException> { Approvals.check("write", "c.txt") }
        } finally {
            Approvals.ask = oldAsk
            Approvals.savedRules = oldSaved
            Approvals.sessionRules = oldSession
            Approvals.rememberRule = oldRemember
        }
    }

    @Test
    fun `permission rules use action and resource wildcards with layered fallback`() {
        assertTrue(PermissionPolicy.wildcardMatch("*", "anything"))
        assertTrue(PermissionPolicy.wildcardMatch("*.env", "config/.env"))
        assertTrue(PermissionPolicy.wildcardMatch("src/**/*.kt", "src/main/a.kt"))
        assertTrue(PermissionPolicy.wildcardMatch("src/**/*.kt", "src/a.kt"))
        assertFalse(PermissionPolicy.wildcardMatch("*.env", "config/.env.local"))
        assertTrue(PermissionPolicy.wildcardMatch("read?", "read1"))

        val defaults = PermissionPolicy.defaultRules()
        assertEquals(PermEffect.ALLOW, PermissionPolicy.evaluate(defaults, "read", "notes.txt"))
        assertEquals(PermEffect.ASK, PermissionPolicy.evaluate(defaults, "read", "secret/.env"))
        assertEquals(PermEffect.ASK, PermissionPolicy.evaluate(defaults, "write", "a.txt"))

        // session preset layer overrides defaults (last layer wins)
        val auto = PermissionPolicy.override(defaults, PermissionPolicy.modeRules("auto"))
        assertEquals(PermEffect.ALLOW, PermissionPolicy.evaluate(auto, "write", "a.txt"))
        val plan = PermissionPolicy.override(defaults, PermissionPolicy.modeRules("plan"))
        assertEquals(PermEffect.DENY, PermissionPolicy.evaluate(plan, "write", "a.txt"))
        assertEquals(PermEffect.ALLOW, PermissionPolicy.evaluate(plan, "read", "a.txt"))

        // saved rules are fallback only when base is ask (never override allow/deny)
        val saved = listOf(PermRule("write", "reports/*", PermEffect.ALLOW), PermRule("read", "*", PermEffect.ALLOW))
        assertEquals(PermEffect.ALLOW, PermissionPolicy.fallback(PermEffect.ASK, saved, "write", listOf("reports/a.md")))
        assertEquals(PermEffect.ASK, PermissionPolicy.fallback(PermEffect.ASK, saved, "write", listOf("other/a.md")))
        assertEquals(PermEffect.DENY, PermissionPolicy.fallback(PermEffect.DENY, saved, "write", listOf("reports/a.md")))
        assertEquals(PermEffect.ALLOW, PermissionPolicy.fallback(PermEffect.ALLOW, listOf(PermRule("*", "*", PermEffect.DENY)), "read", listOf("a")))

        // multiple resources: deny > ask > allow
        val mixed = listOf(PermRule("write", "ok/*", PermEffect.ALLOW), PermRule("write", "secret/*", PermEffect.DENY))
        assertEquals(PermEffect.DENY, PermissionPolicy.evaluateAll(mixed, "write", listOf("ok/a", "secret/b")))
        assertEquals(PermEffect.ALLOW, PermissionPolicy.evaluateAll(mixed, "write", listOf("ok/a", "ok/b")))
    }

    @Test
    fun `grep supports literal, case and limit options`(@TempDir dir: Path) {
        FileToolsWorkspace.workspace = Workspace(dir)
        dir.resolve("a.txt").toFile().writeText("Alpha beta\nALPHA gamma\nx.y literal\nxAy regex\n")
        assertTrue(grep("ALPHA").contains("a.txt:2:"))
        val insensitive = grep("alpha", caseSensitive = false)
        assertEquals(2, insensitive.lines().size)
        assertEquals(2, grep("x.y").lines().size)
        val literal = grep("x.y", literal = true)
        assertEquals(1, literal.lines().size)
        assertTrue(literal.contains("x.y literal"))
        assertEquals(1, grep("ALPHA", limit = 1).lines().size)
    }

    @Test
    fun `stripHtml removes scripts, tags and decodes entities`() {
        val html = "<html><head><style>p{color:red}</style><script>alert(1)</script></head>" +
            "<body><h1>Title</h1><p>Hello&nbsp;<b>world</b> &amp; friends</p></body></html>"
        val text = stripHtml(html)
        assertTrue(text.contains("Title"))
        assertTrue(text.contains("Hello world & friends"))
        assertFalse(text.contains("alert"))
        assertFalse(text.contains("color:red"))
        assertThrows<IllegalArgumentException> { webFetch("file:///etc/passwd") }
        assertThrows<IllegalArgumentException> { webFetch("https://example.com", timeoutSeconds = 1) }
    }
}
