package com.novadub.core.multiengine

import android.content.Context
import com.novadub.core.model.AsrEngineId
import com.novadub.core.model.ProviderConfig
import com.novadub.core.model.TranslationProviderId
import com.novadub.core.model.TranslationRoutingMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists Multi-Engine preferences (ASR engine, translation routing mode defaulting to
 * [TranslationRoutingMode.OFFLINE_ONLY], provider endpoints/models/regions/consent).
 * API keys are NEVER written here — they live strictly inside [SecureProviderKeyStore].
 */
class ProviderConfigRepository(
    context: Context,
    val keyStore: SecureProviderKeyStore = SecureProviderKeyStore(context)
) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _selectedAsrEngine = MutableStateFlow(loadAsrEngine())
    val selectedAsrEngine: StateFlow<AsrEngineId> = _selectedAsrEngine.asStateFlow()

    private val _routingMode = MutableStateFlow(loadRoutingMode())
    val routingMode: StateFlow<TranslationRoutingMode> = _routingMode.asStateFlow()

    private val _manualProvider = MutableStateFlow(loadManualProvider())
    val manualProvider: StateFlow<TranslationProviderId> = _manualProvider.asStateFlow()

    private val _providerConfigs = MutableStateFlow(loadAllConfigs())
    val providerConfigs: StateFlow<Map<TranslationProviderId, ProviderConfig>> = _providerConfigs.asStateFlow()

    fun setSelectedAsrEngine(engineId: AsrEngineId) {
        if (engineId == AsrEngineId.SHERPA_ONNX) return // Contract only — disabled until ABI collision resolved
        prefs.edit().putString(KEY_ASR_ENGINE, engineId.name).apply()
        _selectedAsrEngine.value = engineId
    }

    fun setRoutingMode(mode: TranslationRoutingMode) {
        prefs.edit().putString(KEY_ROUTING_MODE, mode.name).apply()
        _routingMode.value = mode
    }

    fun setManualProvider(providerId: TranslationProviderId) {
        prefs.edit().putString(KEY_MANUAL_PROVIDER, providerId.name).apply()
        _manualProvider.value = providerId
    }

    fun saveProviderConfig(config: ProviderConfig, newApiKey: String? = null) {
        if (newApiKey != null) {
            keyStore.saveApiKey(config.providerId, newApiKey)
        }
        val p = "prov_${config.providerId.name}_"
        prefs.edit()
            .putBoolean("${p}enabled", config.enabled)
            .putString("${p}endpoint", config.endpoint.trim())
            .putString("${p}model", config.modelName.trim())
            .putString("${p}region", config.region.trim())
            .putBoolean("${p}local", config.allowLocalSelfHosted)
            .putBoolean("${p}consent", config.consentGranted)
            .apply()
        _providerConfigs.value = loadAllConfigs()
    }

    fun clearApiKey(providerId: TranslationProviderId) {
        keyStore.clearApiKey(providerId)
        _providerConfigs.value = loadAllConfigs()
    }

    private fun loadAsrEngine(): AsrEngineId =
        prefs.getString(KEY_ASR_ENGINE, null)?.let { name ->
            runCatching { AsrEngineId.valueOf(name) }.getOrNull()
        }?.takeIf { it != AsrEngineId.SHERPA_ONNX } ?: AsrEngineId.WHISPER_CPP

    private fun loadRoutingMode(): TranslationRoutingMode =
        prefs.getString(KEY_ROUTING_MODE, null)?.let { name ->
            runCatching { TranslationRoutingMode.valueOf(name) }.getOrNull()
        } ?: TranslationRoutingMode.OFFLINE_ONLY

    private fun loadManualProvider(): TranslationProviderId =
        prefs.getString(KEY_MANUAL_PROVIDER, null)?.let { name ->
            runCatching { TranslationProviderId.valueOf(name) }.getOrNull()
        } ?: TranslationProviderId.INDICTRANS2_OFFLINE

    private fun loadAllConfigs(): Map<TranslationProviderId, ProviderConfig> =
        TranslationProviderId.entries.associateWith { id ->
            val p = "prov_${id.name}_"
            ProviderConfig(
                providerId = id,
                enabled = prefs.getBoolean("${p}enabled", id.isOffline),
                endpoint = prefs.getString("${p}endpoint", id.defaultEndpoint).orEmpty().ifBlank { id.defaultEndpoint },
                modelName = prefs.getString("${p}model", id.defaultModelName).orEmpty().ifBlank { id.defaultModelName },
                region = prefs.getString("${p}region", "").orEmpty(),
                hasApiKeyStored = keyStore.hasApiKey(id),
                allowLocalSelfHosted = prefs.getBoolean("${p}local", false),
                consentGranted = prefs.getBoolean("${p}consent", false)
            )
        }

    companion object {
        private const val PREFS_NAME = "novadub_multi_engine_prefs"
        private const val KEY_ASR_ENGINE = "selected_asr_engine"
        private const val KEY_ROUTING_MODE = "translation_routing_mode"
        private const val KEY_MANUAL_PROVIDER = "manual_translation_provider"
    }
}
