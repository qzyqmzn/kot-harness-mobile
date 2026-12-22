package agent.android.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import agent.providers.ApiKeys

/**
 * Plain prefs for non-secrets; EncryptedSharedPreferences for API keys
 * (dsh-Go rule: never log, persist, or display a full key).
 */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    init {
        // Earlier builds defaulted maxIterations to 50; move that old default
        // to the new 100-step default once (explicit non-50 values are kept).
        if (!prefs.getBoolean("maxIterationsMigrated100", false)) {
            val old = prefs.getString("maxIterations", null)?.trim()
            val next = if (old.isNullOrEmpty() || old == "50") "100" else old
            prefs.edit()
                .putString("maxIterations", next)
                .putBoolean("maxIterationsMigrated100", true)
                .apply()
        }
    }

    private val secrets: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "secrets",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    var providerId: String
        get() = prefs.getString("providerId", "deepseek").orEmpty().trim()
        set(v) = prefs.edit().putString("providerId", v.trim()).apply()

    var modelId: String
        get() = prefs.getString("modelId", "deepseek-flash").orEmpty().trim()
        set(v) = prefs.edit().putString("modelId", v.trim()).apply()

    var contextLength: Long
        get() = prefs.getLong("contextLength", 131072)
        set(v) = prefs.edit().putLong("contextLength", v).apply()

    var systemPrompt: String
        get() = prefs.getString("systemPrompt", "").orEmpty()
        set(v) = prefs.edit().putString("systemPrompt", v).apply()

    var temperature: String
        get() = prefs.getString("temperature", "").orEmpty()
        set(v) = prefs.edit().putString("temperature", v).apply()

    /** Reasoning effort selector: auto / off / low / high / max (used by DeepSeek official API). */
    var reasoningEffort: String
        get() = prefs.getString("reasoningEffort", "high").orEmpty().ifBlank { "high" }
        set(v) = prefs.edit().putString("reasoningEffort", v).apply()

    var maxIterations: String
        get() = prefs.getString("maxIterations", "100").orEmpty()
        set(v) = prefs.edit().putString("maxIterations", v).apply()

    /** Permission preset for new chats: "ask" (default), "auto" (skip approval cards) or "readonly" (Plan). */
    var defaultPermMode: String
        get() = prefs.getString("defaultPermMode", "ask").orEmpty().ifBlank { "ask" }
        set(v) = prefs.edit().putString("defaultPermMode", v).apply()

    /** Accent palette: "indigo" (default), "blue", "green", "orange". */
    var themeColor: String
        get() = prefs.getString("themeColor", "indigo").orEmpty().ifBlank { "indigo" }
        set(v) = prefs.edit().putString("themeColor", v).apply()

    /** Global font scale (1.0 default; 0.9 / 1.0 / 1.15 / 1.3). */
    var fontScale: Float
        get() = prefs.getFloat("fontScale", 1f).coerceIn(0.8f, 1.5f)
        set(v) = prefs.edit().putFloat("fontScale", v.coerceIn(0.8f, 1.5f)).apply()

    /** API keys copied from consoles often carry spaces/newlines, quotes or a Bearer prefix. */
    fun getApiKey(providerId: String): String? =
        secrets.getString("key_${providerId.trim()}", null)?.let { ApiKeys.normalize(it) }?.takeIf { it.isNotEmpty() }

    fun setApiKey(providerId: String, key: String) {
        val id = "key_${providerId.trim()}"
        val clean = ApiKeys.normalize(key)
        if (clean.isEmpty()) secrets.edit().remove(id).apply()
        else secrets.edit().putString(id, clean).apply()
    }

    fun hasApiKey(providerId: String): Boolean = !getApiKey(providerId).isNullOrBlank()
}
