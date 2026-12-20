package agent.android.ui

/** Masks API keys / tokens / passwords in chat bubbles until the user taps the eye. */
object SecretMask {
    private val RULES: List<Pair<Regex, Int>> = listOf(
        // standalone provider keys: oc_sk_..., sk-..., sk-ant-..., ghp_..., AIza..., xoxb-...
        Regex("""(?<![A-Za-z0-9])((?:oc_sk_|sk-ant-|sk-proj-|sk-|ghp_|gho_|github_pat_|AIza|xox[baprs]-)[A-Za-z0-9_\-]{8,})""") to 1,
        // Authorization: Bearer <token>
        Regex("""(?i)(Bearer\s+)([A-Za-z0-9_\-.=]{10,})""") to 2,
        // key/value style secrets
        Regex("""(?i)((?:api[_-]?key|access[_-]?token|token|secret|password|passwd|authorization|密码|密钥)\s*[:=：]\s*["']?)([A-Za-z0-9_\-.=+/]{8,})""") to 2,
    )

    fun mask(text: String): String {
        var out = text
        for ((re, group) in RULES) {
            out = re.replace(out) { m ->
                val secret = m.groupValues.getOrNull(group).orEmpty()
                if (secret.length <= 8) m.value
                else m.value.replace(secret, secret.take(8) + "…")
            }
        }
        return out
    }

    fun hasSecret(text: String): Boolean = mask(text) != text
}
