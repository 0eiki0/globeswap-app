package tech.eiki.globeswap.util

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Das Foto wird auf das Format des Suchers zugeschnitten. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class CenterCropTest {
    @Test
    fun cropsToViewfinderAspect() {
        val bmp = Bitmap.createBitmap(1200, 1600, Bitmap.Config.ARGB_8888) // 3:4 hochkant
        val tall = ImageUtils.centerCrop(bmp, 9f / 16f)
        assertEquals(1600, tall.height)
        assertEquals(900, tall.width)
        val same = ImageUtils.centerCrop(bmp, 3f / 4f)
        assertEquals(1200, same.width)
        assertEquals(1600, same.height)
    }

    @Test
    fun jpegHasViewfinderAspect() {
        // Sensorbild quer (4:3), um 90° gedreht → hochkant, dann auf 9:16 zugeschnitten
        val sensor = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        val jpeg = ImageUtils.toJpeg(sensor, 90, mirror = false, aspect = 9f / 16f)
        val out = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        assertEquals(1600, out.height)
        assertEquals(900, out.width)
    }

    @Test
    fun jpegIsShrunkAfterCrop() {
        // Kamerabild in der neuen Aufnahmegröße (etwa 3 MP, quer)
        val sensor = Bitmap.createBitmap(2048, 1536, Bitmap.Config.ARGB_8888)
        val normal = ImageUtils.toJpeg(sensor, 90, mirror = false, aspect = 3f / 4f).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        assertEquals(1080, normal.width)
        assertEquals(1440, normal.height)
        // Schmalster Sucher (9:20): lange Seite höchstens 1600
        val tall = ImageUtils.toJpeg(sensor, 90, mirror = false, aspect = 9f / 20f).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        assertEquals(1600, tall.height)
        assertEquals(720, tall.width)
    }

    @Test
    fun jpegHasNoExif() {
        val jpeg = ImageUtils.toJpeg(Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888), 0, mirror = false)
        // EXIF (Standort, Gerät, Zeit) stünde in einem APP1-Block mit der Kennung "Exif"
        assertEquals(false, String(jpeg, Charsets.ISO_8859_1).contains("Exif"))
    }
}
