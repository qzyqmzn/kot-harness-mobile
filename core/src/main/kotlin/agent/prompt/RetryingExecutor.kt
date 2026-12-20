package agent.prompt

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.executor.model.ResolvedModel
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.LLMChoice
import ai.koog.prompt.message.Message
import ai.koog.prompt.streaming.StreamFrame
import kotlinx.coroutines.flow.Flow

/**
 * Decorates a [PromptExecutor] with [RetryPolicy] for transient failures, so
 * one dropped mobile connection does not end a long agent turn. Mirrors
 * OpenCode's session retry (`session/runner/retry.ts` + `model-retry.ts`).
 */
class RetryingExecutor(
    private val delegate: PromptExecutor,
    private val delaysMs: LongArray = RetryPolicy.DELAYS_MS,
    private val onRetry: (attempt: Int, delayMs: Long, error: Throwable) -> Unit = { _, _, _ -> },
) : PromptExecutor() {

    override suspend fun execute(
        prompt: Prompt,
        model: ResolvedModel,
        tools: List<ToolDescriptor>,
    ): Message.Assistant = RetryPolicy.withRetry(delaysMs, onRetry) {
        delegate.execute(prompt, model, tools)
    }

    override suspend fun execute(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Message.Assistant = RetryPolicy.withRetry(delaysMs, onRetry) {
        delegate.execute(prompt, model, tools)
    }

    override suspend fun executeMultipleChoices(
        prompt: Prompt,
        model: ResolvedModel,
        tools: List<ToolDescriptor>,
    ): LLMChoice = delegate.executeMultipleChoices(prompt, model, tools)

    override fun executeStreaming(
        prompt: Prompt,
        model: LLModel,
        tools: List<ToolDescriptor>,
    ): Flow<StreamFrame> = delegate.executeStreaming(prompt, model, tools)

    override fun executeStreaming(
        prompt: Prompt,
        model: ResolvedModel,
        tools: List<ToolDescriptor>,
    ): Flow<StreamFrame> = delegate.executeStreaming(prompt, model, tools)

    override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
        delegate.moderate(prompt, model)

    override suspend fun moderate(prompt: Prompt, model: ResolvedModel): ModerationResult =
        delegate.moderate(prompt, model)

    override suspend fun models(): List<LLModel> = delegate.models()

    override fun close() {
        delegate.close()
    }
}
