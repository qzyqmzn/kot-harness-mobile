package agent.tools

import java.util.Locale

/** Permission outcome for one rule (OpenCode `permission/policy.ts`: allow / ask / deny). */
enum class PermEffect(val label: String) {
    ALLOW("allow"),
    ASK("ask"),
    DENY("deny");

    companion object {
        fun from(raw: String): PermEffect = when (raw.trim().lowercase(Locale.ROOT)) {
            "allow" -> ALLOW
            "deny" -> DENY
            else -> ASK
        }
    }
}

/**
 * One OpenCode-style permission rule: [action] and [resource] are wildcard
 * patterns (`*` any run, `?` one char). Later matching rules win inside a
 * ruleset; layers are concatenated default -> agent -> session -> managed
 * (see [Approvals]); saved "always allow" rules only apply as a fallback when
 * the layered result is ASK.
 */
data class PermRule(val action: String, val resource: String, val effect: PermEffect)

object PermissionPolicy {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Regex>()

    fun wildcardMatch(pattern: String, value: String, caseInsensitive: Boolean = false): Boolean {
        val key = (if (caseInsensitive) "i:" else "s:") + pattern
        val regex = cache.getOrPut(key) {
            val sb = StringBuilder("^")
            var i = 0
            while (i < pattern.length) {
                when {
                    pattern.startsWith("**/", i) -> { sb.append("(?:.*/)?"); i += 3 }
                    pattern[i] == '*' -> { sb.append(".*"); i++ }
                    pattern[i] == '?' -> { sb.append('.'); i++ }
                    else -> { sb.append(Regex.escape(pattern[i].toString())); i++ }
                }
            }
            sb.append('$')
            Regex(sb.toString(), if (caseInsensitive) setOf(RegexOption.IGNORE_CASE) else emptySet())
        }
        return regex.matches(value)
    }

    /** Last matching rule wins (OpenCode `findLast`). */
    fun evaluate(rules: List<PermRule>, action: String, resource: String): PermEffect? =
        rules.lastOrNull {
            wildcardMatch(it.action, action) && wildcardMatch(normalize(it.resource), normalize(resource))
        }?.effect

    private fun normalize(resource: String): String = resource.replace('\\', '/')

    /** Evaluate several resources for one action; deny > ask > allow; null when no rule matched any. */
    fun evaluateAll(rules: List<PermRule>, action: String, resources: List<String>): PermEffect? {
        if (resources.isEmpty()) return evaluate(rules, action, "")
        val effects = resources.map { evaluate(rules, action, it) }
        if (effects.all { it == null }) return null
        val resolved = effects.map { it ?: PermEffect.ASK }
        return when {
            resolved.any { it == PermEffect.DENY } -> PermEffect.DENY
            resolved.any { it == PermEffect.ASK } -> PermEffect.ASK
            else -> PermEffect.ALLOW
        }
    }

    fun override(base: List<PermRule>, next: List<PermRule>): List<PermRule> = base + next

    /**
     * Saved rules are a fallback: if the layered base result is ALLOW or DENY it
     * stands; only ASK / no-match consults saved rules (OpenCode `fallback`).
     */
    fun fallback(base: PermEffect?, saved: List<PermRule>, action: String, resources: List<String>): PermEffect {
        if (base == PermEffect.ALLOW || base == PermEffect.DENY) return base
        val savedEffect = evaluateAll(saved, action, resources)
        return if (savedEffect == null || savedEffect == PermEffect.ASK) (base ?: PermEffect.ASK) else savedEffect
    }

    val READ_ONLY_ACTIONS: Set<String> = setOf(
        "read", "list_directory", "glob", "grep", "todoread", "todowrite", "webfetch", "websearch",
        "read_docx", "read_xlsx", "read_pdf", "skill", "question",
    )

    /** Default layer: read-only tools allow, everything else ask, sensitive env files ask even to read. */
    fun defaultRules(): List<PermRule> = buildList {
        add(PermRule("*", "*", PermEffect.ASK))
        for (a in READ_ONLY_ACTIONS) add(PermRule(a, "*", PermEffect.ALLOW))
        // Sensitive env files still ask even for read (later layer beats the read allow rule).
        add(PermRule("read", "*.env", PermEffect.ASK))
        add(PermRule("read", "*.env.*", PermEffect.ASK))
        add(PermRule("read", "**/.env", PermEffect.ASK))
        add(PermRule("read", "**/.env.*", PermEffect.ASK))
    }

    /** Agent/session permission preset layer: ask = no override; auto = allow everything; plan = deny mutation. */
    fun modeRules(mode: String): List<PermRule> = when (mode.trim().lowercase(Locale.ROOT)) {
        "auto", "full" -> listOf(PermRule("*", "*", PermEffect.ALLOW))
        "plan", "readonly", "read-only", "read_only" -> buildList {
            add(PermRule("*", "*", PermEffect.DENY))
            for (a in READ_ONLY_ACTIONS) add(PermRule(a, "*", PermEffect.ALLOW))
        }
        else -> emptyList()
    }
}
