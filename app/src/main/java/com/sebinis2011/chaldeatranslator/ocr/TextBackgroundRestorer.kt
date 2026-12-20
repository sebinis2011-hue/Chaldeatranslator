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
 * A high-frequency edge mask targets glyph strokes and their outlines. Telea
 * inpainting then samples nearby pixels to reconstruct the local background.
 * The original crop is returned if OpenCV cannot process a frame.
 */
object TextBackgroundRestorer {
    fun restore(source: Bitmap, bounds: Rect): Bitmap {
        val left = bounds.left.coerceIn(0, source.width - 1)
        val top = bounds.top.coerceIn(0, source.height - 1)
        val right = bounds.right.coerceIn(left + 1, source.width)
        val bottom = bounds.bottom.coerceIn(top + 1, source.height)
        val crop = Bitmap.createBitmap(source, left, top, right - left, bottom - top)
        if (crop.width < 5 || crop.height < 5) return crop

        // FGO dialogue panels are usually nearly flat. In that case a median
        // border clean plate fully removes every source glyph; Telea alone can
        // leave antialiased Japanese strokes when OCR bounds are fragmented.
        val sourcePixels = IntArray(crop.width * crop.height)
        crop.getPixels(sourcePixels, 0, crop.width, 0, 0, crop.width, crop.height)
        val ring = (minOf(crop.width, crop.height) / 6).coerceIn(2, 6)
        val estimate = BackgroundPatchEstimator.estimate(sourcePixels, crop.width, crop.height, ring)
        if (estimate != null && estimate.meanAbsoluteDeviation <= 18) {
            return Bitmap.createBitmap(crop.width, crop.height, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(estimate.color)
                crop.recycle()
            }
        }

        val rgba = Mat()
        val gray = Mat()
        val rgb = Mat()
        val blurred = Mat()
        val detail = Mat()
        val mask = Mat()
        var kernel = Mat()
        val restored = Mat()
        return try {
            Utils.bitmapToMat(crop, rgba)
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.GaussianBlur(gray, blurred, Size(0.0, 0.0), 2.2)
            Core.absdiff(gray, blurred, detail)
            Imgproc.threshold(detail, mask, 8.0, 255.0, Imgproc.THRESH_BINARY)
            // Expand antialiased glyph edges so outlines are removed as well.
            kernel.release()
            kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0))
            Imgproc.dilate(mask, mask, kernel, org.opencv.core.Point(-1.0, -1.0), 3)
            // OpenCV inpaint accepts 8-bit single- or three-channel input.
            Photo.inpaint(rgb, mask, restored, 3.0, Photo.INPAINT_TELEA)
            val output = Bitmap.createBitmap(crop.width, crop.height, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(restored, output)
            crop.recycle()
            output
        } catch (_: Throwable) {
            crop
        } finally {
            rgba.release()
            gray.release()
            rgb.release()
            blurred.release()
            detail.release()
            mask.release()
            kernel.release()
            restored.release()
        }
    }
}
