package com.sebinis2011.chaldeatranslator.ocr

import kotlin.math.ceil
import kotlin.math.min

/**
 * Dimensionado acotado de la superposición de traducción.
 *
 * El OCR mide la caja del texto japonés, que es mucho más compacta que su
 * traducción al español (más palabras, por línea y en total). Con la caja
 * original fija, el TextView con autoajuste reduce la fuente hasta 7sp y la
 * traducción se recorta: "no aparece la traducción". Si en cambio la caja se
 * dejara crecer libre, taparía la escena: "ocupa demasiado espacio".
 *
 * [place] expande la altura solo lo necesario, con un tope relativo al bloque
 * original y un máximo absoluto de líneas, y recoloca el resultado para que
 * nunca se salga de la pantalla. Es lógica pura y se prueba en la JVM.
 */
object OverlaySizing {
    /** Tope de líneas de la traducción superpuesta. */
    const val MAX_LINES = 5

    /** Factor máximo de crecimiento respecto a la altura del bloque OCR. */
    const val MAX_EXPANSION_FACTOR = 2.4f

    /** Bucket (px) para agrupar lecturas del mismo texto en la misma zona. */
    const val KEY_BUCKET_PX = 16

    data class Placement(
        val top: Int,
        val height: Int,
        /** True cuando ni siquiera con el tope cabe todo el texto. */
        val truncated: Boolean,
    )

    /**
     * @param sourceTop inicio vertical del bloque OCR (coordenada de pantalla).
     * @param sourceHeight altura del bloque OCR reconocido (>= 1).
     * @param lineHeightPx alto de línea de la vista de traducción (>= 1).
     * @param lineCount líneas que necesita el texto traducido (>= 1).
     * @param screenHeight alto disponible de la pantalla (>= 1).
     */
    fun place(
        sourceTop: Int,
        sourceHeight: Int,
        lineHeightPx: Int,
        lineCount: Int,
        screenHeight: Int,
        maxExpansionFactor: Float = MAX_EXPANSION_FACTOR,
    ): Placement {
        require(sourceTop >= 0) { "sourceTop debe ser >= 0" }
        require(sourceHeight >= 1) { "sourceHeight debe ser >= 1" }
        require(lineHeightPx >= 1) { "lineHeightPx debe ser >= 1" }
        require(lineCount >= 1) { "lineCount debe ser >= 1" }
        require(screenHeight >= 1) { "screenHeight debe ser >= 1" }
        require(maxExpansionFactor >= 1f) { "maxExpansionFactor debe ser >= 1" }

        val neededHeight = ceil(lineCount * lineHeightPx.toFloat()).toInt()
            .coerceAtLeast(sourceHeight)
        val growthCap = (sourceHeight * maxExpansionFactor).toInt()
            .coerceAtLeast(sourceHeight)
        val lineCap = lineCount.coerceAtMost(MAX_LINES) * lineHeightPx
        // El tope real es el más permisivo entre el factor relativo y el límite
        // de líneas: un bloque de una línea puede crecer hasta MAX_LINES líneas,
        // pero nunca más allá de factor × su altura original.
        val allowedHeight = min(neededHeight, maxOf(growthCap, lineCap))
        val height = min(neededHeight, allowedHeight).coerceIn(1, screenHeight)
        val truncated = neededHeight > height
        var top = sourceTop
        if (top + height > screenHeight) top = (screenHeight - height).coerceAtLeast(0)
        return Placement(top = top, height = height, truncated = truncated)
    }

    /**
     * Clave estable para la vista de un bloque: el mismo texto leído en la
     * misma zona (con tolerancia de [bucketPx]) reutiliza su superposición,
     * y el mismo texto en dos posiciones distintas crea dos vistas distintas.
     * Sin la posición, dos líneas idénticas en pantalla compartían una única
     * vista y una de las dos quedaba sin traducción visible.
     */
    fun blockKey(text: String, top: Int, left: Int, bucketPx: Int = KEY_BUCKET_PX): String {
        val bucket = if (bucketPx <= 0) 1 else bucketPx
        val topBucket = (top / bucket).coerceAtLeast(0)
        val leftBucket = (left / bucket).coerceAtLeast(0)
        return "$text@$topBucket:$leftBucket"
    }
}
