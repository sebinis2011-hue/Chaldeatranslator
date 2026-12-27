package com.sebinis2011.chaldeatranslator

import android.app.ActivityManager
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

    const val THREADS_AUTO = 0

    /** Valor de reserva si no se puede leer la frecuencia de la CPU. */
    const val DEFAULT_THREADS = 4

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun threads(context: Context): Int = prefs(context).getInt(KEY_THREADS, THREADS_AUTO)

    fun correctOcr(context: Context): Boolean = prefs(context).getBoolean(KEY_CORRECT_OCR, false)

    fun learnTerms(context: Context): Boolean = prefs(context).getBoolean(KEY_LEARN_TERMS, true)

    fun syncUrl(context: Context): String =
        prefs(context).getString(KEY_SYNC_URL, "").orEmpty()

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

    /**
     * Detecta equipos Android marcados como low-RAM o con una clase de memoria
     * reducida. En ellos evitamos inicializar dos motores OCR y limitamos los
     * hilos para contener los buffers nativos.
     */
    fun isLowMemoryDevice(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        return manager.isLowRamDevice || manager.memoryClass <= 128
    }

    /** Hilos efectivos para el motor; el perfil low-RAM fuerza un solo hilo. */
    fun effectiveThreads(context: Context): Int {
        if (isLowMemoryDevice(context)) return 1
        val configured = threads(context)
        return (if (configured > 0) configured else detectPerformanceThreads()).coerceIn(1, 6)
    }
}
