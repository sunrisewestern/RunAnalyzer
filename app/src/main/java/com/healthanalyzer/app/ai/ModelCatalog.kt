package com.healthanalyzer.app.ai

import android.content.Context

/** Where a provider's model list came from. */
enum class ModelListSource { LIVE, CACHED, BUILT_IN }

/**
 * Model lists for saved providers: the last list fetched from each provider is kept so the
 * pickers still have something to offer offline, without a key, or when listing fails; with no
 * saved list, a small built-in one (the provider's own model, task overrides, the preset default).
 *
 * Kept in its own "model_cache" preferences, outside backups: it is re-fetchable, and provider
 * ids change when a backup is restored on another phone.
 */
object ModelCatalog {
    private const val PREFS = "model_cache"

    /** A list saved from an earlier successful fetch. */
    data class Cached(val models: List<String>, val fetchedAtMs: Long)

    private fun key(providerId: Long, field: String) = "provider.$providerId.$field"

    /** What a cached list was fetched from; a list for another URL or protocol is stale. */
    internal fun origin(provider: AiProviderEntity) = "${provider.protocol.name} ${provider.baseUrl.trim().trimEnd('/')}"

    fun cached(context: Context, provider: AiProviderEntity): Cached? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(key(provider.id, "origin"), null) != origin(provider)) return null
        val models = decode(prefs.getString(key(provider.id, "models"), null))
        if (models.isEmpty()) return null
        return Cached(models, prefs.getLong(key(provider.id, "fetchedAt"), 0L))
    }

    fun save(context: Context, provider: AiProviderEntity, models: List<String>, nowMs: Long = System.currentTimeMillis()) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key(provider.id, "origin"), origin(provider))
            .putString(key(provider.id, "models"), encode(models))
            .putLong(key(provider.id, "fetchedAt"), nowMs)
            .apply()
    }

    internal fun encode(models: List<String>): String = models.joinToString("\n") { it.trim() }

    internal fun decode(stored: String?): List<String> =
        stored.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()

    /** The ready-made preset this provider was set up from, matched by protocol and base URL. */
    fun presetFor(provider: AiProviderEntity): ProviderPreset? {
        val url = provider.baseUrl.trim().trimEnd('/')
        return PROVIDER_PRESETS.firstOrNull { it.protocol == provider.protocol && it.baseUrl.trimEnd('/') == url }
    }

    /**
     * True when listing would only fail for want of a key: none is saved and the provider is
     * known to need one. Custom OpenAI-compatible servers are tried anyway (many run keyless).
     */
    fun missingKey(provider: AiProviderEntity): Boolean {
        if (provider.encryptedKey.isNotBlank()) return false
        return presetFor(provider)?.needsKey ?: (provider.protocol == Protocol.ANTHROPIC || provider.protocol == Protocol.GEMINI)
    }

    /** Fallback list with no saved one: the provider's model, [overrides] for it, the preset's default. */
    fun builtIn(provider: AiProviderEntity, overrides: List<String> = emptyList()): List<String> =
        (listOf(provider.model) + overrides + listOfNotNull(presetFor(provider)?.defaultModel))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
}
