package com.sebinis2011.chaldeatranslator.translation

/**
 * Explicit story context for a currently selected FGO chapter/event.
 * Keep chronology boundaries strict: this profile is scoped to the Prison Tower
 * event and must not import later Singularity Final revelations.
 */
enum class FgoStoryProfile(
    val prompt: String,
    val glossaryTermIds: Set<String>
) {
    PRISON_TOWER(
        """
        CONTEXTO DE HISTORIA ACTIVO: FGO - PRISON TOWER
        Momento narrativo: evento "The Vengeful Demon's Wail at the Prison Tower",
        centrado en Edmond Dantès y Château d'If, situado antes de la Singularity Final.
        Usa el glosario canónico de Fate junto con las entradas específicas de Edmond Dantès,
        el Conde de Montecristo, Château d'If y Prison Tower.
        Edmond Dantès es un nombre propio: conserva su forma y no lo conviertas en "Dante".
        Conserva "Avenger" como clase de Servant.
        Tono de Edmond cuando sea claramente su voz: incisivo, contenido, teatral y mordaz;
        conserva ironía y tensión sin exagerarlas ni convertir cada frase en un monólogo.
        No atribuyas automáticamente todos los diálogos a Dantès: respeta el hablante identificado
        por el texto o el contexto de escena.
        LÍMITE DE CRONOLOGÍA: no uses ni insinúes revelaciones, relaciones o acontecimientos
        posteriores de la Singularity Final. No adelantes spoilers.
        No inventes detalles de escena que no estén en el texto OCR o el contexto inmediato.
        """.trimIndent(),
        glossaryTermIds = setOf(
            "edmond_dantes",
            "dantes_epithet",
            "chateau_dif",
            "prison_tower_event",
            "avenger"
        )
    )
}
