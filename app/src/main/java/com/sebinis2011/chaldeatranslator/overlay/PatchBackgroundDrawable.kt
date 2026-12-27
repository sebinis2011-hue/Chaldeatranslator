package com.sebinis2011.chaldeatranslator.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Background of a Spanish translation view that is larger than the source line.
 *
 * The whole view is filled with a vertical gradient of the sampled panel colours (so the extra room the
 * longer Spanish text needs is opaque and nothing of the game shows through),
 * and the locally reconstructed game pixels of the source line are drawn on top
 * at the top-left corner, where the original text was.
 */
internal class PatchBackgroundDrawable(
    private val patch: Bitmap,
    private val topColor: Int,
    private val bottomColor: Int,
) : Drawable() {
    private val fillPaint = Paint()
    private var shaderHeight = -1
    private val patchPaint = Paint().apply { isFilterBitmap = false }

    override fun draw(canvas: Canvas) {
        // Vertical gradient anchored to the source line (top colour just above the
        // text, bottom colour just below), clamped for the extra room underneath, so
        // the fill continues the reconstructed patch without a seam.
        val patchHeight = patch.height.coerceAtLeast(1)
        if (shaderHeight != patchHeight || fillPaint.shader == null) {
            fillPaint.shader = LinearGradient(
                0f, 0f, 0f, patchHeight.toFloat(),
                topColor or OPAQUE, bottomColor or OPAQUE, Shader.TileMode.CLAMP,
            )
            shaderHeight = patchHeight
        }
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.drawRect(0f, 0f, bounds.width().toFloat(), bounds.height().toFloat(), fillPaint)
        canvas.restore()
        if (!patch.isRecycled) {
            canvas.drawBitmap(patch, bounds.left.toFloat(), bounds.top.toFloat(), patchPaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        patchPaint.alpha = alpha
        fillPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        patchPaint.colorFilter = colorFilter
        fillPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE

    private companion object {
        const val OPAQUE = 0xFF000000.toInt()
    }
}
