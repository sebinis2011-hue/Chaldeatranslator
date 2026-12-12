package dev.chaldea.ocr

import android.graphics.Bitmap
import android.os.Build

/**
 * An image supplied to an OCR engine.
 *
 * Chaldea OCR does not take ownership of the input bitmap and does not recycle it.
 * The caller must not mutate or recycle the bitmap until recognition returns.
 */
class OcrInput(
    val bitmap: Bitmap,
) {
    val width: Int
    val height: Int

    init {
        require(!bitmap.isRecycled) { "OCR input bitmap has already been recycled." }
        width = bitmap.width
        height = bitmap.height
        require(width > 0 && height > 0) { "OCR input dimensions must be positive." }
    }

    /**
     * Detects recycling and dimension changes. This cannot lock the bitmap or detect
     * pixel mutations; callers must keep it unchanged and alive during recognition.
     */
    fun requireUsable() {
        check(!bitmap.isRecycled) { "OCR input bitmap was recycled before recognition completed." }
        check(bitmap.width == width && bitmap.height == height) {
            "OCR input bitmap dimensions changed after OcrInput was created."
        }
    }

    /**
     * Acquires a CPU-readable bitmap for engines that access pixels on the CPU.
     *
     * Software inputs are borrowed without copying. Hardware-backed inputs (API 26+)
     * are copied to ARGB_8888. Always close the returned lease; it recycles only a
     * copy created by this method and never recycles the caller-owned input.
     */
    fun acquireCpuBitmap(): CpuBitmapLease {
        requireUsable()
        val isHardware = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        if (!isHardware) return CpuBitmapLease(bitmap, ownsBitmap = false)

        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
            ?: throw OcrException(
                OcrErrorCode.UNSUPPORTED_IMAGE_FORMAT,
                "Hardware bitmap could not be copied into CPU-readable memory.",
            )
        return CpuBitmapLease(copy, ownsBitmap = true)
    }
}
