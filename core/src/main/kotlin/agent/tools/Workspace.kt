package agent.tools

import java.nio.file.Path

/**
 * All file access stays under one root: `..`/absolute escapes fail closed.
 */
class Workspace(root: Path) {
    val root: Path = root.normalize().toAbsolutePath()

    fun resolve(userPath: String): Path {
        val target = this.root.resolve(userPath).normalize()
        require(target.startsWith(this.root)) { "outside workspace: $userPath" }
        return target
    }
}

/** What the user chose on an approval card (OpenCode-style permission outcomes). */
enum class ApprovalDecision {
    /** Allow this single call. */
    ALLOW_ONCE,

    /** Allow and remember the rule so the same tool never asks again. */
    ALLOW_ALWAYS,

    /** Reject this call. */
    DENY,
}

/**
 * Permission gate modeled on OpenCode's permission rules: read-only tools are
 * "allow", mutating tools are "ask", and a small dangerous-command deny list is
 * always "deny". Ask fails closed (DENY). Remembered rules ("always allow")
 * live in [remembered] (SQLite on Android), so a tool the user trusts skips
 * the card on later runs.
 */
object Approvals {
    /** Asked when the layered policy result is ASK. Default: fail closed. */
    var ask: (tool: String, detail: String) -> ApprovalDecision = { _, _ -> ApprovalDecision.DENY }

    /** Saved "always allow" rules (fallback layer: only consulted when the layered result is ASK). */
    var savedRules: () -> List<PermRule> = { emptyList() }

    /** Session/agent permission preset layer (e.g. auto → allow all, plan → read-only). */
    var sessionRules: () -> List<PermRule> = { emptyList() }

    /** Persists a rule when the user taps "始终允许". */
    var rememberRule: (PermRule) -> Unit = {}

    val ALLOW_TOOLS: Set<String> = PermissionPolicy.READ_ONLY_ACTIONS

    private val DANGEROUS_SHELL = listOf(
        Regex("""(^|\s)rm\s+-[a-zA-Z]*r[a-zA-Z]*f?\s+/(\s|$)"""),
        Regex("""(^|\s)mkfs(\.[a-z0-9]+)?\b"""),
        Regex("""(^|\s)(reboot|shutdown|poweroff|halt)\b"""),
        Regex("""(^|\s)dd\s+.*of=/dev/"""),
    )

    /** Managed deny layer: dangerous shell commands can never be approved or saved. */
    fun isDenied(tool: String, detail: String): Boolean =
        (tool == "bash" || tool == "linux_bash" || tool == "job_start" || tool == "run_python") &&
            DANGEROUS_SHELL.any { it.containsMatchIn(detail) }

    /** Layered evaluation: defaults → agent/session preset → managed deny → saved fallback. */
    fun evaluate(tool: String, resources: List<String>): PermEffect {
        val base = PermissionPolicy.evaluateAll(PermissionPolicy.override(PermissionPolicy.defaultRules(), sessionRules()), tool, resources)
        return PermissionPolicy.fallback(base, savedRules(), tool, resources)
    }

    fun check(tool: String, detail: String, resources: List<String> = listOf(detail)) {
        if (isDenied(tool, detail)) {
            throw IllegalStateException("$tool blocked: dangerous command ($detail)")
        }
        when (evaluate(tool, resources)) {
            PermEffect.ALLOW -> return
            PermEffect.DENY -> throw IllegalStateException("$tool blocked: denied by permission rule ($detail)")
            PermEffect.ASK -> when (ask(tool, detail)) {
                ApprovalDecision.ALLOW_ALWAYS -> {
                    rememberRule(PermRule(tool, "*", PermEffect.ALLOW))
                    return
                }
                ApprovalDecision.ALLOW_ONCE -> return
                ApprovalDecision.DENY -> throw IllegalStateException("$tool blocked: not approved ($detail)")
            }
        }
    }
}
