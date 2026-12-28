package com.novadub.core.translation

import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.Reader

/**
 * Lightweight, zero-dependency, pure-Kotlin JSON streaming parser tailored for IndicTrans2
 * tokenizer and vocabulary files (`tokenizer_src.json`, `dict.TGT.json`, `tokenizer_meta.json`,
 * `generation_config.json`).
 *
 * Works identically on Android runtime and JVM unit tests (unlike `org.json`, which is stubbed
 * in plain Android JVM tests).
 */
internal object MiniJson {

    /**
     * Parses a flat JSON object of `{ "token": integer }` directly into an indexed string array
     * so `dict.TGT.json` (122,672 entries) never holds a giant intermediate HashMap in memory.
     */
    fun parseIdToTokenArray(file: File, expectedSizeHint: Int = 122_672): Array<String> {
        var tokens = Array(expectedSizeHint.coerceAtLeast(16)) { "" }
        var maxId = -1
        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 64 * 1024).use { r ->
            val p = StreamingParser(r)
            p.expect('{')
            p.skipWs()
            if (p.peek() == '}') {
                p.next()
                return emptyArray()
            }
            while (true) {
                val token = p.readString()
                p.expect(':')
                val id = p.readInt()
                if (id >= 0) {
                    if (id >= tokens.size) {
                        val nextSize = maxOf(id + 1, tokens.size + tokens.size / 2)
                        tokens = tokens.copyOf(nextSize).let { arr ->
                            Array(nextSize) { idx -> arr[idx] ?: "" }
                        }
                    }
                    tokens[id] = token
                    if (id > maxId) maxId = id
                }
                p.skipWs()
                val sep = p.next()
                if (sep == '}') break
                if (sep != ',') throw IllegalStateException("Expected ',' or '}' in ${file.name}, got '$sep'")
            }
        }
        return if (maxId + 1 < tokens.size) tokens.copyOf(maxId + 1).let { arr ->
            Array(maxId + 1) { idx -> arr[idx] ?: "" }
        } else {
            tokens
        }
    }

    /**
     * Parses a flat JSON object with primitive string/number/boolean values (e.g. `tokenizer_meta.json`,
     * `generation_config.json`, `special_tokens_map.json`).
     */
    fun parseFlatObject(file: File): Map<String, Any?> {
        val raw = BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 8 * 1024).use { r ->
            val p = StreamingParser(r)
            p.readValue() as? Map<*, *>
                ?: throw IllegalStateException("Expected JSON object in ${file.name}")
        }
        return raw.entries.associate { (k, v) -> k.toString() to v }
    }

    /**
     * Streams `tokenizer_src.json` and extracts ONLY `added_tokens`, `model.vocab`, `model.merges`,
     * and `model.unk_token`, skipping the large `normalizer.precompiled_charsmap` string without
     * allocating extra copies in RAM.
     */
    fun parseSourceBpeTokenizer(file: File): ParsedBpeTokenizer {
        val addedTokens = HashMap<String, Int>(64)
        val vocab = HashMap<String, Int>(40_000)
        val merges = HashMap<String, Int>(64_000)
        var unkToken = "<unk>"

        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), 64 * 1024).use { r ->
            val p = StreamingParser(r)
            p.expect('{')
            p.skipWs()
            if (p.peek() != '}') {
                while (true) {
                    val key = p.readString()
                    p.expect(':')
                    when (key) {
                        "added_tokens" -> {
                            p.expect('[')
                            p.skipWs()
                            if (p.peek() != ']') {
                                while (true) {
                                    var content: String? = null
                                    var id: Int? = null
                                    p.expect('{')
                                    p.skipWs()
                                    if (p.peek() != '}') {
                                        while (true) {
                                            val ak = p.readString()
                                            p.expect(':')
                                            when (ak) {
                                                "content" -> content = p.readString()
                                                "id" -> id = p.readInt()
                                                else -> p.skipValue()
                                            }
                                            p.skipWs()
                                            val aSep = p.next()
                                            if (aSep == '}') break
                                            if (aSep != ',') throw IllegalStateException("Expected ',' in added_tokens")
                                        }
                                    } else {
                                        p.next()
                                    }
                                    if (content != null && id != null) {
                                        addedTokens[content] = id
                                    }
                                    p.skipWs()
                                    val sep = p.next()
                                    if (sep == ']') break
                                    if (sep != ',') throw IllegalStateException("Expected ',' in added_tokens array")
                                }
                            } else {
                                p.next()
                            }
                        }
                        "model" -> {
                            p.expect('{')
                            p.skipWs()
                            if (p.peek() != '}') {
                                while (true) {
                                    val mk = p.readString()
                                    p.expect(':')
                                    when (mk) {
                                        "unk_token" -> {
                                            p.skipWs()
                                            if (p.peek() == '"') unkToken = p.readString() else p.skipValue()
                                        }
                                        "vocab" -> {
                                            p.expect('{')
                                            p.skipWs()
                                            if (p.peek() != '}') {
                                                while (true) {
                                                    val tok = p.readString()
                                                    p.expect(':')
                                                    val id = p.readInt()
                                                    vocab[tok] = id
                                                    p.skipWs()
                                                    val vs = p.next()
                                                    if (vs == '}') break
                                                    if (vs != ',') throw IllegalStateException("Expected ',' in vocab")
                                                }
                                            } else {
                                                p.next()
                                            }
                                        }
                                        "merges" -> {
                                            p.expect('[')
                                            p.skipWs()
                                            var rank = 0
                                            if (p.peek() != ']') {
                                                while (true) {
                                                    p.skipWs()
                                                    val ch = p.peek()
                                                    if (ch == '[') {
                                                        p.next()
                                                        val left = p.readString()
                                                        p.expect(',')
                                                        val right = p.readString()
                                                        p.expect(']')
                                                        merges["$left$PAIR_SEP$right"] = rank++
                                                    } else if (ch == '"') {
                                                        val pairStr = p.readString()
                                                        val sp = pairStr.indexOf(' ')
                                                        if (sp > 0) {
                                                            val left = pairStr.substring(0, sp)
                                                            val right = pairStr.substring(sp + 1)
                                                            merges["$left$PAIR_SEP$right"] = rank++
                                                        }
                                                    } else {
                                                        throw IllegalStateException("Unexpected merge token start: '$ch'")
                                                    }
                                                    p.skipWs()
                                                    val ms = p.next()
                                                    if (ms == ']') break
                                                    if (ms != ',') throw IllegalStateException("Expected ',' in merges")
                                                }
                                            } else {
                                                p.next()
                                            }
                                        }
                                        else -> p.skipValue()
                                    }
                                    p.skipWs()
                                    val mSep = p.next()
                                    if (mSep == '}') break
                                    if (mSep != ',') throw IllegalStateException("Expected ',' in model object")
                                }
                            } else {
                                p.next()
                            }
                        }
                        else -> p.skipValue()
                    }
                    p.skipWs()
                    val sep = p.next()
                    if (sep == '}') break
                    if (sep != ',') throw IllegalStateException("Expected ',' in tokenizer JSON root")
                }
            } else {
                p.next()
            }
        }

        return ParsedBpeTokenizer(
            addedTokens = addedTokens,
            vocab = vocab,
            mergeRanks = merges,
            unkToken = unkToken
        )
    }

    const val PAIR_SEP: Char = '\u0001'

    data class ParsedBpeTokenizer(
        val addedTokens: Map<String, Int>,
        val vocab: Map<String, Int>,
        val mergeRanks: Map<String, Int>,
        val unkToken: String
    )

    private class StreamingParser(private val reader: Reader) {
        private var hasLookahead = false
        private var lookahead = -1
        private val sb = StringBuilder(64)

        fun peek(): Char {
            if (!hasLookahead) {
                lookahead = reader.read()
                hasLookahead = true
            }
            if (lookahead == -1) throw IllegalStateException("Unexpected end of JSON")
            return lookahead.toChar()
        }

        private fun peekOrEof(): Int {
            if (!hasLookahead) {
                lookahead = reader.read()
                hasLookahead = true
            }
            return lookahead
        }

        fun next(): Char {
            val c = peek()
            hasLookahead = false
            return c
        }

        fun skipWs() {
            while (true) {
                val c = peekOrEof()
                if (c == -1) return
                when (c.toChar()) {
                    ' ', '\t', '\r', '\n' -> hasLookahead = false
                    else -> return
                }
            }
        }

        fun expect(expected: Char) {
            skipWs()
            val actual = next()
            if (actual != expected) {
                throw IllegalStateException("Expected '$expected' in JSON, got '$actual'")
            }
        }

        fun readString(): String {
            expect('"')
            sb.setLength(0)
            while (true) {
                val ch = next()
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    when (val esc = next()) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            val hex = charArrayOf(next(), next(), next(), next())
                            sb.append(String(hex).toInt(16).toChar())
                        }
                        else -> throw IllegalStateException("Invalid JSON escape '\\$esc'")
                    }
                } else {
                    sb.append(ch)
                }
            }
        }

        fun readInt(): Int {
            skipWs()
            sb.setLength(0)
            while (true) {
                val c = peekOrEof()
                if (c == -1) break
                val ch = c.toChar()
                if (ch == '-' || ch in '0'..'9') {
                    sb.append(ch)
                    hasLookahead = false
                } else {
                    break
                }
            }
            return sb.toString().toInt()
        }

        fun readValue(): Any? {
            skipWs()
            return when (val ch = peek()) {
                '"' -> readString()
                '{' -> {
                    next()
                    val map = LinkedHashMap<String, Any?>()
                    skipWs()
                    if (peek() == '}') {
                        next()
                        return map
                    }
                    while (true) {
                        val k = readString()
                        expect(':')
                        map[k] = readValue()
                        skipWs()
                        val sep = next()
                        if (sep == '}') break
                        if (sep != ',') throw IllegalStateException("Expected ',' in JSON object")
                    }
                    map
                }
                '[' -> {
                    next()
                    val list = ArrayList<Any?>()
                    skipWs()
                    if (peek() == ']') {
                        next()
                        return list
                    }
                    while (true) {
                        list.add(readValue())
                        skipWs()
                        val sep = next()
                        if (sep == ']') break
                        if (sep != ',') throw IllegalStateException("Expected ',' in JSON array")
                    }
                    list
                }
                't' -> { expectLiteral("true"); true }
                'f' -> { expectLiteral("false"); false }
                'n' -> { expectLiteral("null"); null }
                else -> {
                    if (ch == '-' || ch in '0'..'9') {
                        sb.setLength(0)
                        var isFloat = false
                        while (true) {
                            val c = peekOrEof()
                            if (c == -1) break
                            val cc = c.toChar()
                            if (cc in "0123456789-+eE.") {
                                if (cc == '.' || cc == 'e' || cc == 'E') isFloat = true
                                sb.append(cc)
                                hasLookahead = false
                            } else break
                        }
                        if (isFloat) sb.toString().toDouble() else sb.toString().toLong()
                    } else {
                        throw IllegalStateException("Unexpected JSON char '$ch'")
                    }
                }
            }
        }

        fun skipValue() {
            skipWs()
            when (val ch = peek()) {
                '"' -> {
                    next()
                    while (true) {
                        val c = next()
                        if (c == '"') return
                        if (c == '\\') next()
                    }
                }
                '{' -> {
                    next()
                    var depth = 1
                    while (depth > 0) {
                        val c = next()
                        when (c) {
                            '"' -> {
                                while (true) {
                                    val sc = next()
                                    if (sc == '"') break
                                    if (sc == '\\') next()
                                }
                            }
                            '{' -> depth++
                            '}' -> depth--
                        }
                    }
                }
                '[' -> {
                    next()
                    var depth = 1
                    while (depth > 0) {
                        val c = next()
                        when (c) {
                            '"' -> {
                                while (true) {
                                    val sc = next()
                                    if (sc == '"') break
                                    if (sc == '\\') next()
                                }
                            }
                            '[' -> depth++
                            ']' -> depth--
                        }
                    }
                }
                't' -> expectLiteral("true")
                'f' -> expectLiteral("false")
                'n' -> expectLiteral("null")
                else -> {
                    while (true) {
                        val c = peekOrEof()
                        if (c == -1) return
                        if (c.toChar() in "0123456789-+eE.") hasLookahead = false else return
                    }
                }
            }
        }

        private fun expectLiteral(lit: String) {
            for (expected in lit) {
                val actual = next()
                if (actual != expected) {
                    throw IllegalStateException("Expected literal '$lit' in JSON")
                }
            }
        }
    }
}
