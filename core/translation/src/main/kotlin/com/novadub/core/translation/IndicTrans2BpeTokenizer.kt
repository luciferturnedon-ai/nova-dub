package com.novadub.core.translation

import java.io.File
import java.text.Normalizer

/**
 * Result of encoding a preprocessed IndicTrans2 source sequence, including its attention mask.
 */
data class EncodedSequence(
    val inputIds: LongArray,
    val attentionMask: LongArray
)

/**
 * Pure-Kotlin HuggingFace BPE tokenizer matching `hari31416/indictrans2-en-indic-dist-200M-ONNX-int8`
 * (`tokenizer_src.json` + `dict.TGT.json` + `tokenizer_meta.json` + `generation_config.json`).
 *
 * Key design choices verified directly against the upstream bundle:
 * - Source tokenization uses `tokenizer_src.json` (`33,888` vocab, `53,746` BPE merges, `38` added
 *   tokens including `eng_Latn=4` and `tel_Telu=21`), which produces identical token IDs to
 *   `model.SRC` SentencePiece + `dict.SRC.json` without requiring native C++ SentencePiece.
 * - Target detokenization reads `dict.TGT.json` (`3.4 MB`, `122,672` entries) directly into a flat
 *   indexed array rather than parsing the `23.9 MB` target merge table (`tokenizer_tgt.json`),
 *   keeping Android RAM footprint dramatically lower.
 * - Post-processor appends `eos_token_id` (`2`), clamps OOV IDs `>= src_dict_size` (`32,322`) to
 *   `unk_id` (`3`), and enforces `max_source_positions = 256`.
 */
class IndicTrans2BpeTokenizer private constructor(
    private val addedTokens: Map<String, Int>,
    private val srcVocab: Map<String, Int>,
    private val srcMergeRanks: Map<String, Int>,
    private val tgtIdToToken: Array<String>,
    val srcDictSize: Int,
    val tgtDictSize: Int,
    val bosTokenId: Int,
    val padTokenId: Int,
    val eosTokenId: Int,
    val decoderStartTokenId: Int,
    val unkTokenId: Int,
    val maxSourcePositions: Int = DEFAULT_MAX_SOURCE_POSITIONS,
    val maxTargetPositions: Int = DEFAULT_MAX_TARGET_POSITIONS
) : IndicTrans2Tokenizer {

    override val isReady: Boolean = srcVocab.isNotEmpty() && tgtIdToToken.isNotEmpty()
    override val engineName: String = "IndicTrans2 Pure-Kotlin BPE (tokenizer_src.json + dict.TGT.json)"

    private val bpeCache = object : LinkedHashMap<String, List<String>>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?): Boolean = size > 4_096
    }

    // Matches added language tags (e.g. `eng_Latn`, `tel_Telu`) and special tokens cleanly.
    private val addedTokenList: List<String> = addedTokens.keys.sortedByDescending { it.length }
    private val specialPattern: Regex? = if (addedTokenList.isNotEmpty()) {
        Regex(addedTokenList.joinToString("|") { Regex.escape(it) })
    } else null

    private val multiSpaceRegex = Regex(" {2,}")

    override fun encode(formattedSourceText: String): LongArray =
        encodeWithMask(formattedSourceText).inputIds

    /**
     * Encodes a preprocessed, language-tag-prefixed string (`eng_Latn tel_Telu <moses-tokenized>`)
     * into `input_ids` and `attention_mask` (`int64`), appending `</s>` (`eosTokenId`).
     */
    fun encodeWithMask(
        formattedSourceText: String,
        padToLength: Int? = null
    ): EncodedSequence {
        val raw = formattedSourceText
        if (raw.isBlank()) {
            val ids = if (padToLength != null && padToLength > 1) {
                LongArray(padToLength) { if (it == 0) eosTokenId.toLong() else padTokenId.toLong() }
            } else {
                longArrayOf(eosTokenId.toLong())
            }
            val mask = LongArray(ids.size) { if (it == 0) 1L else 0L }
            return EncodedSequence(ids, mask)
        }

        val idList = ArrayList<Long>(64)
        // Split around added_tokens (exact match, honoring rstrip on language tags just like HF).
        val segments = splitPreservingAddedTokens(raw)
        for ((text, isAdded) in segments) {
            if (isAdded) {
                val id = addedTokens[text] ?: unkTokenId
                idList.add(clampSrcId(id).toLong())
            } else {
                val normalized = normalizeSegment(text)
                if (normalized.isEmpty()) continue
                val pieces = metaspaceSplit(normalized)
                for (piece in pieces) {
                    val bpeTokens = applyBpe(piece)
                    var lastWasUnk = false
                    for (tok in bpeTokens) {
                        val rawId = srcVocab[tok]
                        if (rawId == null || rawId >= srcDictSize) {
                            // fuse_unk = true in tokenizer_src.json
                            if (!lastWasUnk) {
                                idList.add(unkTokenId.toLong())
                                lastWasUnk = true
                            }
                        } else {
                            idList.add(rawId.toLong())
                            lastWasUnk = false
                        }
                    }
                }
            }
        }

        // Enforce max_source_positions (reserve 1 slot for trailing </s> EOS token)
        val maxBody = (maxSourcePositions - 1).coerceAtLeast(1)
        val truncated = if (idList.size > maxBody) idList.subList(0, maxBody) else idList
        val finalLen = truncated.size + 1

        val targetLen = if (padToLength != null && padToLength > finalLen) padToLength else finalLen
        val inputIds = LongArray(targetLen) { padTokenId.toLong() }
        val attentionMask = LongArray(targetLen) { 0L }

        for (i in truncated.indices) {
            inputIds[i] = truncated[i]
            attentionMask[i] = 1L
        }
        inputIds[truncated.size] = eosTokenId.toLong()
        attentionMask[truncated.size] = 1L

        return EncodedSequence(inputIds, attentionMask)
    }

    override fun decode(tokenIds: LongArray): String {
        if (tokenIds.isEmpty()) return ""
        val sb = StringBuilder(tokenIds.size * 6)
        for (rawId in tokenIds) {
            val id = rawId.toInt()
            if (id == bosTokenId || id == padTokenId || id == eosTokenId) continue
            val piece = if (id in 0 until minOf(tgtDictSize, tgtIdToToken.size)) {
                tgtIdToToken[id]
            } else {
                tgtIdToToken.getOrNull(unkTokenId).orEmpty().ifEmpty { "<unk>" }
            }
            sb.append(piece)
        }
        return sb.toString().replace(METASPACE, ' ').trim()
    }

    private fun clampSrcId(id: Int): Int = if (id in 0 until srcDictSize) id else unkTokenId

    /**
     * Splits text around HuggingFace `added_tokens`. Honors `rstrip=true` used by the language
     * tags (`eng_Latn`, `tel_Telu`, etc.) so trailing single space after each tag is consumed
     * rather than turned into an extra `▁` token.
     */
    private fun splitPreservingAddedTokens(input: String): List<Pair<String, Boolean>> {
        val pattern = specialPattern ?: return listOf(input to false)
        val out = ArrayList<Pair<String, Boolean>>(8)
        var cursor = 0
        for (match in pattern.findAll(input)) {
            val start = match.range.first
            val end = match.range.last + 1
            val token = match.value
            val isLangTag = token.length == 8 && token[3] == '_'
            if (isLangTag) {
                val leftOk = start == 0 || !input[start - 1].isLetterOrDigit()
                val rightOk = end == input.length || !input[end].isLetterOrDigit()
                if (!leftOk || !rightOk) continue
            }
            if (start > cursor) {
                val prefix = input.substring(cursor, start)
                if (prefix.isNotEmpty()) out.add(prefix to false)
            }
            out.add(token to true)
            cursor = end
            // HF added_tokens for language tags set rstrip=true, consuming trailing whitespace
            if (isLangTag) {
                while (cursor < input.length && input[cursor] == ' ') {
                    cursor++
                }
            }
        }
        if (cursor < input.length) {
            out.add(input.substring(cursor) to false)
        }
        return out
    }

    private fun normalizeSegment(text: String): String {
        val nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val strippedRight = nfkc.trimEnd()
        if (strippedRight.isEmpty()) return ""
        return multiSpaceRegex.replace(strippedRight, METASPACE.toString())
    }

    /**
     * Equivalent to HF `Metaspace(replacement='▁', prepend_scheme='always', split=True)`.
     */
    private fun metaspaceSplit(normalized: String): List<String> {
        val replaced = normalized.replace(' ', METASPACE)
        val withPrefix = if (replaced.startsWith(METASPACE)) replaced else "$METASPACE$replaced"
        val out = ArrayList<String>(16)
        var start = 0
        for (i in 1 until withPrefix.length) {
            if (withPrefix[i] == METASPACE) {
                out.add(withPrefix.substring(start, i))
                start = i
            }
        }
        if (start < withPrefix.length) {
            out.add(withPrefix.substring(start))
        }
        return out
    }

    /**
     * Standard ranked BPE merge loop matching `tokenizers` crate behavior (`dropout=null`,
     * `ignore_merges=false`). Results are LRU-cached for fast multi-segment movie dubbing.
     */
    private fun applyBpe(word: String): List<String> {
        if (word.isEmpty()) return emptyList()
        synchronized(bpeCache) {
            bpeCache[word]?.let { return it }
        }

        // Fast path: single-codepoint token
        if (word.length == 1) {
            val single = listOf(word)
            synchronized(bpeCache) { bpeCache[word] = single }
            return single
        }

        val symbols = ArrayList<String>(word.length)
        var i = 0
        while (i < word.length) {
            val cp = word.codePointAt(i)
            val len = Character.charCount(cp)
            symbols.add(word.substring(i, i + len))
            i += len
        }

        while (symbols.size > 1) {
            var bestRank = Int.MAX_VALUE
            var bestIdx = -1
            for (j in 0 until symbols.size - 1) {
                val rank = srcMergeRanks["${symbols[j]}${MiniJson.PAIR_SEP}${symbols[j + 1]}"]
                if (rank != null && rank < bestRank) {
                    bestRank = rank
                    bestIdx = j
                }
            }
            if (bestIdx == -1) break
            val left = symbols[bestIdx]
            val right = symbols[bestIdx + 1]
            val merged = left + right
            var k = 0
            val next = ArrayList<String>(symbols.size - 1)
            while (k < symbols.size) {
                if (k < symbols.size - 1 && symbols[k] == left && symbols[k + 1] == right) {
                    next.add(merged)
                    k += 2
                } else {
                    next.add(symbols[k])
                    k += 1
                }
            }
            symbols.clear()
            symbols.addAll(next)
        }

        val result = symbols.toList()
        synchronized(bpeCache) { bpeCache[word] = result }
        return result
    }

    companion object {
        const val METASPACE: Char = '\u2581' // '▁'
        const val DEFAULT_MAX_SOURCE_POSITIONS = 256
        const val DEFAULT_MAX_TARGET_POSITIONS = 256

        fun loadFromDirectory(modelDir: File): IndicTrans2BpeTokenizer {
            val srcTokFile = File(modelDir, "tokenizer_src.json")
            val tgtDictFile = File(modelDir, "dict.TGT.json")
            val metaFile = File(modelDir, "tokenizer_meta.json")
            val genCfgFile = File(modelDir, "generation_config.json")
            val cfgFile = File(modelDir, "config.json")

            require(srcTokFile.exists()) { "Missing tokenizer_src.json in ${modelDir.absolutePath}" }
            require(tgtDictFile.exists()) { "Missing dict.TGT.json in ${modelDir.absolutePath}" }

            val parsedSrc = MiniJson.parseSourceBpeTokenizer(srcTokFile)
            val meta = if (metaFile.exists()) MiniJson.parseFlatObject(metaFile) else emptyMap()
            val genCfg = if (genCfgFile.exists()) MiniJson.parseFlatObject(genCfgFile) else emptyMap()
            val cfg = if (cfgFile.exists()) MiniJson.parseFlatObject(cfgFile) else emptyMap()

            val srcDictSize = (meta["src_dict_size"] as? Long)?.toInt()
                ?: (cfg["encoder_vocab_size"] as? Long)?.toInt()
                ?: 32_322
            val tgtDictSize = (meta["tgt_dict_size"] as? Long)?.toInt()
                ?: (cfg["decoder_vocab_size"] as? Long)?.toInt()
                ?: 122_672
            val unkId = (meta["unk_id"] as? Long)?.toInt()
                ?: parsedSrc.vocab[parsedSrc.unkToken]
                ?: 3
            val bosId = (genCfg["bos_token_id"] as? Long)?.toInt()
                ?: (cfg["bos_token_id"] as? Long)?.toInt()
                ?: 0
            val padId = (genCfg["pad_token_id"] as? Long)?.toInt()
                ?: (cfg["pad_token_id"] as? Long)?.toInt()
                ?: 1
            val eosId = (genCfg["eos_token_id"] as? Long)?.toInt()
                ?: (cfg["eos_token_id"] as? Long)?.toInt()
                ?: 2
            val decStartId = (genCfg["decoder_start_token_id"] as? Long)?.toInt()
                ?: (cfg["decoder_start_token_id"] as? Long)?.toInt()
                ?: 2
            val maxSrc = (cfg["max_source_positions"] as? Long)?.toInt() ?: DEFAULT_MAX_SOURCE_POSITIONS
            val maxTgt = (cfg["max_target_positions"] as? Long)?.toInt() ?: DEFAULT_MAX_TARGET_POSITIONS

            val tgtIdToToken = MiniJson.parseIdToTokenArray(tgtDictFile, expectedSizeHint = tgtDictSize)

            return IndicTrans2BpeTokenizer(
                addedTokens = parsedSrc.addedTokens,
                srcVocab = parsedSrc.vocab,
                srcMergeRanks = parsedSrc.mergeRanks,
                tgtIdToToken = tgtIdToToken,
                srcDictSize = srcDictSize,
                tgtDictSize = tgtDictSize,
                bosTokenId = bosId,
                padTokenId = padId,
                eosTokenId = eosId,
                decoderStartTokenId = decStartId,
                unkTokenId = unkId,
                maxSourcePositions = maxSrc,
                maxTargetPositions = maxTgt
            )
        }
    }
}
