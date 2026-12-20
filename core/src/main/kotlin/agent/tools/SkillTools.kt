package agent.tools

import agent.prompt.Skills
import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool

@Tool("skill")
@LLMDescription("Load a workspace skill (SKILL.md instructions) by name, or list all available skills when name is empty. Skills are reusable task guides stored in the workspace; follow the loaded instructions for the rest of the task.")
fun loadSkill(
    @LLMDescription("Skill name to load (empty to list available skills)") name: String = "",
): String {
    val dir = FileToolsWorkspace.workspace.root.toFile()
    val all = Skills.discover(dir)
    if (name.isBlank()) {
        if (all.isEmpty()) return "No skills found. Add skills/<name>/SKILL.md in the workspace to create one."
        return all.joinToString("\n") { "- ${it.name}: ${it.description} (${it.path})" }
    }
    val skill = Skills.find(dir, name)
        ?: return "Skill '$name' not found. Available: " + all.joinToString(", ") { it.name }.ifBlank { "(none)" }
    return buildString {
        appendLine("# Skill: ${skill.name}")
        if (skill.description.isNotBlank()) appendLine(skill.description)
        appendLine("(from ${skill.path})")
        appendLine()
        append(skill.body)
    }
}
