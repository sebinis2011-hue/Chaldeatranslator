package com.sebinis2011.chaldeatranslator.translation

import android.content.Context
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Término propuesto por el aprendizaje en pantalla, a la espera de que el
 * usuario confirme (o edite) su traducción antes de entrar en el glosario.
 */
@Serializable
data class TermCandidate(
    val source: String,
    val target: String = "",
    val mode: String = "fixed",
    val hits: Int = 1
)

/**
 * Glosario local del usuario: guarda los términos aprendidos y los candidatos
 * pendientes en el almacenamiento privado de la app, y los fusiona con el
 * glosario canónico integrado ([GlossaryLoader.loadBundled]).
 *
 * Todo es local: nada se envía a la red desde aquí. La descarga opcional vive
 * en [GlossarySync] y solo se activa cuando el usuario lo pide.
 */
object UserGlossary {
    private const val USER_FILE = "user_glossary.json"
    private const val PENDING_FILE = "pending_terms.json"
    private const val MAX_PENDING = 200

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private fun userFile(context: Context) = File(context.filesDir, USER_FILE)
    private fun pendingFile(context: Context) = File(context.filesDir, PENDING_FILE)

    /** Términos confirmados por el usuario, en orden de aprendizaje. */
    @Synchronized
    fun userTerms(context: Context): List<GlossaryTerm> {
        val file = userFile(context)
        if (!file.isFile || file.length() == 0L) return emptyList()
        return runCatching { json.decodeFromString<List<GlossaryTerm>>(file.readText()) }
            .getOrDefault(emptyList())
    }

    /**
     * Glosario integrado + términos del usuario. El integrado siempre tiene
     * prioridad: un término del usuario con el mismo id o la misma fuente no
     * sustituye a uno canónico.
     */
    @Synchronized
    fun loadMerged(context: Context): GlossaryDocument {
        val bundled = runCatching { GlossaryLoader.loadBundled(context) }
            .getOrDefault(GlossaryDocument())
        val user = userTerms(context)
        if (user.isEmpty()) return bundled
        val knownIds = bundled.terms.mapTo(HashSet()) { it.id }
        val knownSources = bundled.terms.flatMap { it.source }
            .mapTo(HashSet()) { it.trim().lowercase() }
        val extra = user.filter { term ->
            term.id !in knownIds && term.source.none { it.trim().lowercase() in knownSources }
        }
        return if (extra.isEmpty()) bundled else bundled.copy(terms = bundled.terms + extra)
    }

    /** Fuentes (originales) conocidas, para no volver a proponerlas. */
    fun knownSources(context: Context): Set<String> =
        loadMerged(context).terms.flatMap { it.source }.toSet()

    @Synchronized
    fun addTerm(context: Context, term: GlossaryTerm): Boolean {
        val current = userTerms(context)
        if (current.any { it.id == term.id }) return false
        userFile(context).writeText(json.encodeToString(current + term))
        return true
    }

    @Synchronized
    fun removeTerm(context: Context, id: String) {
        val updated = userTerms(context).filterNot { it.id == id }
        userFile(context).writeText(json.encodeToString(updated))
    }

    // ---- Candidatos pendientes -------------------------------------------------

    @Synchronized
    fun candidates(context: Context): List<TermCandidate> {
        val file = pendingFile(context)
        if (!file.isFile || file.length() == 0L) return emptyList()
        return runCatching { json.decodeFromString<List<TermCandidate>>(file.readText()) }
            .getOrDefault(emptyList())
    }

    /**
     * Registra los candidatos detectados en pantalla. Los ya presentes solo
     * incrementan su contador de apariciones, de modo que el más repetido
     * queda arriba para confirmarlo primero.
     */
    @Synchronized
    fun recordCandidates(context: Context, sources: List<String>) {
        if (sources.isEmpty()) return
        val current = candidates(context).associateBy { it.source }.toMutableMap()
        sources.forEach { source ->
            val existing = current[source]
            current[source] = existing?.copy(hits = existing.hits + 1) ?: TermCandidate(source = source)
        }
        val trimmed = current.values.sortedByDescending { it.hits }.take(MAX_PENDING)
        pendingFile(context).writeText(json.encodeToString(trimmed))
    }

    /** Confirma un candidato con su traducción y lo guarda en el glosario. */
    @Synchronized
    fun confirmCandidate(context: Context, candidate: TermCandidate, target: String, mode: String): Boolean {
        val cleanTarget = target.trim()
        if (cleanTarget.isBlank()) return false
        val term = GlossaryTerm(
            id = candidateId(candidate.source),
            source = listOf(candidate.source),
            target = cleanTarget,
            mode = mode,
            category = "user",
            confidence = "user",
            scope = "user"
        )
        addTerm(context, term)
        removeCandidate(context, candidate.source)
        return true
    }

    @Synchronized
    fun removeCandidate(context: Context, source: String) {
        val updated = candidates(context).filterNot { it.source == source }
        pendingFile(context).writeText(json.encodeToString(updated))
    }

    // ---- Importación y exportación --------------------------------------------

    /**
     * Fusiona un glosario JSON (por ejemplo descargado de una URL propia).
     * Devuelve cuántos términos nuevos se añadieron. El integrado nunca se
     * sobrescribe.
     */
    @Synchronized
    fun importFromJson(context: Context, jsonText: String): Int {
        val document = runCatching { json.decodeFromString<GlossaryDocument>(jsonText) }
            .getOrNull() ?: return 0
        val bundledIds = runCatching { GlossaryLoader.loadBundled(context).terms.map { it.id }.toSet() }
            .getOrDefault(emptySet())
        val seen = (userTerms(context).map { it.id } + bundledIds).toMutableSet()
        val additions = mutableListOf<GlossaryTerm>()
        document.terms.forEach { term ->
            if (term.id.isBlank() || term.target.isBlank()) return@forEach
            if (!seen.add(term.id)) return@forEach
            additions += term
        }
        if (additions.isNotEmpty()) {
            userFile(context).writeText(json.encodeToString(userTerms(context) + additions))
        }
        return additions.size
    }

    /** Genera un documento Markdown con el glosario completo y los pendientes. */
    @Synchronized
    fun exportMarkdown(context: Context): String {
        val bundled = runCatching { GlossaryLoader.loadBundled(context) }
            .getOrDefault(GlossaryDocument())
        val user = userTerms(context)
        val pending = candidates(context)
        val generatedAt = DateFormat.getDateTimeInstance().format(Date())
        return buildString {
            appendLine("# Glosario ChaldeaTranslator")
            appendLine()
            appendLine("- Generado: $generatedAt")
            appendLine("- Glosario integrado: ${bundled.metadata.name} v${bundled.metadata.version} (${bundled.terms.size} términos)")
            appendLine("- Términos aprendidos por el usuario: ${user.size}")
            appendLine("- Candidatos pendientes: ${pending.size}")
            appendTermTable("## Términos integrados", bundled.terms)
            if (user.isNotEmpty()) appendTermTable("## Términos aprendidos (usuario)", user)
            if (pending.isNotEmpty()) {
                appendLine()
                appendLine("## Candidatos pendientes de confirmar")
                appendLine()
                appendLine("| Fuente | Apariciones |")
                appendLine("| --- | --- |")
                pending.forEach { appendLine("| ${it.source} | ${it.hits} |") }
            }
        }
    }

    private fun StringBuilder.appendTermTable(heading: String, terms: List<GlossaryTerm>) {
        appendLine()
        appendLine(heading)
        appendLine()
        appendLine("| ID | Fuente | Destino | Modo | Notas |")
        appendLine("| --- | --- | --- | --- | --- |")
        terms.forEach { term ->
            val notes = term.notes.orEmpty().replace("|", "\\|")
            val source = term.source.joinToString(", ").replace("|", "\\|")
            appendLine("| ${term.id} | $source | ${term.target} | ${term.mode} | $notes |")
        }
    }

    private fun candidateId(source: String): String {
        val slug = source.trim().lowercase()
            .replace(Regex("[^\\p{L}\\p{N}]+"), "_")
            .trim('_')
            .take(24)
        val suffix = Integer.toHexString(source.hashCode())
        return "user_${slug.ifBlank { "term" }}_$suffix"
    }
}
