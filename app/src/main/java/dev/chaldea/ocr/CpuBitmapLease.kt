package dev.chaldea.ocr

import android.graphics.Bitmap

/**
 * Scoped access to a CPU-readable bitmap.
 *
 * Software inputs are borrowed. Hardware inputs are copied and the owned copy is
 * recycled when the lease is closed.
 */
class CpuBitmapLease internal constructor(
    val bitmap: Bitmap,
    private val ownsBitmap: Boolean,
) : AutoCloseable {
    override fun close() {
        if (ownsBitmap && !bitmap.isRecycled) bitmap.recycle()
    }
}
