package com.sebinis2011.chaldeatranslator.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.photo.Photo
import org.opencv.imgproc.Imgproc

/**
 * Restores only the OCR text patch, never the whole dialogue panel.
 *
 * A high-frequency edge mask targets glyph strokes and their outlines. The mask
 * is derived with Otsu plus a fixed low-contrast floor so faint panel text is
 * removed as well as bright white text. Telea inpainting then samples nearby
 * pixels to reconstruct the local background.
 *
 * If OpenCV is unavailable or a frame cannot be processed, a flat fill of the
 * sampled dialogue color is returned instead of the original crop: the source
 * Japanese/English glyphs must never bleed through the Spanish translation.
 */
object TextBackgroundRestorer {
    fun restore(source: Bitmap, bounds: Rect, fallbackColor: Int = 0xFF1B2432.toInt()): Bitmap {
        val left = bounds.left.coerceIn(0, source.width - 1)
        val top = bounds.top.coerceIn(0, source.height - 1)
        val right = bounds.right.coerceIn(left + 1, source.width)
        val bottom = bounds.bottom.coerceIn(top + 1, source.height)
        val width = right - left
        val height = bottom - top
        if (width < 5 || height < 5) return solid(width, height, fallbackColor)
        val crop = Bitmap.createBitmap(source, left, top, width, height)

        val rgba = Mat()
        val gray = Mat()
        val rgb = Mat()
        val blurred = Mat()
        val detail = Mat()
        val otsu = Mat()
        val floor = Mat()
        val mask = Mat()
        var kernel = Mat()
        val restored = Mat()
        return try {
            Utils.bitmapToMat(crop, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.GaussianBlur(gray, blurred, Size(0.0, 0.0), 2.2)
            Core.absdiff(gray, blurred, detail)
            // Otsu adapts to the patch contrast, while the fixed floor guarantees
            // that low-contrast strokes are still marked for inpainting.
            Imgproc.threshold(detail, otsu, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
            Imgproc.threshold(detail, floor, 8.0, 255.0, Imgproc.THRESH_BINARY)
            Core.bitwise_or(otsu, floor, mask)
            // Expand antialiased glyph edges so outlines are removed as well.
            kernel.release()
            kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0))
            Imgproc.dilate(mask, mask, kernel, org.opencv.core.Point(-1.0, -1.0), 2)
            // Scale the sampling radius with the text size: small captions need a
            // tight radius, large dialogue glyphs need a wider neighborhood.
            val radius = (height / 6.0).coerceIn(3.0, 11.0)
            // OpenCV inpaint accepts 8-bit single- or three-channel input.
            Photo.inpaint(rgb, mask, restored, radius, Photo.INPAINT_TELEA)
            val output = Bitmap.createBitmap(crop.width, crop.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(restored, output)
            crop.recycle()
            output
        } catch (_: Throwable) {
            // Never fall back to the text-bearing crop: it would leave the
            // Japanese/English visible underneath the translated overlay.
            crop.recycle()
            solid(width, height, fallbackColor)
        } finally {
            rgba.release()
            gray.release()
            rgb.release()
            blurred.release()
            detail.release()
            otsu.release()
            floor.release()
            mask.release()
            kernel.release()
            restored.release()
        }
    }

    private fun solid(width: Int, height: Int, color: Int): Bitmap =
        Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            .apply { eraseColor(color) }
}
