package agent.android

import agent.media.Upload
import agent.prompt.AgentMode
import agent.prompt.AgentPrompt
import agent.prompt.ChatTurn
import agent.prompt.Compaction
import agent.prompt.ErrorRecovery
import agent.prompt.HistoryWindow
import agent.prompt.Instructions
import agent.prompt.PLAN_MODE_TOOLS
import agent.prompt.RecoveryKind
import agent.prompt.RetryPolicy
import agent.prompt.RetryingExecutor
import agent.prompt.SkillInfo
import agent.prompt.Skills
import agent.prompt.PresetSampling
import agent.providers.ModelEntry
import agent.providers.PiCompatClient
import agent.providers.ProviderRegistry
import agent.tools.Approvals
import agent.tools.FileToolsWorkspace
import agent.tools.Workspace
import agent.tools.appendXlsxRow
import agent.tools.applyPatch
import agent.tools.askQuestion
import agent.tools.bash
import agent.tools.edit
import agent.tools.editDocx
import agent.tools.glob
import agent.tools.grep
import agent.tools.jobKill
import agent.tools.jobList
import agent.tools.jobOutput
import agent.tools.jobStart
import agent.tools.linuxBash
import agent.tools.listDirectory
import agent.tools.loadSkill
import agent.tools.read
import agent.tools.readDocx
import agent.tools.readPdf
import agent.tools.readXlsx
import agent.tools.runPython
import agent.tools.subagent
import agent.tools.todoRead
import agent.tools.todoWrite
import agent.tools.webFetch
import agent.tools.webSearch
import agent.tools.write
import agent.tools.writeDocx
import agent.tools.writeXlsx
import ai.koog.agents.core.environment.GenericAgentEnvironment
import ai.koog.agents.core.environment.ToolResultKind
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.core.tools.reflect.asTool
import ai.koog.http.client.ktor.KtorKoogHttpClient
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.prompt.streaming.requireEndFrame
import ai.koog.prompt.streaming.toMessageResponse
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import ai.koog.prompt.message.AttachmentContent
import ai.koog.prompt.message.AttachmentSource
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.params.LLMParams
import ai.koog.serialization.kotlinx.KotlinxSerializer
import ai.koog.utils.time.KoogClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class ResolvedConfig(
    val providerId: String,
    val modelId: String,
    val contextLength: Long,
    val apiKey: String,
    val systemPrompt: String?,
    val workspaceDir: File,
    val temperature: Double? = null,
    /** Extra sampling parameters imported from a SillyTavern-style preset. */
    val sampling: PresetSampling = PresetSampling(),
    val maxIterations: Int = 100,
    /** OpenCode-style profile: Build can mutate, Plan is read-only. */
    val mode: AgentMode = AgentMode.BUILD,
    /** Persisted compaction checkpoint carried over from earlier folds. */
    val previousSummary: String? = null,
    /** User-managed long-term memory note. */
    val memory: String? = null,
    /** Long-running goal shown to the model and in the goal bar. */
    val goal: String? = null,
    /** Workspace skills indexed in the system prompt (loaded on demand with the skill tool). */
    val skills: List<SkillInfo> = emptyList(),
    /** Child agents/depth guard: false inside subagent runs or scheduled tasks. */
    val allowSubagents: Boolean = true,
    /** Optional preset name shown in the UI. */
    val presetName: String? = null,
    /** Reasoning effort selector: auto / off / low / high / max. */
    val reasoningEffort: String = "high",
)

/**
 * One place that turns settings into a running agent, mirroring OpenCode's
 * session runner: system prompt assembly (base + tool guidance + model
 * variant + memory/instructions), tool registry per agent mode, automatic
 * LLM compaction of old turns, transient retry, and parallel tool calls
 * inside Koog's step loop.
 */
class PhoneAgent {
    private val httpFactory = KtorKoogHttpClient.Factory()
    private val registry = ProviderRegistry(httpClientFactory = { httpFactory })

    private val allToolNames: Set<String> = setOf(
        "read", "write", "edit", "glob", "grep", "list_directory", "bash",
        "linux_bash", "webfetch", "todowrite", "todoread",
        "read_docx", "read_xlsx", "read_pdf", "write_docx", "edit_docx",
        "write_xlsx", "append_xlsx_row", "run_python",
    )

    fun toolsFor(mode: AgentMode): Set<String> =
        if (mode == AgentMode.PLAN) allToolNames.filter { it in PLAN_MODE_TOOLS }.toSet() else allToolNames

    fun providerIds(): List<String> = registry.specs.map { it.id }

    fun providerDisplayNames(): Map<String, String> =
        registry.specs.associate { it.id to it.displayName }

    fun refreshModels(providerId: String, apiKey: String) =
        registry.refreshModels(
            registry.getSpec(providerId) ?: error("unknown provider: $providerId"),
            apiKey,
        )

    private fun toKoogHistory(history: List<ChatTurn>): List<Message> {
        val clock = KoogClock.System
        return history.mapNotNull { turn ->
            when (turn.role) {
                "user" -> Message.User(turn.text, RequestMetaInfo.create(clock))
                "assistant" -> Message.Assistant(turn.text, ResponseMetaInfo.create(clock))
                else -> null
            }
        }
    }

    private fun textOf(message: Message.Assistant): String =
        message.parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text }.trim()

    /** Flattens the live loop messages into text turns for in-loop overflow compaction. */
    private fun messagesToTurns(messages: List<Message>): List<ChatTurn> {
        val out = mutableListOf<ChatTurn>()
        for (m in messages) {
            when (m) {
                is Message.User -> {
                    val sb = StringBuilder()
                    for (p in m.parts) {
                        when (p) {
                            is MessagePart.Text -> sb.appendLine(p.text)
                            is MessagePart.Tool.Result -> sb.appendLine("[工具 ${p.tool} 结果] ${p.output.take(2000)}")
                            else -> sb.appendLine("[附件/媒体]")
                        }
                    }
                    val t = sb.toString().trim()
                    if (t.isNotEmpty()) out += ChatTurn("user", t)
                }
                is Message.Assistant -> {
                    val sb = StringBuilder()
                    val text = textOf(m)
                    if (text.isNotEmpty()) sb.appendLine(text)
                    for (call in m.parts.filterIsInstance<MessagePart.Tool.Call>()) {
                        sb.appendLine("[调用工具 ${call.tool} ${call.args.take(300)}]")
                    }
                    val t = sb.toString().trim()
                    if (t.isNotEmpty()) out += ChatTurn("assistant", t)
                }
                else -> {}
            }
        }
        return out
    }

    /**
     * Media-limit recovery: replaces user messages containing non-text parts
     * (images/PDFs) with plain text, keeping the newest media user message
     * unless [trimLast] is true. Returns true when something was changed.
     */
    private fun trimOlderMedia(messages: MutableList<Message>, trimLast: Boolean): Boolean {
        val mediaIdx = messages.indices.filter { i ->
            val m = messages[i]
            m is Message.User && m.parts.any { it !is MessagePart.Text }
        }
        if (mediaIdx.isEmpty()) return false
        val keep = if (!trimLast) mediaIdx.last() else -1
        var changed = false
        for (i in mediaIdx) {
            if (i == keep) continue
            val m = messages[i] as Message.User
            val text = m.parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text }.trim()
            val replacement = (if (text.isNotEmpty()) "$text\n" else "") + "[较早的图片/附件已因模型媒体限制移除]"
            messages[i] = Message.User(replacement, RequestMetaInfo.create(KoogClock.System))
            changed = true
        }
        return changed
    }

    /** Compact one-line preview for tool arguments (shown in the live process card). */
    private fun summarizeArgsRaw(raw: String): String {
        val s = raw.replace(Regex("\\s+"), " ").trim()
        return if (s.length > 240) s.take(240) + "…" else s
    }

    private fun summarizeResultText(text: String): String {
        val s = text.trim()
        return if (s.length > 240) s.take(240) + "…" else s
    }

    private fun build(
        cfg: ResolvedConfig,
        sessionId: String?,
        onRetry: (attempt: Int, delayMs: Long, error: Throwable) -> Unit = { _, _, _ -> },
        allowSubagents: Boolean = cfg.allowSubagents,
    ): Triple<PromptExecutor, LLModel, ToolRegistry> {
        val spec = registry.getSpec(cfg.providerId)
            ?: error("unknown provider: ${cfg.providerId}")
        FileToolsWorkspace.workspace = Workspace(cfg.workspaceDir.toPath())
        val entry = registry.listModels(cfg.providerId).find { it.id == cfg.modelId }
            ?: ModelEntry(cfg.modelId, contextLength = cfg.contextLength)
        val model = registry.modelFor(cfg.providerId, entry)
            ?: error("unknown provider: ${cfg.providerId}")
        // Stable per chat so the x-opencode-session routing header stays the same.
        val client: PiCompatClient = registry.newClient(
            spec, cfg.apiKey, modelEntry = entry,
            sessionId = sessionId ?: UUID.randomUUID().toString(),
        )
        val executor = RetryingExecutor(registry.newExecutor(client), onRetry = onRetry)
        val tools = ToolRegistry {
            // Read-only / planning tools available in both Build and Plan modes.
            tool(::read.asTool())
            tool(::glob.asTool())
            tool(::grep.asTool())
            tool(::listDirectory.asTool())
            tool(::webFetch.asTool())
            tool(::webSearch.asTool())
            tool(::loadSkill.asTool())
            tool(::askQuestion.asTool())
            tool(::todoWrite.asTool())
            tool(::todoRead.asTool())
            tool(::readDocx.asTool())
            tool(::readXlsx.asTool())
            tool(::readPdf.asTool())
            if (cfg.mode == AgentMode.BUILD) {
                // Mutating / executing tools only in Build mode (OpenCode plan agent is read-only).
                tool(::write.asTool())
                tool(::edit.asTool())
                tool(::applyPatch.asTool())
                tool(::bash.asTool())
                tool(::linuxBash.asTool())
                tool(::writeDocx.asTool())
                tool(::editDocx.asTool())
                tool(::writeXlsx.asTool())
                tool(::appendXlsxRow.asTool())
                tool(::runPython.asTool())
                tool(::jobStart.asTool())
                tool(::jobList.asTool())
                tool(::jobOutput.asTool())
                tool(::jobKill.asTool())
                if (allowSubagents) tool(::subagent.asTool())
            }
        }
        return Triple(executor, model, tools)
    }

    /** System prompt: user override wins; memory + workspace AGENTS.md are added either way. */
    private fun systemPrompt(cfg: ResolvedConfig, tools: Set<String>, instructions: String?): String {
        val custom = cfg.systemPrompt?.ifBlank { null }
        if (custom == null) {
            return AgentPrompt.system(
                modelId = cfg.modelId,
                workspacePath = cfg.workspaceDir.absolutePath,
                tools = tools,
                mode = cfg.mode,
                memory = cfg.memory,
                instructions = instructions,
                skills = cfg.skills,
                goal = cfg.goal,
            )
        }
        return buildString {
            append(custom)
            if (!cfg.memory.isNullOrBlank()) append("\n\n").append(Instructions.memoryBlock(cfg.memory))
            if (!instructions.isNullOrBlank()) append("\n\n").append(Instructions.instructionsBlock(instructions))
            if (!cfg.goal.isNullOrBlank()) append("\n\n# Current goal\n").append(cfg.goal.trim())
            if (cfg.skills.isNotEmpty()) {
                append("\n\n# Available skills\n")
                for (s in cfg.skills) append("- ${s.name}: ${s.description}\n")
            }
        }
    }

    private fun buildUserMessage(prompt: String, uploads: List<Upload>): Message.User {
        val raw = Prompt.build("user-attachments") {
            user {
                text(prompt)
                uploads.forEach { up ->
                    when (up) {
                        is Upload.ImageUrl -> image(
                            AttachmentSource.Image(
                                content = AttachmentContent.URL(up.url),
                                format = up.format,
                                fileName = up.fileName,
                            )
                        )
                        is Upload.ImageBytes -> image(
                            AttachmentSource.Image(
                                content = AttachmentContent.Binary.Bytes(up.bytes),
                                format = up.format,
                                fileName = up.fileName,
                            )
                        )
                        is Upload.DocBytes -> file(
                            AttachmentSource.File(
                                content = AttachmentContent.Binary.Bytes(up.bytes),
                                format = up.format,
                                mimeType = up.mimeType,
                                fileName = up.fileName,
                            )
                        )
                        is Upload.InlineText -> text("\n\n--- 附件：${up.fileName}（内容如下）---\n${up.text}")
                    }
                }
            }
        }
        return raw.messages.filterIsInstance<Message.User>().last()
    }

    /**
     * Full agent loop with file/doc/python/Linux tools. Runs on an IO thread.
     * [uploads] (images, PDF, extracted Word/Excel/text) ride in the user
     * message, so attachments use the same tool loop as plain text.
     * [onSummary] is called after an automatic compaction with the new
     * checkpoint text and the last message id it covers, so the caller can
     * persist it with the session.
     */
    suspend fun runText(
        cfg: ResolvedConfig,
        prompt: String,
        history: List<ChatTurn> = emptyList(),
        uploads: List<Upload> = emptyList(),
        sessionId: String = UUID.randomUUID().toString(),
        onStatus: (String) -> Unit = {},
        onTrace: (TraceEvent) -> Unit = {},
        onAnswerDelta: (String) -> Unit = {},
        onReasoningDelta: (String) -> Unit = {},
        onStreamReset: () -> Unit = {},
        pollSteer: () -> List<String> = { emptyList() },
        onSummary: suspend (summary: String, compactedUpto: Long) -> Unit = { _, _ -> },
    ): String =
        withContext(Dispatchers.IO) {
            val toolNames = toolsFor(cfg.mode)
            val instructions = Instructions.loadWorkspaceInstructions(cfg.workspaceDir)
            var system = systemPrompt(cfg, toolNames, instructions)
            val (executor, model, tools) = build(
                cfg = cfg,
                sessionId = sessionId,
                onRetry = { attempt, delayMs, error ->
                    onStatus("网络重试 $attempt（${delayMs / 1000}s 后）：${(error.message ?: error.javaClass.simpleName).take(64)}")
                },
                allowSubagents = cfg.allowSubagents,
            )

            var replay = history
            var summary = cfg.previousSummary?.takeIf { it.isNotBlank() }

            // ---- OpenCode-style auto compaction: fold old turns into a checkpoint ----
            val attachmentTokens = uploads.sumOf { up ->
                if (up is Upload.InlineText) HistoryWindow.estimateTokens(up.text) + 8 else 800
            }
            val summaryTokens = summary?.let { HistoryWindow.estimateTokens(it) + 8 } ?: 0
            val promptTokens = HistoryWindow.estimateTokens(prompt) + 8 + attachmentTokens + summaryTokens
            val historyTokens = history.sumOf { HistoryWindow.estimateTokens(it.text) + 4 }
            val totalTokens = historyTokens + promptTokens + HistoryWindow.estimateTokens(system)
            if (Compaction.shouldCompact(totalTokens, cfg.contextLength)) {
                val plan = Compaction.plan(history, Compaction.keepRecentTokens(cfg.contextLength))
                if (plan != null) {
                    val (older, recent) = plan
                    onStatus("正在压缩较早的上下文…")
                    try {
                        val folded = summarize(executor, model, summary, older, onStatus)
                        val upto = older.map { it.id }.maxOrNull() ?: 0L
                        summary = folded
                        replay = recent
                        if (upto > 0) onSummary(summary, upto)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        onStatus("压缩失败（${(e.message ?: e.javaClass.simpleName).take(50)}），改为截断较早历史")
                    }
                }
            }

            // Deterministic safety net for whatever is still over the ceiling.
            val fixed = HistoryWindow.estimateTokens(system) + promptTokens + 2000
            val budget = (Compaction.triggerTokens(cfg.contextLength) - fixed).coerceAtLeast(0)
            val fitted = HistoryWindow.fit(replay, if (budget > 0) budget else Int.MAX_VALUE / 4)
            replay = fitted.turns
            if (fitted.dropped > 0 && fitted.digest != null && summary.isNullOrBlank()) {
                system += "\n\n# Earlier conversation (truncated)\nOlder turns were dropped to fit the context window. Digest:\n" + fitted.digest
            }

            val clock = KoogClock.System
            val historyMessages = toKoogHistory(replay)
            val richUser = if (uploads.isEmpty()) null else buildUserMessage(prompt, uploads)
            // OpenCode-style checkpoint: a synthetic user message with
            // <conversation-checkpoint><summary>…</summary></…> placed before
            // the kept verbatim turns (not appended to the system prompt).
            val checkpointMessage: Message? = summary?.takeIf { it.isNotBlank() }?.let {
                Message.User(Compaction.checkpointText(it), RequestMetaInfo.create(clock))
            }
            val messages = mutableListOf<Message>()
            messages += Message.System(system, RequestMetaInfo.create(clock))
            checkpointMessage?.let { messages += it }
            messages += historyMessages
            messages += richUser ?: Message.User(prompt, RequestMetaInfo.create(clock))

            val serializer = KotlinxSerializer()
            val environment = GenericAgentEnvironment(
                agentId = sessionId,
                logger = KotlinLogging.logger("PhoneAgent"),
                toolRegistry = tools,
                serializer = serializer,
            )
            val allDescriptors = tools.tools.map { it.descriptor }
            // DeepSeek official API accepts thinking toggle + reasoning_effort (low/high/max).
            val extraParams: Map<String, kotlinx.serialization.json.JsonElement> = buildMap {
                if (cfg.providerId == "deepseek") {
                    when (cfg.reasoningEffort.lowercase()) {
                        "off", "disabled", "none" -> put(
                            "thinking",
                            kotlinx.serialization.json.buildJsonObject {
                                put("type", kotlinx.serialization.json.JsonPrimitive("disabled"))
                            },
                        )
                        "low", "high", "max" -> put("reasoning_effort", kotlinx.serialization.json.JsonPrimitive(cfg.reasoningEffort.lowercase()))
                        else -> {}
                    }
                }
                // OpenAI-compatible sampling fields carried by an imported preset.
                // top_k/context length stay stored only: many OpenAI-compatible
                // endpoints reject unknown top-level request fields.
                cfg.sampling.topP?.let { put("top_p", kotlinx.serialization.json.JsonPrimitive(it)) }
                cfg.sampling.frequencyPenalty?.let { put("frequency_penalty", kotlinx.serialization.json.JsonPrimitive(it)) }
                cfg.sampling.presencePenalty?.let { put("presence_penalty", kotlinx.serialization.json.JsonPrimitive(it)) }
            }
            val params = if (extraParams.isEmpty()) LLMParams(temperature = cfg.temperature, maxTokens = cfg.sampling.maxTokens)
            else LLMParams(temperature = cfg.temperature, maxTokens = cfg.sampling.maxTokens, additionalProperties = extraParams)

            var finalAnswer = ""
            var step = 0
            var overflowRecoveries = 0
            var mediaRecoveries = 0
            while (step < cfg.maxIterations) {
                // Interleaved steering messages from the composer are appended
                // as user turns and seen by the model on this very next step.
                val steer = pollSteer()
                for (s in steer) if (s.isNotBlank()) {
                    messages += Message.User(s, RequestMetaInfo.create(KoogClock.System))
                }
                val lastStep = step == cfg.maxIterations - 1
                // On the final allowed step tools are withheld so the model must answer (OpenCode lastStep).
                val stepDescriptors = if (lastStep) emptyList() else allDescriptors
                onStatus("思考中…")
                onTrace(TraceEvent.ThinkStart)
                val frames = mutableListOf<StreamFrame>()
                val response: Message.Assistant = try {
                    RetryPolicy.withRetry(onRetry = { attempt, delayMs, error ->
                        onStatus("网络重试 $attempt（${delayMs / 1000}s 后）：${(error.message ?: error.javaClass.simpleName).take(64)}")
                        onStreamReset()
                    }) {
                        frames.clear()
                        onStreamReset()
                        val promptObj = Prompt(messages.toList(), sessionId, params)
                        executor.executeStreaming(promptObj, model, stepDescriptors).requireEndFrame().collect { frame ->
                            frames += frame
                            when (frame) {
                                is StreamFrame.TextDelta -> onAnswerDelta(frame.text)
                                is StreamFrame.ReasoningDelta -> onReasoningDelta(frame.text ?: frame.summary ?: "")
                                else -> {}
                            }
                        }
                        frames.toMessageResponse()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    when (ErrorRecovery.classify(e)) {
                        RecoveryKind.CONTEXT_OVERFLOW -> {
                            if (overflowRecoveries >= 3) throw e
                            overflowRecoveries++
                            onStreamReset()
                            onTrace(TraceEvent.ThinkDone("", "", null, null))
                            val turns = messagesToTurns(messages)
                            val scale = Compaction.SHRINK_STEPS.getOrElse(overflowRecoveries - 1) { 0.35 }
                            val keep = (Compaction.keepRecentTokens(cfg.contextLength) * scale).toInt().coerceAtLeast(128)
                            try {
                                val plan = Compaction.plan(turns, keep) ?: run {
                                    if (turns.size >= 2) {
                                        val cut = (turns.size - 3).coerceAtLeast(0)
                                        if (cut > 0) turns.subList(0, cut).toList() to turns.subList(cut, turns.size).toList() else null
                                    } else null
                                } ?: throw e
                                val (older, recent) = plan
                                val folded = summarize(executor, model, summary, older, onStatus)
                                summary = folded
                                messages.clear()
                                messages += Message.System(system, RequestMetaInfo.create(clock))
                                messages += Message.User(Compaction.checkpointText(folded), RequestMetaInfo.create(clock))
                                for (t in recent) {
                                    messages += if (t.role == "user") Message.User(t.text, RequestMetaInfo.create(clock))
                                    else Message.Assistant(t.text, ResponseMetaInfo.create(clock))
                                }
                                onTrace(TraceEvent.Note("上下文超限：已压缩较早步骤后重试（第 $overflowRecoveries 次）"))
                                continue
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (ce: Exception) {
                                // The summary request itself overflowed: keep only a short tail of plain-text turns.
                                val keepCount = maxOf(2, 6 - overflowRecoveries * 2)
                                val tail = turns.takeLast(keepCount)
                                if (tail.isEmpty()) throw e
                                messages.clear()
                                messages += Message.System(system, RequestMetaInfo.create(clock))
                                for (t in tail) {
                                    messages += if (t.role == "user") Message.User(t.text, RequestMetaInfo.create(clock))
                                    else Message.Assistant(t.text, ResponseMetaInfo.create(clock))
                                }
                                onTrace(TraceEvent.Note("上下文超限：摘要失败，已裁剪较早步骤后重试（第 $overflowRecoveries 次）"))
                                continue
                            }
                        }
                        RecoveryKind.MEDIA_LIMIT -> {
                            if (mediaRecoveries >= 3) throw e
                            mediaRecoveries++
                            onStreamReset()
                            onTrace(TraceEvent.ThinkDone("", "", null, null))
                            var changed = trimOlderMedia(messages, trimLast = mediaRecoveries >= 2)
                            if (!changed) changed = trimOlderMedia(messages, trimLast = true)
                            if (!changed) throw e
                            onTrace(TraceEvent.Note("媒体数量/大小超限：已移除较早的图片/附件后重试（第 $mediaRecoveries 次）"))
                            continue
                        }
                        RecoveryKind.NONE -> throw e
                    }
                }

                val reasoningLines = mutableListOf<String>()
                for (part in response.parts.filterIsInstance<MessagePart.Reasoning>()) {
                    part.content?.forEach { s -> if (s.isNotBlank()) reasoningLines += s.trim() }
                    part.summary?.forEach { s -> if (s.isNotBlank()) reasoningLines += s.trim() }
                }
                val reasoning = reasoningLines.joinToString("\n").take(3000)
                val responseText = textOf(response)
                val meta = response.metaInfo
                onTrace(
                    TraceEvent.ThinkDone(
                        reasoning = reasoning,
                        text = responseText.take(1500),
                        inputTokens = meta.inputTokensCount,
                        outputTokens = meta.outputTokensCount,
                    )
                )

                val calls = response.parts.filterIsInstance<MessagePart.Tool.Call>()
                if (calls.isEmpty() || lastStep) {
                    // A steering message that arrived while the model was streaming the final
                    // answer must still be answered: keep the reply and take another step.
                    if (calls.isEmpty() && !lastStep) {
                        val late = pollSteer().filter { it.isNotBlank() }
                        if (late.isNotEmpty()) {
                            messages += response
                            for (s in late) messages += Message.User(s, RequestMetaInfo.create(KoogClock.System))
                            onStreamReset()
                            step++
                            continue
                        }
                    }
                    finalAnswer = responseText.ifBlank {
                        if (lastStep && calls.isNotEmpty()) "已达到最大步数上限（${cfg.maxIterations}），任务可能尚未完成。"
                        else ""
                    }
                    break
                }
                // Any text streamed alongside tool calls was intermediate commentary;
                // it stays in the think step, clear the answer bubble before tools run.
                onStreamReset()
                messages += response
                val results = coroutineScope {
                    calls.map { call ->
                        async {
                            onStatus("调用工具：${call.tool}")
                            onTrace(TraceEvent.ToolStart(call.id.orEmpty(), call.tool, summarizeArgsRaw(call.args)))
                            val res = environment.executeTool(call)
                            if (res.resultKind is ToolResultKind.Success) {
                                onStatus("完成工具：${call.tool}")
                                onTrace(TraceEvent.ToolDone(call.id.orEmpty(), call.tool, summarizeResultText(res.output)))
                            } else {
                                onStatus("工具失败：${call.tool}")
                                onTrace(TraceEvent.ToolFailed(call.id.orEmpty(), call.tool, summarizeResultText(res.output)))
                            }
                            res
                        }
                    }.awaitAll()
                }
                for (res in results) {
                    messages += Message.User(
                        parts = listOf(res.toMessagePart()),
                        metaInfo = RequestMetaInfo.create(KoogClock.System),
                    )
                }
                step++
            }
            finalAnswer
        }

    /**
     * Runs the same loop as a nested child agent for the `subagent` tool with a
     * fresh context, no automatic subagents and no recursive nesting.
     */
    suspend fun runChild(cfg: ResolvedConfig, task: String, childSessionId: String, onStatus: (String) -> Unit = {}): String =
        runText(
            cfg = cfg.copy(
                previousSummary = null,
                allowSubagents = false,
                maxIterations = minOf(cfg.maxIterations.coerceAtLeast(10), 30),
            ),
            prompt = task,
            history = emptyList(),
            sessionId = childSessionId,
            onStatus = onStatus,
        )

    /** Manual `/compress`: summarize older turns now; returns (summary, compactedUpto) or null when nothing to fold. */
    suspend fun compactNow(
        cfg: ResolvedConfig,
        history: List<ChatTurn>,
        onStatus: (String) -> Unit = {},
    ): Pair<String, Long>? = withContext(Dispatchers.IO) {
        val plan = Compaction.plan(history, Compaction.keepRecentTokens(cfg.contextLength)) ?: run {
            if (history.size < 2) return@withContext null
            val lastUser = history.indexOfLast { it.role == "user" }
            val cut = if (lastUser > 0) lastUser else history.size - 1
            val older = history.subList(0, cut)
            if (older.any { it.role == "assistant" }) older.toList() to history.subList(cut, history.size).toList() else null
        } ?: return@withContext null
        val (older, _) = plan
        if (older.isEmpty()) return@withContext null
        val (executor, model, _) = build(cfg, UUID.randomUUID().toString())
        onStatus("正在压缩较早的上下文…")
        val folded = summarize(executor, model, cfg.previousSummary, older, onStatus)
        val upto = older.map { it.id }.maxOrNull() ?: 0L
        folded to upto
    }

    /** One-shot helper prompt (e.g. translating a thinking step); returns trimmed text or null on failure. */
    suspend fun simpleAsk(cfg: ResolvedConfig, system: String, user: String): String? = withContext(Dispatchers.IO) {
        try {
            val (executor, model, _) = build(cfg, UUID.randomUUID().toString(), allowSubagents = false)
            val p = Prompt.build("helper", params = LLMParams(temperature = 0.2)) {
                system(system)
                user(user)
            }
            textOf(executor.execute(p, model)).ifBlank { null }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Raised when the model still ignores the template after one nudge; folds fall back to truncation. */
    private class SummaryTemplateException(message: String) : Exception(message)

    private suspend fun callSummarizer(executor: PromptExecutor, model: LLModel, request: String): String {
        val prompt = Prompt.build("compaction", params = LLMParams(temperature = 0.2)) {
            system(Compaction.systemPrompt())
            user(request)
        }
        return textOf(executor.execute(prompt, model))
    }

    /**
     * OpenCode `summarize`: ask for the template, NUDGE once when headings are
     * missing, and retry with progressively smaller transcripts (`SHRINK_STEPS`)
     * when the request itself fails. A second template miss fails the fold.
     */
    private suspend fun summarize(
        executor: PromptExecutor,
        model: LLModel,
        previousSummary: String?,
        older: List<ChatTurn>,
        onStatus: (String) -> Unit,
    ): String {
        var last: Exception? = null
        for (scale in doubleArrayOf(1.0) + Compaction.SHRINK_STEPS) {
            try {
                val maxTurnChars = (6000 * scale).toInt().coerceAtLeast(600)
                val body = Compaction.summaryRequest(previousSummary, older, maxTurnChars)
                val first = callSummarizer(executor, model, body)
                if (Compaction.hasTemplateHeadings(first)) return first.trim()
                onStatus("摘要模板不完整，重试一次…")
                val second = callSummarizer(executor, model, body + "\n\n" + Compaction.nudge())
                if (Compaction.hasTemplateHeadings(second)) return second.trim()
                throw SummaryTemplateException("summary missing required template headings")
            } catch (e: CancellationException) {
                throw e
            } catch (e: SummaryTemplateException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IllegalStateException("empty summary")
    }

    /** Approval plumbing; the ViewModel swaps in a dialog-backed implementation. */
    fun setApprover(ask: (tool: String, detail: String) -> agent.tools.ApprovalDecision) {
        Approvals.ask = ask
    }
}
