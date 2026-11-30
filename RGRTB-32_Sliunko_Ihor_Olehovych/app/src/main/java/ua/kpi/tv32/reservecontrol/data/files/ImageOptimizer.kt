package ua.kpi.tv32.reservecontrol.data.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Зменшення фотографій перед збереженням: понижене декодування, поворот за EXIF, обмеження сторони, JPEG 85 %. */
object ImageOptimizer {
    private const val MAX_SIDE = 2048
    private const val QUALITY = 85

    /** Найбільший степінь двійки, після ділення на який довша сторона ще не менша за [target]. */
    fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        while (max(width, height) / (sample * 2) >= target) sample *= 2
        return sample
    }

    /** Розмір зі збереженням пропорцій, щоб довша сторона не перевищувала [maxSide]. */
    fun fit(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
        val longest = max(width, height)
        if (longest <= maxSide) return width to height
        val k = maxSide.toDouble() / longest
        return (width * k).roundToInt().coerceAtLeast(1) to (height * k).roundToInt().coerceAtLeast(1)
    }

    /** Повертає стиснене фото або null, якщо вміст не є зображенням. */
    fun optimize(source: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
        if (bounds.outWidth <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE) }
        val decoded = BitmapFactory.decodeByteArray(source, 0, source.size, options) ?: return null
        val bitmap = scaled(rotated(decoded, rotation(source)), MAX_SIDE)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
    }

    /** Мініатюра з файлу без завантаження повного кадру в пам'ять. */
    fun thumbnail(file: File, side: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, side) }
        return BitmapFactory.decodeFile(file.path, options)?.let { scaled(it, side) }
    }

    private fun scaled(bitmap: Bitmap, side: Int): Bitmap {
        val (w, h) = fit(bitmap.width, bitmap.height, side)
        return if (w == bitmap.width && h == bitmap.height) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    private fun rotation(bytes: ByteArray): Int = try {
        ExifInterface(bytes.inputStream()).rotationDegrees
    } catch (e: java.io.IOException) {
        0
    }

    private fun rotated(bitmap: Bitmap, degrees: Int): Bitmap =
        if (degrees == 0) bitmap else Bitmap.createBitmap(
            bitmap,
            0,
            0,
            bitmap.width,
            bitmap.height,
            Matrix().apply { postRotate(degrees.toFloat()) },
            true,
        )
}
