package com.novadub.core.translation

import com.novadub.core.model.LocalizationStyle

/**
 * Memory-bounded LRU translation cache preventing redundant ONNX inference for repeated dialogue
 * lines, retries, and unchanged glossary/style/context combinations.
 */
class LocalizationCache(private val maxEntries: Int = DEFAULT_MAX_ENTRIES) {

    data class Key(
        val sourceText: String,
        val sourceLang: String,
        val targetLang: String,
        val style: LocalizationStyle,
        val glossaryFingerprint: Int,
        val contextSignature: String
    )

    private val map = object : LinkedHashMap<Key, String>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, String>?): Boolean =
            size > maxEntries.coerceAtLeast(16)
    }

    @Synchronized
    fun get(key: Key): String? = map[key]

    @Synchronized
    fun put(key: Key, translatedText: String) {
        if (translatedText.isNotBlank()) {
            map[key] = translatedText
        }
    }

    @Synchronized
    fun clear() {
        map.clear()
    }

    @Synchronized
    fun size(): Int = map.size

    companion object {
        const val DEFAULT_MAX_ENTRIES = 512
    }
}
