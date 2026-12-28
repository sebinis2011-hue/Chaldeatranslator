package com.sebinis2011.chaldeatranslator.translation

import com.sebinis2011.chaldeatranslator.inference.InferenceEngine
import com.sebinis2011.chaldeatranslator.inference.RuntimeInfo
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Simulation only: runs the app's real [TranslationPipeline] (real glossary and
 * Atlas names) against a llama.cpp server. Skipped unless CHALDEA_LLAMA_URL is
 * set, so normal unit-test runs are unaffected. Writes sim_kotlin_output.txt.
 */
class LiveModelSimulationTest {
    private class HttpEngine(private val baseUrl: String, val log: StringBuilder) : InferenceEngine {
        val prompts = mutableListOf<String>()
        override suspend fun loadModel(modelFile: File) = Unit
        override suspend fun cancel() = Unit
        override suspend fun unloadModel() = Unit
        override fun runtimeInfo() = RuntimeInfo(backend = "http-sim", modelLoaded = true)
        override suspend fun translate(prompt: String, maxTokens: Int): String {
            prompts += prompt
            // The app feeds the prompt verbatim (no chat template): use raw /completion.
            val body = buildJsonObject {
                put("prompt", prompt)
                put("temperature", 0)
                put("n_predict", maxTokens)
            }.toString()
            val conn = URL("$baseUrl/completion").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.readTimeout = 300_000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toByteArray()) }
            val text = conn.inputStream.bufferedReader().readText()
            val root: JsonObject = Json.parseToJsonElement(text).jsonObject
            return root["content"]!!.jsonPrimitive.content
        }
    }

    private fun find(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir"))
        repeat(6) {
            val f = dir?.let { File(it, relative) }
            if (f != null && f.isFile) return f
            dir = dir?.parentFile
        }
        error("No se encontró $relative")
    }

    @Test
    fun translateSampleLinesWithRealPipeline() {
        val url = System.getenv("CHALDEA_LLAMA_URL")
        assumeTrue("CHALDEA_LLAMA_URL no definido", !url.isNullOrBlank())
        val json = Json { ignoreUnknownKeys = true }
        val glossary = json.decodeFromString<GlossaryDocument>(find("app/src/main/assets/glossary/fate.json").readText())
        val atlas = json.decodeFromString<AtlasNamesDocument>(find("app/src/main/assets/glossary/atlas_names.json").readText())
        val log = StringBuilder()
        val engine = HttpEngine(url!!, log)
        val pipeline = TranslationPipeline(engine, glossary, atlas)
        val lines = listOf(
            "カルデアのマスターは、レイシフトで特異点へ向かう。",
            "聖杯戦争に召喚されたサーヴァントは、宝具を解放する。",
            "アルトリアは約束された勝利の剣を放った。",
            "マシュ・キリエライトは先輩を守るために盾を構えた。",
            "Master, the Servant is ready to use her Noble Phantasm.",
        )
        runBlocking {
            for (line in lines) {
                val started = System.currentTimeMillis()
                val out = pipeline.translate(TranslationInput(text = line))
                val seconds = (System.currentTimeMillis() - started) / 1000.0
                val first = engine.prompts.first()
                val injected = first.lineSequence()
                    .filter {
                        it.contains("Nombres propios") ||
                            it.contains("Terminología obligatoria") ||
                            it.contains("Referencias bilingües Atlas Academy")
                    }
                    .joinToString(" || ")
                log.append("ORIGEN : $line\nESPAÑOL: ${out.translation}\n(%.1f s, %d llamada(s))\nINYECTADO: %s\n\n".format(seconds, engine.prompts.size, injected))
                engine.prompts.clear()
            }
        }
        File("sim_kotlin_output.txt").writeText(log.toString())
    }
}
