package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool

/**
 * Hook installed by the Android UI: shows a question card with optional
 * choices and blocks the tool's IO thread until the user answers (or cancels).
 */
object Questions {
    var ask: (question: String, options: List<String>) -> String = { _, _ ->
        "(no UI available to answer the question; proceed with your best judgment or explain what is needed)"
    }
}

@Tool("question")
@LLMDescription("Ask the user a question and wait for their answer. Use this when you genuinely need a decision, missing information, or confirmation before continuing. Provide concise options when the answer is likely one of a few choices; the user can also type a free-form answer.")
fun askQuestion(
    @LLMDescription("The question to ask the user") question: String,
    @LLMDescription("Optional suggested answers (2-5 short choices)") options: List<String> = emptyList(),
): String {
    require(question.isNotBlank()) { "question must not be empty" }
    val answer = Questions.ask(question.trim(), options.map { it.trim() }.filter { it.isNotEmpty() }.take(5))
    return if (answer.isBlank()) "(user did not answer the question)" else answer
}

/** Hook installed by the Android app for the `subagent` tool: runs an isolated child agent task. */
object Subagents {
    var run: ((description: String, task: String) -> String)? = null
    /** When true, scheduled/background runs should not spawn nested subagents. */
    var depth: Int = 0
}

@Tool("subagent")
@LLMDescription("Delegate a self-contained task to a child agent with its own fresh context and the same workspace/tools. Give a short description and a complete, specific task; the child returns its final result. Use it for parallelizable research, big file investigations or draft work without polluting the main conversation.")
fun subagent(
    @LLMDescription("Short task label shown in the UI (e.g. 'Analyze logs')") description: String,
    @LLMDescription("Complete instructions and context for the child agent; it cannot see this conversation") task: String,
): String {
    require(description.isNotBlank()) { "description must not be empty" }
    require(task.isNotBlank()) { "task must not be empty" }
    val runner = Subagents.run
        ?: return "Subagents are not available in this environment; do the task yourself."
    if (Subagents.depth >= 1) return "Nested subagents are disabled; do the task yourself."
    return try {
        runner(description.trim().take(120), task.trim())
    } catch (e: Exception) {
        "Subagent failed: ${e.message ?: e.javaClass.simpleName}"
    }
}
