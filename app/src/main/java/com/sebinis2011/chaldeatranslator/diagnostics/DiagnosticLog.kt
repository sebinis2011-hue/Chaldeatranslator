package com.sebinis2011.chaldeatranslator.diagnostics

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Privacy-preserving journal: stages, counters and errors only. Never stores OCR text or screenshots. */
object DiagnosticLog {
    private const val PREFS = "chaldea_diagnostic_journal"
    private const val KEY_EVENTS = "events"
    private const val MAX_EVENTS = 250
    private const val TAG = "ChaldeaDiag"
    private val lastRecordedAt = mutableMapOf<String, Long>()

    data class Event(
        val timestamp: Long,
        val level: String,
        val stage: String,
        val message: String,
        val details: String
    )

    @Synchronized
    fun record(context: Context, stage: String, message: String, level: String = "INFO", details: String = "") {
        val now = System.currentTimeMillis()
        val throttleMs = when (stage) {
            "CAPTURE", "FRAME_GATE", "OCR_START", "OCR_RESULT", "OCR_STABILITY", "CLEAN_CAPTURE" -> 3000L
            else -> 0L
        }
        val previous = lastRecordedAt[stage] ?: 0L
        if (throttleMs > 0L && now - previous < throttleMs) return
        lastRecordedAt[stage] = now
        val safeStage = stage.take(48)
        val safeMessage = message.take(240)
        val safeDetails = details.take(500)
        val event = JSONObject()
            .put("timestamp", now)
            .put("level", level.take(12))
            .put("stage", safeStage)
            .put("message", safeMessage)
            .put("details", safeDetails)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = runCatching { JSONArray(prefs.getString(KEY_EVENTS, "[]")) }.getOrDefault(JSONArray())
        val next = JSONArray()
        val start = (old.length() - MAX_EVENTS + 1).coerceAtLeast(0)
        for (index in start until old.length()) next.put(old.getJSONObject(index))
        next.put(event)
        prefs.edit().putString(KEY_EVENTS, next.toString()).apply()
        val line = safeStage + " | " + safeMessage + if (safeDetails.isBlank()) "" else " | " + safeDetails
        when (level.uppercase(Locale.ROOT)) {
            "ERROR" -> Log.e(TAG, line)
            "WARN", "WARNING" -> Log.w(TAG, line)
            else -> Log.i(TAG, line)
        }
    }

    fun read(context: Context): List<Event> {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_EVENTS, "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(Event(item.optLong("timestamp"), item.optString("level", "INFO"),
                    item.optString("stage"), item.optString("message"), item.optString("details")))
            }
        }
    }

    fun exportText(context: Context): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        val events = read(context)
        return buildString {
            appendLine("ChaldeaTranslator diagnostic report")
            appendLine("Generated: " + formatter.format(Date()))
            appendLine("Events: " + events.size)
            appendLine("Privacy: OCR text, screenshots, prompts and translations are not included.")
            appendLine()
            events.forEach { event ->
                append(formatter.format(Date(event.timestamp)))
                append(" [" + event.level + "] [" + event.stage + "] " + event.message)
                if (event.details.isNotBlank()) append(" | " + event.details)
                appendLine()
            }
        }
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_EVENTS).apply()
        record(context, "DIAGNOSTICS", "Registro limpiado.")
    }
}
