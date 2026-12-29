package com.sebinis2011.chaldeatranslator.translation

import android.content.Context
import kotlinx.serialization.json.Json
import java.util.zip.GZIPInputStream

/**
 * Carga el glosario canonico integrado (`assets/glossary/fate.json`) y lo
 * fusiona con los modulos JSON de `assets/glossary/modules` (por ejemplo el
 * indice de nombres de Atlas Academy). La fusion es pura y testeable en JVM.
 */
object GlossaryLoader {
    private val parser = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    fun loadBundled(context: Context): GlossaryDocument {
        val base = readAsset(context, "glossary/fate.json")
        val modules = listModules(context).mapNotNull { name ->
            runCatching { readAsset(context, "glossary/modules/$name") }.getOrNull()
        }
        return merge(base, modules)
    }

    /** Fusiona documentos: el canonico tiene prioridad por id y por fuente. */
    fun merge(base: GlossaryDocument, modules: List<GlossaryDocument>): GlossaryDocument {
        if (modules.isEmpty()) return base
        val seenIds = base.terms.mapTo(HashSet()) { it.id }
        val seenSources = base.terms.flatMap { it.source }
            .mapTo(HashSet()) { it.trim().lowercase() }
        val extra = ArrayList<GlossaryTerm>()
        modules.forEach { module ->
            module.terms.forEach { term ->
                if (term.id.isBlank() || term.target.isBlank()) return@forEach
                if (term.source.any { it.trim().lowercase() in seenSources }) return@forEach
                if (!seenIds.add(term.id)) return@forEach
                extra += term
            }
        }
        if (extra.isEmpty()) return base
        return base.copy(terms = base.terms + extra)
    }

    private fun readAsset(context: Context, path: String): GlossaryDocument {
        val json = if (path.endsWith(".gz")) {
            GZIPInputStream(context.assets.open(path))
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        } else {
            context.assets.open(path)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        }
        return parser.decodeFromString<GlossaryDocument>(json)
    }

    private fun listModules(context: Context): List<String> =
        runCatching {
            context.assets.list("glossary/modules")
                ?.filter { it.endsWith(".json") || it.endsWith(".json.gz") }
                ?.sorted()
                .orEmpty()
        }.getOrDefault(emptyList())
}
