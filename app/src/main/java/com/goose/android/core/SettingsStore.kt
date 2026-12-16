package com.goose.android.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class LlmProviderConfig(
    val id: String,
    val displayName: String,
    val envKeyName: String,
    val defaultModel: String,
    val defaultBaseUrl: String = ""
)

@Serializable
data class McpExtensionConfig(
    val id: String,
    val name: String,
    val type: String, // "builtin", "stdio", "streamable_http", "sse"
    val commandOrUrl: String,
    val enabled: Boolean = true
)

class SettingsStore(context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "goose_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        context.getSharedPreferences("goose_prefs_fallback", Context.MODE_PRIVATE)
    }

    var selectedProviderId: String
        get() = prefs.getString("provider_id", "openai") ?: "openai"
        set(value) = prefs.edit().putString("provider_id", value).apply()

    var selectedModel: String
        get() = prefs.getString("model_name", "gpt-4o") ?: "gpt-4o"
        set(value) = prefs.edit().putString("model_name", value).apply()

    var customBaseUrl: String
        get() = prefs.getString("custom_base_url", "") ?: ""
        set(value) = prefs.edit().putString("custom_base_url", value).apply()

    var daemonPort: Int
        get() = prefs.getInt("daemon_port", 38765)
        set(value) = prefs.edit().putInt("daemon_port", value).apply()

    var workingDirectory: String
        get() = prefs.getString("working_dir", "/storage/emulated/0/Documents") ?: "/storage/emulated/0/Documents"
        set(value) = prefs.edit().putString("working_dir", value).apply()

    fun getApiKey(providerId: String): String =
        prefs.getString("api_key_$providerId", "") ?: ""

    fun setApiKey(providerId: String, key: String) {
        prefs.edit().putString("api_key_$providerId", key.trim()).apply()
    }

    fun getMcpExtensions(): List<McpExtensionConfig> {
        val raw = prefs.getString("mcp_extensions", null) ?: return DEFAULT_EXTENSIONS
        return try {
            json.decodeFromString(raw)
        } catch (_: Exception) {
            DEFAULT_EXTENSIONS
        }
    }

    fun saveMcpExtensions(list: List<McpExtensionConfig>) {
        prefs.edit().putString("mcp_extensions", json.encodeToString(list)).apply()
    }

    companion object {
        val PROVIDERS = listOf(
            LlmProviderConfig("openai", "OpenAI", "OPENAI_API_KEY", "gpt-4o"),
            LlmProviderConfig("anthropic", "Anthropic (Claude)", "ANTHROPIC_API_KEY", "claude-sonnet-4-20250514"),
            LlmProviderConfig("google", "Google Gemini", "GOOGLE_API_KEY", "gemini-2.5-pro"),
            LlmProviderConfig("openrouter", "OpenRouter", "OPENROUTER_API_KEY", "anthropic/claude-sonnet-4", "https://openrouter.ai/api/v1"),
            LlmProviderConfig("deepseek", "DeepSeek", "DEEPSEEK_API_KEY", "deepseek-chat", "https://api.deepseek.com/v1"),
            LlmProviderConfig("groq", "Groq", "GROQ_API_KEY", "llama-3.3-70b-versatile"),
            LlmProviderConfig("ollama", "Ollama / Custom OpenAI", "OPENAI_API_KEY", "qwen2.5-coder:7b", "http://127.0.0.1:11434/v1")
        )

        val DEFAULT_EXTENSIONS = listOf(
            McpExtensionConfig("developer", "Developer (Shell & Files)", "builtin", "developer", true),
            McpExtensionConfig("adb", "Android ADB Bridge", "builtin", "adb", true)
        )
    }
}
