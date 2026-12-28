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
 * Longest-match-first Atlas index. Stable record IDs are used as identity so
 * duplicate display labels do not overwrite different entity types.
 */
class AtlasNamesIndex private constructor(
    private val entriesById: Map<String, AtlasNameEntry>,
    private val displaysById: Map<String, String>,
    private val latinPhrases: Map<Int, Map<String, List<String>>>,
    private val maxPhraseWords: Int,
    private val cjkByFirstChar: Map<Char, List<Pair<String, String>>>,
    private val aliasKeys: Set<String>,
) {
    fun find(text: String, limit: Int = DEFAULT_LIMIT): List<AtlasNameMatch> {
        if (text.isBlank() || entriesById.isEmpty() || limit <= 0) return emptyList()
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val matchedIds = LinkedHashSet<String>()
        val tokens = LATIN_TOKEN_SPLIT.findAll(normalized.lowercase()).map { it.value }.toList()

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
                if (entryId in matchedIds) continue
                val hit = if (key in aliasKeys) containsStandalone(lowered, key) else lowered.contains(key)
                if (hit) matchedIds += entryId
            }
        }

        return matchedIds.mapNotNull { id ->
            val entry = entriesById[id] ?: return@mapNotNull null
            AtlasNameMatch(entry, displaysById[id] ?: entry.en ?: entry.ja ?: entry.id)
        }.sortedWith(
            compareByDescending<AtlasNameMatch> { it.display.length }.thenBy { it.entry.id }
        ).take(limit)
    }

    private fun containsStandalone(text: String, key: String): Boolean {
        var from = 0
        while (true) {
            val at = text.indexOf(key, from)
            if (at < 0) return false
            val before = text.getOrNull(at - 1)
            val after = text.getOrNull(at + key.length)
            if (!isKatakana(before) && !isKatakana(after)) return true
            from = at + 1
        }
    }

    private fun isKatakana(char: Char?): Boolean =
        char != null && char.code in 0x30A0..0x30FF

    companion object {
        const val PROMPT_LIMIT = 8
        const val DEFAULT_LIMIT = 24
        const val SINGLE_WORD_MIN_LEN = 3
        const val NOISY_SINGLE_WORD_MIN_LEN = 8
        const val NOISY_CJK_MIN_LEN = 3
        const val MAX_PHRASE_WORDS = 8

        // Enemy/spot/quest names are not dialogue terminology and can disclose
        // unreleased story content. They remain in the source data, not the
        // runtime matching index.
        private val EXCLUDED_RUNTIME_TYPES = setOf("enemy", "spot", "quest")
        private val NOISY_TYPES = setOf(
            "ce", "item", "event", "command_code", "mystic_code",
            "skill", "noble_phantasm", "enemy", "spot", "quest",
        )
        private val LATIN_TOKEN_SPLIT = Regex("[a-z0-9]+")
        private val CJK_RANGES = listOf(
            0x2E80..0x9FFF,
            0xF900..0xFAFF,
            0xFF66..0xFF9D,
        )

        fun from(entries: List<AtlasNameEntry>): AtlasNamesIndex {
            val entriesById = LinkedHashMap<String, AtlasNameEntry>()
            val displaysById = LinkedHashMap<String, String>()
            val latinPhrases = HashMap<Int, HashMap<String, MutableList<String>>>()
            val cjkByFirstChar = HashMap<Char, MutableList<Pair<String, String>>>()
            val noisyCjk = HashMap<String, String>()
            val aliasKeys = HashSet<String>()
            var maxWords = 1

            fun addVariant(
                entry: AtlasNameEntry,
                raw: String,
                matchId: String = entry.id,
                display: String = entry.en ?: entry.ja ?: entry.id,
            ) {
                if (entry.id.isBlank() || entry.type in EXCLUDED_RUNTIME_TYPES) return
                val noisy = entry.type in NOISY_TYPES
                if (noisy && entry.en.isNullOrBlank()) return
                entriesById[matchId] = entry
                displaysById[matchId] = display
                val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
                if (normalized.isBlank()) return

                if (normalized.any { char -> CJK_RANGES.any { char.code in it } }) {
                    val key = normalized.lowercase()
                    val minLength = if (noisy) NOISY_CJK_MIN_LEN else 2
                    if (key.length >= minLength) {
                        if (noisy) {
                            val existingId = noisyCjk[key]
                            val existingDisplay = existingId?.let(displaysById::get)
                            if (existingId == null || existingDisplay == null ||
                                display.length < existingDisplay.length
                            ) {
                                noisyCjk[key] = matchId
                            }
                        } else {
                            cjkByFirstChar.getOrPut(key.first()) { mutableListOf() }
                                .add(key to matchId)
                        }
                    }
                    return
                }

                val tokens = LATIN_TOKEN_SPLIT.findAll(normalized.lowercase()).map { it.value }.toList()
                if (tokens.isEmpty() || tokens.size > MAX_PHRASE_WORDS) return
                if (tokens.size == 1 && tokens[0].length < minSingleWordLen(entry.type)) return
                maxWords = maxOf(maxWords, tokens.size)
                latinPhrases.getOrPut(tokens.size) { HashMap() }
                    .getOrPut(tokens.joinToString(" ")) { mutableListOf() }.add(matchId)
            }

            entries.forEach { entry ->
                if (entry.type in EXCLUDED_RUNTIME_TYPES) return@forEach
                entry.en?.let { addVariant(entry, it) }
                entry.ja?.let { addVariant(entry, it) }
                entry.alt.forEach { addVariant(entry, it) }
            }
            noisyCjk.forEach { (key, id) ->
                cjkByFirstChar.getOrPut(key.first()) { mutableListOf() }.add(key to id)
            }

            // Japanese dialogue often uses only the first part of a Servant's
            // name, e.g. アルトリア for アルトリア・ペンドラゴン.
            entries.forEach { entry ->
                if (entry.type != "servant") return@forEach
                val jaParts = entry.ja?.split('・')?.map { it.trim() } ?: return@forEach
                val enParts = entry.en?.split(' ')?.filter { it.isNotBlank() } ?: return@forEach
                if (jaParts.size < 2 || jaParts.size != enParts.size) return@forEach
                val ja = Normalizer.normalize(jaParts.first(), Normalizer.Form.NFKC).lowercase()
                val en = enParts.first()
                if (ja.length < NOISY_CJK_MIN_LEN || en.length < 2) return@forEach
                val aliasId = entry.id + "#given"
                val aliasEntry = entry.copy(id = aliasId, en = en, ja = jaParts.first())
                addVariant(aliasEntry, jaParts.first(), matchId = aliasId, display = en)
                aliasKeys += ja
            }

            return AtlasNamesIndex(
                entriesById = entriesById,
                displaysById = displaysById,
                latinPhrases = latinPhrases,
                maxPhraseWords = maxOf(maxWords, 1),
                cjkByFirstChar = cjkByFirstChar,
                aliasKeys = aliasKeys,
            )
        }

        private fun minSingleWordLen(type: String): Int =
            if (type in NOISY_TYPES) NOISY_SINGLE_WORD_MIN_LEN else SINGLE_WORD_MIN_LEN
    }
}
