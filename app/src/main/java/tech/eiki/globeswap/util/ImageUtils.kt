package tech.eiki.globeswap.util

import android.graphics.Bitmap
import android.graphics.Matrix
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ImageUtils {
    /**
     * Höchstmaße des gesendeten Fotos: kurze Seite 1080 px (so breit wie die meisten Bildschirme),
     * lange Seite 1600 px. Zusammen mit Qualität 80 bleibt ein Foto meist deutlich unter 500 KB.
     */
    const val MAX_SHORT_EDGE = 1080
    const val MAX_LONG_EDGE = 1600
    private const val JPEG_QUALITY = 80

    /**
     * Dreht, spiegelt (Frontkamera) und verkleinert das Kamerabild und liefert ein JPEG.
     * Mit [aspect] (Breite/Höhe, z. B. die des Suchers) wird mittig darauf zugeschnitten.
     * Verkleinert wird erst nach dem Zuschnitt, damit auch schmale Formate scharf bleiben.
     */
    fun toJpeg(source: Bitmap, rotationDegrees: Int, mirror: Boolean, aspect: Float = 0f): ByteArray {
        val matrix = Matrix().apply {
            postRotate(rotationDegrees.toFloat())
            if (mirror) postScale(-1f, 1f)
        }
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        val cropped = if (aspect > 0f) centerCrop(rotated, aspect) else rotated
        return encodeJpeg(fitToMaxSize(cropped))
    }

    /** Verkleinert so, dass die kurze Seite höchstens [MAX_SHORT_EDGE] und die lange höchstens [MAX_LONG_EDGE] Pixel hat. */
    fun fitToMaxSize(bitmap: Bitmap): Bitmap {
        val short = min(bitmap.width, bitmap.height)
        val long = max(bitmap.width, bitmap.height)
        val scale = min(1f, min(MAX_SHORT_EDGE.toFloat() / short, MAX_LONG_EDGE.toFloat() / long))
        if (scale >= 1f) return bitmap
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
    }

    /** Schneidet mittig auf das Seitenverhältnis [aspect] (Breite/Höhe) zu. */
    fun centerCrop(bitmap: Bitmap, aspect: Float): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        return if (w.toFloat() / h > aspect) {
            val cw = (h * aspect).roundToInt().coerceIn(1, w)
            Bitmap.createBitmap(bitmap, (w - cw) / 2, 0, cw, h)
        } else {
            val ch = (w / aspect).roundToInt().coerceIn(1, h)
            Bitmap.createBitmap(bitmap, 0, (h - ch) / 2, w, ch)
        }
    }

    fun encodeJpeg(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        out.toByteArray()
    }
}
