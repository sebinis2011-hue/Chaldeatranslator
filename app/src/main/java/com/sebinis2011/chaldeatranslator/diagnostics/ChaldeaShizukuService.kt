package com.sebinis2011.chaldeatranslator.diagnostics

import android.os.Process
import java.io.BufferedReader
import java.io.InputStreamReader

/** Shizuku user service: returns a bounded, filtered logcat excerpt only. */
class ChaldeaShizukuService : IChaldeaDiagnostics.Stub() {
    override fun getShellUid(): Int = Process.myUid()

    override fun collectRecentLogs(maxLines: Int, appPid: Int): String {
        val boundedLines = maxLines.coerceIn(20, 500)
        val process = try {
            ProcessBuilder("logcat", "-d", "-t", boundedLines.toString(), "-v", "time", "--pid=" + appPid,
                "ChaldeaDiag:V", "AndroidRuntime:E", "*:S").redirectErrorStream(true).start()
        } catch (error: Exception) {
            return "No se pudo iniciar logcat: " + error.javaClass.simpleName + ": " + error.message
        }
        val output = StringBuilder()
        try {
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    if (output.length < 48000) output.appendLine(line)
                }
            }
            val exitCode = process.waitFor()
            if (exitCode != 0 && output.isEmpty()) return "logcat terminó con código " + exitCode + "."
        } catch (error: Exception) {
            process.destroy()
            return "Error leyendo logcat: " + error.javaClass.simpleName + ": " + error.message
        }
        return output.toString().ifBlank { "No hay eventos ChaldeaDiag recientes en logcat." }
    }
}
