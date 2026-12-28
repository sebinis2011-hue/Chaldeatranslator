package com.sebinis2011.chaldeatranslator.translation

import java.text.Normalizer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AtlasNameEntry(
    val id: String,
    val type: String,
    val en: String? = null,
    val ja: String? = null,
    val part: String? = null,
    val alt: List<String> = emptyList(),
)

@Serializable
data class AtlasNamesModule(
    val id: String = "",
    val name: String = "",
    val version: String = "",
    @SerialName("spoiler_level") val spoilerLevel: String = "none",
)

@Serializable
data class AtlasNamesDocument(
    val module: AtlasNamesModule = AtlasNamesModule(),
    val entries: List<AtlasNameEntry> = emptyList(),
)

data class AtlasNameMatch(val entry: AtlasNameEntry, val display: String)

/**
 * Longest-match-first index. Internal identity is the Atlas record ID, not the
 * display name: two different records can legitimately share a localized name.
 */
class AtlasNamesIndex private constructor(
    private val entriesById: Map<String, AtlasNameEntry>,
    private val latinPhrases: Map<Int, Map<String, List<String>>>,
    private val maxPhraseWords: Int,
    private val cjkByFirstChar: Map<Char, List<Pair<String, String>>>,
) {
    fun find(text: String, limit: Int = DEFAULT_LIMIT): List<AtlasNameMatch> {
        if (text.isBlank() || entriesById.isEmpty() || limit <= 0) return emptyList()
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val matchedIds = LinkedHashSet<String>()

        val tokens = LATIN_TOKEN_SPLIT.findAll(normalized.lowercase())
            .map { it.value }
            .toList()
        for (start in tokens.indices) {
            val upper = minOf(start + maxPhraseWords, tokens.size)
            for (end in start + 1..upper) {
                val phrase = tokens.subList(start, end).joinToString(" ")
                latinPhrases[end - start]?.get(phrase)?.forEach(matchedIds::add)
            }
        }

        val lowered = normalized.lowercase()
        for (char in lowered) {
            val bucket = cjkByFirstChar[char] ?: continue
            for ((key, entryId) in bucket) {
                if (entryId !in matchedIds && lowered.contains(key)) matchedIds += entryId
            }
        }

        return matchedIds.mapNotNull { id ->
            entriesById[id]?.let { entry ->
                AtlasNameMatch(
                    entry = entry,
                    display = entry.en?.takeIf { it.isNotBlank() }
                        ?: entry.ja?.takeIf { it.isNotBlank() }
                        ?: entry.id
                )
            }
        }.sortedWith(
            compareByDescending<AtlasNameMatch> { it.display.length }.thenBy { it.entry.id }
        ).take(limit)
    }

    companion object {
        const val PROMPT_LIMIT = 8
        const val DEFAULT_LIMIT = 24
        const val SINGLE_WORD_MIN_LEN = 3
        const val NOISY_SINGLE_WORD_MIN_LEN = 8
        const val MAX_PHRASE_WORDS = 8

        private val NOISY_TYPES = setOf(
            "ce", "item", "event", "command_code", "mystic_code", "skill", "noble_phantasm"
        )
        private val LATIN_TOKEN_SPLIT = Regex("[a-z0-9]+")
        private val CJK_RANGES = listOf(
            0x2E80..0x9FFF,
            0xF900..0xFAFF,
            0xFF66..0xFF9D,
        )

        fun from(entries: List<AtlasNameEntry>): AtlasNamesIndex {
            val entriesById = LinkedHashMap<String, AtlasNameEntry>()
            val latinPhrases = HashMap<Int, HashMap<String, MutableList<String>>>()
            val cjkByFirstChar = HashMap<Char, MutableList<Pair<String, String>>>()
            var maxWords = 1

            fun addVariant(entry: AtlasNameEntry, raw: String) {
                if (entry.id.isBlank()) return
                entriesById[entry.id] = entry
                val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
                if (normalized.isBlank()) return
                if (normalized.any { char -> CJK_RANGES.any { char.code in it } }) {
                    val key = normalized.lowercase()
                    if (key.length >= 2) {
                        cjkByFirstChar.getOrPut(key.first()) { mutableListOf() }
                            .add(key to entry.id)
                    }
                    return
                }
                val tokens = LATIN_TOKEN_SPLIT.findAll(normalized.lowercase())
                    .map { it.value }
                    .toList()
                if (tokens.isEmpty() || tokens.size > MAX_PHRASE_WORDS) return
                if (tokens.size == 1 && tokens[0].length < minSingleWordLen(entry.type)) return
                val phrase = tokens.joinToString(" ")
                maxWords = maxOf(maxWords, tokens.size)
                latinPhrases.getOrPut(tokens.size) { HashMap() }
                    .getOrPut(phrase) { mutableListOf() }.add(entry.id)
            }

            entries.forEach { entry ->
                if (entry.id.isBlank()) return@forEach
                entriesById[entry.id] = entry
                entry.en?.let { addVariant(entry, it) }
                entry.ja?.let { addVariant(entry, it) }
                entry.alt.forEach { addVariant(entry, it) }
            }

            return AtlasNamesIndex(
                entriesById = entriesById,
                latinPhrases = latinPhrases,
                maxPhraseWords = maxOf(maxWords, 1),
                cjkByFirstChar = cjkByFirstChar,
            )
        }

        private fun minSingleWordLen(type: String): Int =
            if (type in NOISY_TYPES) NOISY_SINGLE_WORD_MIN_LEN else SINGLE_WORD_MIN_LEN
    }
}
