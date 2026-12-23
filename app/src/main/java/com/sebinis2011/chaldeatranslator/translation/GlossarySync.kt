package com.sebinis2011.chaldeatranslator.translation

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Descarga opcional de un glosario adicional desde una URL que el usuario
 * indica en Ajustes. Está desactivada por defecto: solo se ejecuta cuando el
 * usuario pulsa el botón, y los términos se fusionan localmente con
 * [UserGlossary.importFromJson]. Usa [HttpURLConnection] para no añadir
 * dependencias de red al APK.
 */
object GlossarySync {
    private const val TIMEOUT_MS = 15_000

    /** Descarga [url] y fusiona los términos. Devuelve cuántos se añadieron. */
    suspend fun download(context: Context, url: String): Int = withContext(Dispatchers.IO) {
        val body = fetch(url.trim())
        UserGlossary.importFromJson(context, body)
    }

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
