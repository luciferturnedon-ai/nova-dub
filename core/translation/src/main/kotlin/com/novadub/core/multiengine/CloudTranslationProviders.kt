package com.novadub.core.multiengine

import com.novadub.core.ai.multiengine.ProviderTranslationRequest
import com.novadub.core.ai.multiengine.ProviderTranslationResponse
import com.novadub.core.ai.multiengine.TranslationProvider
import com.novadub.core.model.ProviderConfig
import com.novadub.core.model.ProviderHealthResult
import com.novadub.core.model.StudioErrorCode
import com.novadub.core.model.StudioResult
import com.novadub.core.model.TranslationProviderId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared contextual prompt builder reusing Phase 3C ContextEngine fields
 * (preceding/following dialogue, speaker, character memory, scene, glossary, style).
 */
object ContextualPromptBuilder {
    fun buildSystemPrompt(req: ProviderTranslationRequest): String = buildString {
        appendLine("You are NOVA DUB's cinematic movie localization translator.")
        appendLine("Translate ONLY the target line from ${req.sourceLanguageCode} to ${req.targetLanguageCode}.")
        appendLine("Style: ${req.style.displayName} — ${req.style.guidance}.")
        if (req.targetLanguageCode.startsWith("te")) {
            appendLine("Use natural contemporary conversational Telugu suitable for movie dubbing.")
            appendLine("Preserve idioms, sarcasm, humour, emotional intent, and character voice. Avoid overly literary or word-for-word translation.")
        }
        appendLine("Never invent new dialogue, never alter story facts, and return ONLY the translated line with no quotes, labels, or explanations.")
    }

    fun buildUserPrompt(req: ProviderTranslationRequest): String = buildString {
        if (req.sceneContext.isNotBlank()) appendLine("Scene context: ${req.sceneContext}")
        if (req.speakerLabel.isNotBlank()) appendLine("Speaker: ${req.speakerLabel}")
        if (req.characterNotes.isNotBlank()) appendLine("Character memory: ${req.characterNotes}")
        if (req.glossaryPairs.isNotEmpty()) {
            appendLine("Approved glossary (must preserve exact terms):")
            req.glossaryPairs.forEach { (src, dst) -> appendLine("- $src => $dst") }
        }
        if (req.precedingDialogue.isNotEmpty()) {
            appendLine("Preceding lines (context only, do not translate):")
            req.precedingDialogue.forEach { appendLine("  < $it") }
        }
        if (req.followingDialogue.isNotEmpty()) {
            appendLine("Following lines (context only, do not translate):")
            req.followingDialogue.forEach { appendLine("  > $it") }
        }
        appendLine("TARGET LINE TO TRANSLATE:")
        append(req.sourceText.trim())
    }
}

/**
 * Optional BYO-API-key (or self-hosted local OpenAI-compatible URL) provider supporting:
 * - Qwen (DashScope OpenAI-compatible API)
 * - DeepSeek (Official API)
 * - GLM (Z.ai / Zhipu AI Official API)
 *
 * Uses Android's built-in `HttpURLConnection` (zero extra dependencies, zero scraping).
 * Never hardcodes credentials and requires explicit per-provider user consent.
 */
class OpenAiCompatibleLlmProvider(
    override val providerId: TranslationProviderId,
    private val apiKeyProvider: (TranslationProviderId) -> String?
) : TranslationProvider {

    override val supportsOffline: Boolean = false
    override val supportsLanguagePairs: Boolean = true
    private val activeConnection = AtomicReference<HttpURLConnection?>(null)

    override fun isConfigured(config: ProviderConfig): Boolean = config.isConfiguredForUse

    override suspend fun healthCheck(config: ProviderConfig): ProviderHealthResult = withContext(Dispatchers.IO) {
        if (!config.consentGranted) {
            return@withContext ProviderHealthResult(
                providerId, false, 0L, "Explicit user consent has not been granted for ${providerId.displayName}."
            )
        }
        val key = apiKeyProvider(providerId)
        if (!config.allowLocalSelfHosted && key.isNullOrBlank()) {
            return@withContext ProviderHealthResult(
                providerId, false, 0L, "No BYO API key stored in Android Keystore."
            )
        }
        if (config.endpoint.isBlank()) {
            return@withContext ProviderHealthResult(providerId, false, 0L, "Endpoint URL is blank.")
        }
        val started = System.currentTimeMillis()
        val testReq = ProviderTranslationRequest(
            sourceText = "Hello.",
            sourceLanguageCode = "en",
            targetLanguageCode = "te",
            config = config
        )
        when (val res = translate(testReq)) {
            is StudioResult.Success -> ProviderHealthResult(
                providerId, true, (System.currentTimeMillis() - started).coerceAtLeast(1L),
                "Connected (${res.data.modelUsed}) · sample response received."
            )
            is StudioResult.Error -> ProviderHealthResult(
                providerId, false, (System.currentTimeMillis() - started).coerceAtLeast(1L),
                res.message
            )
        }
    }

    override suspend fun translate(request: ProviderTranslationRequest): StudioResult<ProviderTranslationResponse> =
        withContext(Dispatchers.IO) {
            val cfg = request.config
            if (!cfg.consentGranted) {
                return@withContext StudioResult.Error(
                    "Cloud provider disabled: explicit user consent required.",
                    StudioErrorCode.CONSENT_REQUIRED
                )
            }
            val apiKey = apiKeyProvider(providerId)
            if (!cfg.allowLocalSelfHosted && apiKey.isNullOrBlank()) {
                return@withContext StudioResult.Error(
                    "Missing API key for ${providerId.displayName}. Configure it in Multi-Engine Settings.",
                    StudioErrorCode.PERMISSION_DENIED
                )
            }
            val endpoint = cfg.endpoint.trim().ifBlank { providerId.defaultEndpoint }
            val model = cfg.modelName.trim().ifBlank { providerId.defaultModelName }

            val body = JSONObject().apply {
                put("model", model)
                put("temperature", 0.2)
                put(
                    "messages",
                    JSONArray().apply {
                        put(JSONObject().put("role", "system").put("content", ContextualPromptBuilder.buildSystemPrompt(request)))
                        put(JSONObject().put("role", "user").put("content", ContextualPromptBuilder.buildUserPrompt(request)))
                    }
                )
            }.toString()

            val started = System.currentTimeMillis()
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 45_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    if (!apiKey.isNullOrBlank()) {
                        setRequestProperty("Authorization", "Bearer $apiKey")
                    }
                }
                activeConnection.set(conn)
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val raw = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
                if (code !in 200..299) {
                    return@withContext StudioResult.Error(
                        "${providerId.displayName} returned HTTP $code: ${raw.take(200)}",
                        StudioErrorCode.UNKNOWN
                    )
                }
                val parsed = JSONObject(raw)
                val text = parsed
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim()
                if (text.isEmpty()) {
                    return@withContext StudioResult.Error("${providerId.displayName} returned an empty translation.")
                }
                StudioResult.Success(
                    ProviderTranslationResponse(
                        providerId = providerId,
                        translatedText = text,
                        latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                        modelUsed = model
                    )
                )
            } catch (ex: Exception) {
                StudioResult.Error(ex.message ?: "${providerId.displayName} request failed.", StudioErrorCode.UNKNOWN, ex)
            } finally {
                activeConnection.compareAndSet(conn, null)
                runCatching { conn?.disconnect() }
            }
        }

    override fun cancel() {
        runCatching { activeConnection.getAndSet(null)?.disconnect() }
    }

    override fun releaseResources() {
        cancel()
    }
}

/**
 * Optional official Google Cloud Translation REST adapter (BYO API key).
 */
class GoogleTranslateApiProvider(
    private val apiKeyProvider: (TranslationProviderId) -> String?
) : TranslationProvider {

    override val providerId: TranslationProviderId = TranslationProviderId.GOOGLE_TRANSLATE_V3
    override val supportsOffline: Boolean = false
    override val supportsLanguagePairs: Boolean = true
    private val activeConnection = AtomicReference<HttpURLConnection?>(null)

    override fun isConfigured(config: ProviderConfig): Boolean = config.isConfiguredForUse

    override suspend fun healthCheck(config: ProviderConfig): ProviderHealthResult = withContext(Dispatchers.IO) {
        if (!config.consentGranted || apiKeyProvider(providerId).isNullOrBlank()) {
            return@withContext ProviderHealthResult(providerId, false, 0L, "Requires user consent and BYO Google Cloud API key.")
        }
        val started = System.currentTimeMillis()
        when (val res = translate(ProviderTranslationRequest("Hello", "en", "te", config = config))) {
            is StudioResult.Success -> ProviderHealthResult(providerId, true, (System.currentTimeMillis() - started).coerceAtLeast(1L), "Connected.")
            is StudioResult.Error -> ProviderHealthResult(providerId, false, (System.currentTimeMillis() - started).coerceAtLeast(1L), res.message)
        }
    }

    override suspend fun translate(request: ProviderTranslationRequest): StudioResult<ProviderTranslationResponse> =
        withContext(Dispatchers.IO) {
            if (!request.config.consentGranted) {
                return@withContext StudioResult.Error("Consent required for Google Cloud Translation.", StudioErrorCode.CONSENT_REQUIRED)
            }
            val apiKey = apiKeyProvider(providerId)
                ?: return@withContext StudioResult.Error("Missing Google Cloud Translation API key.", StudioErrorCode.PERMISSION_DENIED)
            val base = request.config.endpoint.trim().ifBlank { providerId.defaultEndpoint }
            val urlStr = if (base.contains("?")) "$base&key=$apiKey" else "$base?key=$apiKey"
            val body = JSONObject().apply {
                put("q", request.sourceText)
                put("source", request.sourceLanguageCode.substringBefore('-').take(2))
                put("target", request.targetLanguageCode.substringBefore('-').take(2))
                put("format", "text")
            }.toString()

            val started = System.currentTimeMillis()
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }
                activeConnection.set(conn)
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val raw = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
                if (code !in 200..299) {
                    return@withContext StudioResult.Error("Google Translation HTTP $code: ${raw.take(200)}")
                }
                val text = JSONObject(raw)
                    .getJSONObject("data")
                    .getJSONArray("translations")
                    .getJSONObject(0)
                    .getString("translatedText")
                StudioResult.Success(
                    ProviderTranslationResponse(
                        providerId, text, (System.currentTimeMillis() - started).coerceAtLeast(1L), "nmt"
                    )
                )
            } catch (ex: Exception) {
                StudioResult.Error(ex.message ?: "Google Translation failed.", StudioErrorCode.UNKNOWN, ex)
            } finally {
                activeConnection.compareAndSet(conn, null)
                runCatching { conn?.disconnect() }
            }
        }

    override fun cancel() {
        runCatching { activeConnection.getAndSet(null)?.disconnect() }
    }

    override fun releaseResources() = cancel()
}

/**
 * Optional official Microsoft Translator Text API v3 adapter (BYO key + region).
 */
class MicrosoftTranslatorApiProvider(
    private val apiKeyProvider: (TranslationProviderId) -> String?
) : TranslationProvider {

    override val providerId: TranslationProviderId = TranslationProviderId.MICROSOFT_TRANSLATOR
    override val supportsOffline: Boolean = false
    override val supportsLanguagePairs: Boolean = true
    private val activeConnection = AtomicReference<HttpURLConnection?>(null)

    override fun isConfigured(config: ProviderConfig): Boolean =
        config.isConfiguredForUse && config.region.isNotBlank()

    override suspend fun healthCheck(config: ProviderConfig): ProviderHealthResult = withContext(Dispatchers.IO) {
        if (!config.consentGranted || apiKeyProvider(providerId).isNullOrBlank() || config.region.isBlank()) {
            return@withContext ProviderHealthResult(providerId, false, 0L, "Requires user consent, BYO Azure key, and region.")
        }
        val started = System.currentTimeMillis()
        when (val res = translate(ProviderTranslationRequest("Hello", "en", "te", config = config))) {
            is StudioResult.Success -> ProviderHealthResult(providerId, true, (System.currentTimeMillis() - started).coerceAtLeast(1L), "Connected.")
            is StudioResult.Error -> ProviderHealthResult(providerId, false, (System.currentTimeMillis() - started).coerceAtLeast(1L), res.message)
        }
    }

    override suspend fun translate(request: ProviderTranslationRequest): StudioResult<ProviderTranslationResponse> =
        withContext(Dispatchers.IO) {
            if (!request.config.consentGranted) {
                return@withContext StudioResult.Error("Consent required for Microsoft Translator.", StudioErrorCode.CONSENT_REQUIRED)
            }
            val apiKey = apiKeyProvider(providerId)
                ?: return@withContext StudioResult.Error("Missing Microsoft Translator API key.", StudioErrorCode.PERMISSION_DENIED)
            val region = request.config.region.trim()
            if (region.isEmpty()) {
                return@withContext StudioResult.Error("Azure region (e.g. eastus / centralindia) is required.", StudioErrorCode.VALIDATION_ERROR)
            }
            val from = request.sourceLanguageCode.substringBefore('-').take(2)
            val to = request.targetLanguageCode.substringBefore('-').take(2)
            val base = request.config.endpoint.trim().ifBlank { providerId.defaultEndpoint }
            val urlStr = "$base&from=$from&to=$to"
            val body = JSONArray().put(JSONObject().put("Text", request.sourceText)).toString()

            val started = System.currentTimeMillis()
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("Ocp-Apim-Subscription-Key", apiKey)
                    setRequestProperty("Ocp-Apim-Subscription-Region", region)
                }
                activeConnection.set(conn)
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val raw = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
                if (code !in 200..299) {
                    return@withContext StudioResult.Error("Microsoft Translator HTTP $code: ${raw.take(200)}")
                }
                val text = JSONArray(raw)
                    .getJSONObject(0)
                    .getJSONArray("translations")
                    .getJSONObject(0)
                    .getString("text")
                StudioResult.Success(
                    ProviderTranslationResponse(
                        providerId, text, (System.currentTimeMillis() - started).coerceAtLeast(1L), "translator-v3"
                    )
                )
            } catch (ex: Exception) {
                StudioResult.Error(ex.message ?: "Microsoft Translator failed.", StudioErrorCode.UNKNOWN, ex)
            } finally {
                activeConnection.compareAndSet(conn, null)
                runCatching { conn?.disconnect() }
            }
        }

    override fun cancel() {
        runCatching { activeConnection.getAndSet(null)?.disconnect() }
    }

    override fun releaseResources() = cancel()
}

private fun readStream(stream: java.io.InputStream?): String {
    if (stream == null) return ""
    return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
}
