package com.sebinis2011.chaldeatranslator.translation

import android.content.Context
import kotlinx.serialization.json.Json

object GlossaryLoader {
    private val parser = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    /**
     * Carga los módulos adicionales empaquetados en assets/glossary/modules.
     * Se enumeran dinámicamente para que añadir un módulo nuevo (o regenerar
     * los de Atlas Academy por CI) no requiera tocar el código. Cada uno aporta
     * términos temáticos que se fusionan con el glosario canónico fate.json.
     */
    fun loadBundled(context: Context): GlossaryDocument {
        val base = parse(context, "glossary/fate.json")
        val moduleNames = runCatching { context.assets.list("glossary/modules") }
            .getOrNull()
            .orEmpty()
            .filter { it.endsWith(".json") }
            .sorted()
        val modules = moduleNames.mapNotNull { name ->
            runCatching { parse(context, "glossary/modules/$name") }.getOrNull()
        }
        return merge(base, modules)
    }

    private fun parse(context: Context, path: String): GlossaryDocument =
        context.assets.open(path)
            .bufferedReader(Charsets.UTF_8)
            .use { parser.decodeFromString<GlossaryDocument>(it.readText()) }

    /**
     * Fusiona el documento base con los módulos. El glosario canónico siempre
     * tiene prioridad: un término de módulo no sustituye ni duplica un id o una
     * fuente (texto original) que ya exista. Es lógica pura para poder probarse
     * en la JVM sin Android.
     */
    fun merge(base: GlossaryDocument, modules: List<GlossaryDocument>): GlossaryDocument {
        if (modules.isEmpty()) return base
        val knownIds = base.terms.mapTo(HashSet()) { it.id }
        val knownSources = base.terms.flatMap { it.source }
            .mapTo(HashSet()) { it.trim().lowercase() }
        val extras = ArrayList<GlossaryTerm>()
        modules.forEach { module ->
            module.terms.forEach { term ->
                if (term.id.isBlank() || term.target.isBlank()) return@forEach
                if (!knownIds.add(term.id)) return@forEach
                if (term.source.any { it.trim().lowercase() in knownSources }) return@forEach
                term.source.forEach { knownSources.add(it.trim().lowercase()) }
                extras += term
            }
        }
        if (extras.isEmpty()) return base
        return base.copy(terms = base.terms + extras)
    }
}
