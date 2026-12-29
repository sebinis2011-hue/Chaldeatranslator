package com.sebinis2011.chaldeatranslator.translation

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Descarga opcional de términos desde una URL que el usuario indica en Ajustes.
 * Desactivada por defecto: solo se ejecuta cuando el usuario pulsa el botón, y
 * los términos se fusionan localmente con [UserGlossary]. Usa
 * [HttpURLConnection] para no añadir dependencias de red al APK.
 *
 * Formatos admitidos:
 *  1. El esquema propio de la app (GlossaryDocument: `{"terms":[...]}`).
 *  2. El export de Servants de Atlas Academy (array JSON, p. ej.
 *     `https://api.atlasacademy.io/export/JP/basic_servant.json`). Se emparejan
 *     los nombres en japonés (JP) y en inglés (NA) por `id`; basta con pegar una
 *     de las dos URLs, porque la app descarga la otra región por su cuenta.
 */
object GlossarySync {
    private const val TIMEOUT_MS = 20_000
    private val json = Json { ignoreUnknownKeys = true }

    /** Descarga [url] y fusiona los términos. Devuelve cuántos se añadieron. */
    suspend fun download(context: Context, url: String): Int = withContext(Dispatchers.IO) {
        val trimmed = url.trim()
        val body = fetch(trimmed)
        val region = atlasRegion(trimmed)
        val element = runCatching { json.parseToJsonElement(body) }.getOrNull()
        if (region != null && element is JsonArray && looksLikeServants(element)) {
            val otherRegion = if (region == "JP") "NA" else "JP"
            val otherBody = fetch(counterpartUrl(trimmed, region, otherRegion))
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

    /**
     * Sustituye la región de la URL por la contraria. Insensible a mayúsculas:
     * si el usuario pegó una URL con "/jp/" en minúsculas, antes se devolvía
     * la misma URL y las dos "regiones" descargadas eran la misma, con lo que
     * el emparejamiento JP/EN no añadía ningún término.
     */
    fun counterpartUrl(url: String, from: String, to: String): String =
        url.replace(Regex("/$from/", RegexOption.IGNORE_CASE), "/$to/")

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
