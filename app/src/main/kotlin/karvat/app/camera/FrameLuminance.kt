package karvat.app.camera

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.sqrt

/** Mean brightness and contrast (std) of a downsampled in-memory grey grid. Never written to disk. */
data class LuminanceStats(
    val mean: Float,
    val std: Float
)

/**
 * Computes frame brightness and detail from an in-memory [Bitmap] by sampling a small
 * 16x16 grid directly from pixel values (no copy, no allocation, no storage).
 */
object FrameLuminance {

    private const val GRID_SIZE = 16

    fun compute(bitmap: Bitmap): LuminanceStats {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) {
            return LuminanceStats(mean = 0f, std = 0f)
        }

        val cols = minOf(GRID_SIZE, width)
        val rows = minOf(GRID_SIZE, height)
        val count = cols * rows
        var sum = 0.0
        var sumSq = 0.0

        for (r in 0 until rows) {
            val y = ((r + 0.5f) * height / rows).toInt().coerceIn(0, height - 1)
            for (c in 0 until cols) {
                val x = ((c + 0.5f) * width / cols).toInt().coerceIn(0, width - 1)
                val pixel = bitmap.getPixel(x, y)
                val luma = 0.299 * Color.red(pixel) +
                    0.587 * Color.green(pixel) +
                    0.114 * Color.blue(pixel)
                sum += luma
                sumSq += luma * luma
            }
        }

        val mean = sum / count
        val variance = (sumSq / count - mean * mean).coerceAtLeast(0.0)
        return LuminanceStats(
            mean = mean.toFloat(),
            std = sqrt(variance).toFloat()
        )
    }
}
