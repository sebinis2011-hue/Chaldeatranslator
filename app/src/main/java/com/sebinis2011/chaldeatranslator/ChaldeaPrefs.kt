package com.sebinis2011.chaldeatranslator

import android.content.Context
import java.io.File

/**
 * Preferencias de usuario de la app: ajuste de hilos de inferencia, corrección
 * OCR previa, aprendizaje de términos y URL de sincronización opcional.
 *
 * Los valores por defecto respetan la privacidad: la sincronización por red
 * está desactivada hasta que el usuario introduce una URL y la aplicación
 * decide descargar.
 */
object ChaldeaPrefs {
    const val PREFS = "chaldea_settings"

    const val KEY_THREADS = "threads"          // 0 = automático
    const val KEY_CORRECT_OCR = "correct_ocr"  // por defecto desactivado
    const val KEY_LEARN_TERMS = "learn_terms"  // por defecto activado
    const val KEY_SYNC_URL = "sync_url"
    const val KEY_OCR_SOURCE = "ocr_source"    // auto | ja | en

    const val THREADS_AUTO = 0

    // Idioma del juego que se va a traducir. El reconocedor empaquetado es
    // multilingüe: la etiqueta es una pista para el emparejamiento de script.
    const val OCR_SOURCE_AUTO = "auto"
    const val OCR_SOURCE_JA = "ja"
    const val OCR_SOURCE_EN = "en"

    /** Valor de reserva si no se puede leer la frecuencia de la CPU. */
    const val DEFAULT_THREADS = 4

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun threads(context: Context): Int = prefs(context).getInt(KEY_THREADS, THREADS_AUTO)

    fun correctOcr(context: Context): Boolean = prefs(context).getBoolean(KEY_CORRECT_OCR, false)

    fun learnTerms(context: Context): Boolean = prefs(context).getBoolean(KEY_LEARN_TERMS, true)

    fun syncUrl(context: Context): String =
        prefs(context).getString(KEY_SYNC_URL, "").orEmpty()

    /** Idioma de origen del OCR: auto, japonés o inglés. Por defecto auto. */
    fun ocrSource(context: Context): String =
        prefs(context).getString(KEY_OCR_SOURCE, OCR_SOURCE_AUTO) ?: OCR_SOURCE_AUTO

    fun setThreads(context: Context, threads: Int) {
        prefs(context).edit().putInt(KEY_THREADS, threads).apply()
    }

    fun setCorrectOcr(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CORRECT_OCR, enabled).apply()
    }

    fun setLearnTerms(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LEARN_TERMS, enabled).apply()
    }

    fun setSyncUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_SYNC_URL, url.trim()).apply()
    }

    fun setOcrSource(context: Context, source: String) {
        val value = when (source) {
            OCR_SOURCE_JA, OCR_SOURCE_EN -> source
            else -> OCR_SOURCE_AUTO
        }
        prefs(context).edit().putString(KEY_OCR_SOURCE, value).apply()
    }

    /**
     * Número de núcleos de alto rendimiento, leído de la frecuencia máxima de
     * cada CPU. En SoC big.LITTLE esto evita usar núcleos pequeños y lentos que
     * lastran la sincronización del cómputo (rinde mejor con 2 que con 4).
     */
    fun detectPerformanceThreads(): Int {
        return try {
            val cpus = File("/sys/devices/system/cpu").listFiles { file ->
                file.name.matches(Regex("cpu[0-9]+"))
            }?.toList() ?: emptyList()
            val frequencies = cpus.mapNotNull { cpu ->
                File(cpu, "cpufreq/cpuinfo_max_freq").takeIf { it.isFile }
                    ?.readText()?.trim()?.toLongOrNull()
            }
            if (frequencies.isEmpty()) return DEFAULT_THREADS
            val fastest = frequencies.maxOrNull() ?: return DEFAULT_THREADS
            frequencies.count { it >= fastest * 9 / 10 }.coerceIn(1, 8)
        } catch (_: Exception) {
            DEFAULT_THREADS
        }
    }

    /** Hilos efectivos para el motor: el ajuste manual o los núcleos grandes. */
    fun effectiveThreads(context: Context): Int {
        val configured = threads(context)
        return if (configured > 0) configured else detectPerformanceThreads()
    }
}
