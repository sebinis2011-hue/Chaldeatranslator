package com.sebinis2011.chaldeatranslator.translation

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class AtlasSyncReport(
    val exportsRead: Int,
    val candidateTerms: Int,
    val addedTerms: Int,
    val failedExports: Int,
    val dataHash: String?
)

private data class AtlasExportSpec(val fileName: String, val category: String)

/**
 * Descarga opcional de términos desde una URL que el usuario indica en Ajustes.
 * Desactivada por defecto: solo se ejecuta cuando el usuario pulsa el botón, y
 * los términos se fusionan localmente con [UserGlossary]. Usa
 * [HttpURLConnection] para no añadir dependencias de red al APK.
 *
 * Formatos admitidos:
 *  1. El esquema propio de la app (GlossaryDocument: `{"terms":[...]}`).
 *  2. El export de Servants de Atlas Academy (array JSON, p. ej.
 *     `https://api.atlasacademy.io/export/JP/nice_servant.json`). Se emparejan
 *     los nombres en japonés (JP) y en inglés (NA) por `id`; basta con pegar una
 *     de las dos URLs, porque la app descarga la otra región por su cuenta.
 */
object GlossarySync {
    private const val TIMEOUT_MS = 20_000
    private const val ATLAS_BASE_URL = "https://api.atlasacademy.io"
    private val json = Json { ignoreUnknownKeys = true }

    // Atlas Academy JP exports with English localization fields. Download one
    // export at a time and retain only originalName/name pairs for low RAM use.
    private val atlasExports = listOf(
        AtlasExportSpec("nice_servant_lang_en.json", "servant"),
        AtlasExportSpec("nice_equip_lang_en.json", "craft_essence"),
        AtlasExportSpec("nice_war_lang_en.json", "war"),
        AtlasExportSpec("nice_event_lang_en.json", "event"),
        AtlasExportSpec("nice_command_code_lang_en.json", "command_code"),
        AtlasExportSpec("nice_mystic_code_lang_en.json", "mystic_code"),
        AtlasExportSpec("nice_item_lang_en.json", "item"),
        AtlasExportSpec("nice_illustrator_lang_en.json", "illustrator"),
        AtlasExportSpec("nice_cv_lang_en.json", "voice_actor"),
        AtlasExportSpec("nice_bgm_lang_en.json", "bgm")
    )

    /**
     * Imports every JP export that has mapped EN names. This intentionally
     * creates contextual reference entries, not fixed English translations:
     * the app must still produce natural Spanish, not leave English in output.
     */
    suspend fun importAllAtlasAcademy(context: Context): AtlasSyncReport = withContext(Dispatchers.IO) {
        val dataHash = runCatching {
            val info = json.parseToJsonElement(fetch("$ATLAS_BASE_URL/info")) as? JsonObject
            val jp = info?.get("JP") as? JsonObject
            jp?.get("hash")?.jsonPrimitive?.contentOrNull
        }.getOrNull()

        var exportsRead = 0
        var candidateTerms = 0
        var addedTerms = 0
        var failedExports = 0
        val seenPairs = HashSet<String>()
        UserGlossary.userTerms(context).forEach { existing ->
            existing.source.forEach { source ->
                seenPairs.add(source.trim() + "\u0000" + existing.target.trim())
            }
        }

        atlasExports.forEach { export ->
            try {
                val parsed = streamAtlasExport(
                    "$ATLAS_BASE_URL/export/JP/${export.fileName}",
                    export.category
                )
                exportsRead++
                candidateTerms += parsed.size
                val fresh = parsed.filter { term ->
                    val key = term.source.firstOrNull().orEmpty().trim() +
                        "\u0000" + term.target.trim()
                    seenPairs.add(key)
                }
                addedTerms += UserGlossary.addMissing(context, fresh)
            } catch (_: Exception) {
                failedExports++
            }
        }

        check(exportsRead > 0) {
            "Atlas Academy no respondió con ninguna exportación utilizable. Comprueba tu conexión e inténtalo de nuevo."
        }
        AtlasSyncReport(
            exportsRead = exportsRead,
            candidateTerms = candidateTerms,
            addedTerms = addedTerms,
            failedExports = failedExports,
            dataHash = dataHash
        )
    }

    /**
     * Streams a large export without constructing a full JSON tree. Nested
     * skills, buffs and other records are visited too, so their localized
     * originalName/name pairs are available to the terminology index.
     */
    private fun streamAtlasExport(url: String, category: String): List<GlossaryTerm> {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 120_000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
        }
        return try {
            val code = connection.responseCode
            check(code in 200..299) {
                "Atlas Academy respondió HTTP $code al descargar ${url.substringAfterLast('/')}."
            }
            val terms = LinkedHashMap<String, GlossaryTerm>()
            JsonReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                readAtlasValue(reader, category, terms)
            }
            terms.values.toList()
        } finally {
            connection.disconnect()
        }
    }

    private fun readAtlasValue(
        reader: JsonReader,
        category: String,
        terms: MutableMap<String, GlossaryTerm>
    ) {
        when (reader.peek()) {
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                while (reader.hasNext()) readAtlasValue(reader, category, terms)
                reader.endArray()
            }
            JsonToken.BEGIN_OBJECT -> {
                var id = ""
                var name = ""
                var originalName = ""
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "id" -> id = readAtlasScalar(reader)
                        "name" -> name = readAtlasScalar(reader)
                        "originalName" -> originalName = readAtlasScalar(reader)
                        else -> readAtlasValue(reader, category, terms)
                    }
                }
                reader.endObject()

                val source = originalName.trim()
                val target = name.trim()
                if (source.isNotBlank() && target.isNotBlank() &&
                    source != target && containsJapanese(source)
                ) {
                    val stableId = id.ifBlank {
                        Integer.toUnsignedString((source + "\u0000" + target).hashCode(), 16)
                    }
                    val term = GlossaryTerm(
                        id = "atlas_${category}_${stableId}",
                        source = listOf(source),
                        target = target,
                        mode = "contextual",
                        notes = "Alias oficial en inglés de Atlas Academy; referencia para traducir al español según el contexto.",
                        category = category,
                        confidence = "atlas_academy",
                        scope = "atlas_jp"
                    )
                    terms.putIfAbsent(term.id, term)
                }
            }
            JsonToken.STRING, JsonToken.NUMBER, JsonToken.BOOLEAN -> reader.skipValue()
            JsonToken.NULL -> reader.nextNull()
            else -> reader.skipValue()
        }
    }

    private fun readAtlasScalar(reader: JsonReader): String =
        when (reader.peek()) {
            JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
            else -> {
                reader.skipValue()
                ""
            }
        }

    private fun containsJapanese(value: String): Boolean = value.any { char ->
        char in '\u3040'..'\u30ff' || char in '\u3400'..'\u9fff'
    }

    /** Descarga [url] y fusiona los términos. Devuelve cuántos se añadieron. */
    suspend fun download(context: Context, url: String): Int = withContext(Dispatchers.IO) {
        val trimmed = url.trim()
        val body = fetch(trimmed)
        val region = atlasRegion(trimmed)
        val element = runCatching { json.parseToJsonElement(body) }.getOrNull()
        if (region != null && element is JsonArray && looksLikeServants(element)) {
            val otherRegion = if (region == "JP") "NA" else "JP"
            val otherBody = fetch(counterpart(trimmed, region, otherRegion))
            val jpText = if (region == "JP") body else otherBody
            val naText = if (region == "NA") body else otherBody
            UserGlossary.addMissing(context, servantTermsFromExports(jpText, naText))
        } else {
            UserGlossary.importFromJson(context, body)
        }
    }

    /**
     * Empareja por `id` los nombres JP y NA del export de Atlas Academy y
     * devuelve un término (modo "fixed") por Servant. Función pura y testeable.
     */
    fun servantTermsFromExports(jpText: String, naText: String): List<GlossaryTerm> {
        val jp = (runCatching { json.parseToJsonElement(jpText) }.getOrNull() as? JsonArray) ?: return emptyList()
        val na = (runCatching { json.parseToJsonElement(naText) }.getOrNull() as? JsonArray) ?: return emptyList()
        val nameById = HashMap<String, String>()
        na.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            nameById[id] = name
        }
        val terms = ArrayList<GlossaryTerm>()
        jp.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val jpName = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val target = nameById[id] ?: return@forEach
            if (jpName.isBlank() || target.isBlank() || jpName == target) return@forEach
            terms += GlossaryTerm(
                id = "servant_$id",
                source = listOf(jpName),
                target = target,
                mode = "fixed",
                category = "servant",
                confidence = "atlas",
                scope = "community"
            )
        }
        return terms
    }

    private fun looksLikeServants(array: JsonArray): Boolean {
        val first = array.firstOrNull() as? JsonObject ?: return false
        return first.containsKey("collectionNo") && first.containsKey("name")
    }

    private fun atlasRegion(url: String): String? = when {
        url.contains("/JP/", ignoreCase = true) -> "JP"
        url.contains("/NA/", ignoreCase = true) -> "NA"
        else -> null
    }

    private fun counterpart(url: String, from: String, to: String): String =
        url.replace("/$from/", "/$to/")

    private fun fetch(url: String): String {
        require(url.startsWith("http://") || url.startsWith("https://")) {
            "La URL debe empezar por http:// o https://."
        }
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json, text/plain, */*")
        }
        return try {
            val code = connection.responseCode
            require(code in 200..299) { "El servidor respondió HTTP $code." }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
