package com.example.aichatapp.data.settings

import android.content.Context
import com.example.aichatapp.BuildConfig
import com.example.aichatapp.data.ai.AiProvider

data class AppSettings(
    val primaryProvider: AiProvider = AiProvider.GROQ,
    val groqApiKey: String = "",
    val geminiApiKey: String = "",
    val groqModel: String = AiProvider.GROQ.defaultModel,
    val geminiModel: String = AiProvider.GEMINI.defaultModel,
    val enableFallback: Boolean = true
) {
    fun keyFor(provider: AiProvider): String = when (provider) {
        AiProvider.GROQ -> groqApiKey.trim()
        AiProvider.GEMINI -> geminiApiKey.trim()
    }

    fun isConfigured(provider: AiProvider): Boolean = keyFor(provider).isNotBlank()

    fun modelFor(provider: AiProvider): String = when (provider) {
        AiProvider.GROQ -> groqModel.trim().ifBlank { AiProvider.GROQ.defaultModel }
        AiProvider.GEMINI -> geminiModel.trim().ifBlank { AiProvider.GEMINI.defaultModel }
    }

    fun fallbackProvider(): AiProvider = when (primaryProvider) {
        AiProvider.GROQ -> AiProvider.GEMINI
        AiProvider.GEMINI -> AiProvider.GROQ
    }

    fun hasAnyApiKey(): Boolean {
        return isConfigured(AiProvider.GROQ) || isConfigured(AiProvider.GEMINI)
    }
}

/**
 * Stores non-secret chat preferences locally in private SharedPreferences.
 * API keys are never displayed or stored in preferences; they are loaded solely from BuildConfig
 * (generated from gitignored local.properties at build time).
 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        // Remove any previously saved in-app encrypted keys so keys live strictly in build files.
        if (prefs.contains(LEGACY_KEY_GROQ_API_KEY) || prefs.contains(LEGACY_KEY_GEMINI_API_KEY)) {
            prefs.edit()
                .remove(LEGACY_KEY_GROQ_API_KEY)
                .remove(LEGACY_KEY_GEMINI_API_KEY)
                .apply()
        }
    }

    fun load(): AppSettings {
        val providerName = prefs.getString(KEY_PRIMARY_PROVIDER, null)
        val provider = AiProvider.entries.firstOrNull { it.name == providerName }
            ?: AiProvider.GROQ

        val groqModel = prefs.getString(KEY_GROQ_MODEL, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: AiProvider.GROQ.defaultModel
        val geminiModel = prefs.getString(KEY_GEMINI_MODEL, null)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: AiProvider.GEMINI.defaultModel

        return AppSettings(
            primaryProvider = provider,
            groqApiKey = BuildConfig.GROQ_API_KEY.trim(),
            geminiApiKey = BuildConfig.GEMINI_API_KEY.trim(),
            groqModel = groqModel,
            geminiModel = geminiModel,
            enableFallback = prefs.getBoolean(KEY_ENABLE_FALLBACK, true)
        )
    }

    fun save(
        primaryProvider: AiProvider,
        groqModel: String,
        geminiModel: String,
        enableFallback: Boolean
    ): AppSettings {
        val cleanGroqModel = groqModel.trim().ifBlank { AiProvider.GROQ.defaultModel }
        val cleanGeminiModel = geminiModel.trim().ifBlank { AiProvider.GEMINI.defaultModel }

        prefs.edit()
            .putString(KEY_PRIMARY_PROVIDER, primaryProvider.name)
            .putBoolean(KEY_ENABLE_FALLBACK, enableFallback)
            .putString(KEY_GROQ_MODEL, cleanGroqModel)
            .putString(KEY_GEMINI_MODEL, cleanGeminiModel)
            .apply()

        return load()
    }

    companion object {
        private const val PREFS_NAME = "app_settings"
        private const val KEY_PRIMARY_PROVIDER = "primary_provider"
        private const val KEY_GROQ_MODEL = "groq_model"
        private const val KEY_GEMINI_MODEL = "gemini_model"
        private const val KEY_ENABLE_FALLBACK = "enable_fallback"
        private const val LEGACY_KEY_GROQ_API_KEY = "groq_api_key_enc"
        private const val LEGACY_KEY_GEMINI_API_KEY = "gemini_api_key_enc"
    }
}
