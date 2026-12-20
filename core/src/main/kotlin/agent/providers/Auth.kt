package agent.providers

/**
 * Auth resolution, mirroring Pi's `envApiKeyAuth` (`packages/ai/src/auth/helpers.ts`):
 * an explicit per-request key wins, otherwise the provider's env vars are
 * tried in order. Pi additionally checks a stored credential (and a stored
 * credential owns the provider: env is only consulted when nothing is stored).
 * This v1 keeps the same precedence minus persistence: explicit > env.
 * A file-backed credential store is the documented next step (see README).
 */
sealed interface AuthStatus {
    /** Ready to call. [source] is "explicit" or the env var name, never the key. */
    data class Configured(val apiKey: String, val source: String) : AuthStatus

    /** No key found; [hint] tells the user what to set. */
    data class Missing(val hint: String) : AuthStatus
}

fun resolveApiKey(
    spec: ProviderSpec,
    explicitKey: String? = null,
    env: (String) -> String? = System::getenv,
): AuthStatus {
    if (!explicitKey.isNullOrEmpty()) {
        return AuthStatus.Configured(explicitKey, "explicit")
    }
    for (name in spec.apiKeyEnvVars) {
        val value = env(name)
        if (!value.isNullOrEmpty()) {
            return AuthStatus.Configured(value, name)
        }
    }
    return AuthStatus.Missing(
        "set one of ${spec.apiKeyEnvVars.joinToString(", ")} or pass --key"
    )
}
