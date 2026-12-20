package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import java.util.concurrent.CopyOnWriteArrayList

/**
 * OpenCode-style todo list for the current session. The model rewrites the
 * whole list with `todowrite` and reads it back with `todoread`.
 * Entries are plain lines like `[ ] task` / `[~] doing` / `[x] done`.
 */
object Todos {
    val items = CopyOnWriteArrayList<String>()

    fun reset() {
        items.clear()
    }
}

@Tool("todowrite")
@LLMDescription(
    "Create and update a todo list for the current session; the user sees it as your working plan. " +
        "Use it proactively when a task has 3 or more distinct steps, or when the user gives several tasks or asks for a todo list; skip it for a single simple task or a purely conversational request. " +
        "Send the full list on every call because it replaces the previous one. Mark items as in progress when you start them and completed as soon as they are actually done. " +
        "Only call it when the list changes. Prefix each entry with `[ ]` pending, `[~]` in progress, `[x]` completed or `[-]` cancelled, for example \"[~] Draft the report outline\"."
)
fun todoWrite(
    @LLMDescription("The complete updated todo list, one task per string, each prefixed with [ ], [~], [x] or [-]") todos: List<String>,
): String {
    Todos.items.clear()
    Todos.items.addAll(todos.map { it.trim() }.filter { it.isNotEmpty() })
    return "Updated todo list (${Todos.items.size} item(s)):\n" + todoRead()
}

@Tool("todoread")
@LLMDescription("Read the current session's todo list.")
fun todoRead(): String =
    if (Todos.items.isEmpty()) "(no todos)"
    else Todos.items.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")
