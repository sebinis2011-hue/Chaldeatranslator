package com.sebinis2011.chaldeatranslator.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/**
 * Background of a Spanish translation view that is larger than the source line.
 *
 * The whole view is filled with the sampled panel colour (so the extra room the
 * longer Spanish text needs is opaque and nothing of the game shows through),
 * and the locally reconstructed game pixels of the source line are drawn on top
 * at the top-left corner, where the original text was.
 */
internal class PatchBackgroundDrawable(
    private val patch: Bitmap,
    fillColor: Int,
) : Drawable() {
    private val fillPaint = Paint().apply { color = fillColor or OPAQUE }
    private val patchPaint = Paint().apply { isFilterBitmap = false }

    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, fillPaint)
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
