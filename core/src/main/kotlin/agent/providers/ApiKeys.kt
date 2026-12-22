package agent.providers

/**
 * API key hygiene + user-facing error descriptions.
 *
 * Keys copied from provider consoles frequently bring surrounding quotes,
 * line wraps, spaces/newlines or a "Bearer " prefix. HTTP clients reject
 * header values with control characters, and raw provider exceptions may echo
 * the key back into the UI. Everything here is pure Kotlin so it is unit-tested.
 */
object ApiKeys {
    private const val MAX_KEY_LENGTH = 4096
    private val BEARER_TOKEN = Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-]{6,}""")
    private val RAW_TOKEN = Regex("""(?:oc_sk_|sk-ant-|sk-|ghp_|gho_|AIza|xox[a-z]-)[A-Za-z0-9_\-]{6,}""")
    private val KEY_VALUE = Regex("""(?i)((?:api[_-]?key|token|password)\s*[=:]\s*)[^\s,;"']+""")

    /**
     * Keep only the key itself: drop all whitespace (including embedded
     * newlines/tabs from wrapped pastes), surrounding quotes/backticks, and a
     * mistakenly included "Bearer " prefix.
     */
    fun normalize(raw: String): String {
        var s = raw.filterNot { it.isWhitespace() }
        s = s.trim('"', '\'', '`')
        if (s.startsWith("Bearer", ignoreCase = true)) {
            s = s.substring(6).trim('"', '\'', '`')
        }
        return s.take(MAX_KEY_LENGTH)
    }

    /** Human hint when [raw] was altered by [normalize], otherwise null. */
    fun cleanupNotice(raw: String): String? =
        if (raw.isNotBlank() && normalize(raw) != raw) "已自动清理 Key 中的空格/换行/Bearer 前缀"
        else null

    /** Validation hint for a normalized key, or null when it looks plausible. */
    fun formatHint(normalizedKey: String): String? = when {
        normalizedKey.isBlank() -> "请先填写 API Key"
        normalizedKey.length > MAX_KEY_LENGTH -> "API Key 过长，请确认是否粘贴了多余内容"
        normalizedKey.any { it.code !in 33..126 } ->
            "API Key 含有中文、全角符号或控制字符，请只粘贴 Provider 控制台给出的 Key 本身"
        else -> null
    }

    /** Remove key-like tokens so exceptions can be shown in the UI safely. */
    fun redact(text: String): String {
        var s = BEARER_TOKEN.replace(text) { m -> m.groupValues[1] + "***" }
        s = RAW_TOKEN.replace(s) { "***" }
        s = KEY_VALUE.replace(s) { m -> m.groupValues[1] + "***" }
        return s
    }

    /**
     * Map provider/transport failures to actionable Chinese hints. Returns
     * null when the error is not recognized (callers then show redacted raw text).
     */
    fun explain(error: Throwable): String? {
        val raw = error.message ?: error.javaClass.simpleName
        val lower = raw.lowercase()
        return when {
            lower.contains("header value") && (lower.contains("0x0a") || lower.contains("0x0d") || lower.contains("unexpected char") || lower.contains("illegal")) ->
                "API Key 格式不正确（含换行/空格等控制字符）。请重新粘贴 Key 本身，不要带 Bearer 或换行。"
            lower.contains("401") || lower.contains("unauthorized") || lower.contains("invalid api key") ||
                lower.contains("incorrect api key") || lower.contains("invalid_api_key") || lower.contains("authentication") ->
                "API Key 无效或已过期（401）：请检查是否复制完整，以及是否属于当前选择的 Provider。"
            lower.contains("403") || lower.contains("forbidden") || lower.contains("permission denied") ||
                lower.contains("insufficient") || lower.contains("access denied") ->
                "API Key 无权访问（403）：请检查 Key 的权限范围或账号额度。"
            lower.contains("429") || lower.contains("too many requests") || lower.contains("rate limit") ||
                lower.contains("quota") || lower.contains("insufficient_quota") ->
                "请求过于频繁或额度不足（429）：请稍后再试，或到 Provider 控制台检查余额/配额。"
            lower.contains("http 400") || lower.contains("bad request") || lower.contains("invalid_request_error") ||
                lower.contains("invalid params") || lower.contains("invalid parameter") ->
                "请求参数被 Provider 拒绝（400）：常见原因是模型 id 不属于当前 Provider，或 API Key 与 Provider 平台不匹配。请检查模型选择和 Key。"
            (lower.contains("model") && (lower.contains("not exist") || lower.contains("not found") ||
                lower.contains("does not exist") || lower.contains("unsupported") || lower.contains("unknown") ||
                lower.contains("no such") || lower.contains("invalid"))) ||
                lower.contains("model_not_found") ->
                "模型 id 不存在或当前 Provider 不支持：请重新选择模型，或确认模型 id 拼写正确。"
            lower.contains("refresh failed: http 404") || lower.contains("http 404") ->
                "接口地址不存在（404）：请检查 Provider 地址或模型列表接口。"
            lower.contains("timeout") || lower.contains("timed out") || lower.contains("unknownhost") ||
                lower.contains("failed to connect") || lower.contains("connection refused") ||
                lower.contains("network is unreachable") || lower.contains("ssl") || lower.contains("handshake") ||
                lower.contains("connectexception") || lower.contains("unable to resolve host") ->
                "网络连接失败：请检查网络、代理或 Provider 地址后重试。"
            raw.startsWith("请先") || raw.startsWith("API Key") || raw.startsWith("未选择模型") -> redact(raw)
            else -> null
        }
    }

    /** Error text for model/test-connection requests (always has context). */
    fun friendlyError(provider: String, error: Throwable): String {
        explain(error)?.let { return it }
        val raw = redact(error.message ?: error.javaClass.simpleName)
        return "请求失败（$provider）：${raw.take(300)}"
    }

    /** Error text for chat/automation turns: keep tool errors intact, map auth/network errors. */
    fun chatError(error: Throwable): String {
        explain(error)?.let { return it }
        return redact(error.message ?: error.javaClass.simpleName).take(2000)
    }
}
