package com.example.myapplication.pw23.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Результат оптимізації фото перед збереженням. */
data class OptimizedImage(val bytes: ByteArray, val width: Int, val height: Int, val format: Bitmap.CompressFormat)

/**
 * Оптимізація розміру фотографій:
 * декодування з пониженою роздільною здатністю (inSampleSize, без завантаження повного кадру в пам'ять),
 * поворот за EXIF-орієнтацією камери, обмеження довшої сторони до [MAX_SIDE] і стиснення JPEG 85 %.
 */
object ImageOptimizer {
    const val MAX_SIDE = 2048
    const val QUALITY = 85

    /** Найбільший степінь двійки, після ділення на який довша сторона ще не менша за [reqMax] (параметр inSampleSize). */
    fun sampleSize(width: Int, height: Int, reqMax: Int): Int {
        var sample = 1
        while (max(width, height) / (sample * 2) >= reqMax) sample *= 2
        return sample
    }

    /** Розмір після масштабування із збереженням пропорцій так, щоб довша сторона ≤ [maxSide]. */
    fun fit(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
        val longest = max(width, height)
        if (longest <= maxSide) return width to height
        val k = maxSide.toDouble() / longest
        return (width * k).roundToInt().coerceAtLeast(1) to (height * k).roundToInt().coerceAtLeast(1)
    }

    fun optimize(source: ByteArray, keepPng: Boolean): OptimizedImage {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
        require(bounds.outWidth > 0) { "не вдалося розпізнати зображення" }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_SIDE) }
        var bitmap = BitmapFactory.decodeByteArray(source, 0, source.size, options) ?: error("пошкоджене зображення")
        bitmap = bitmap.rotated(exifRotation(source))
        val (w, h) = fit(bitmap.width, bitmap.height, MAX_SIDE)
        if (w != bitmap.width) bitmap = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val format = if (keepPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val out = ByteArrayOutputStream()
        bitmap.compress(format, QUALITY, out)
        return OptimizedImage(out.toByteArray(), bitmap.width, bitmap.height, format)
    }

    /** Мініатюра з файлу: читається лише потрібна роздільна здатність. */
    fun thumbnail(file: File, sizePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, sizePx) }
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return null
        val (w, h) = fit(bitmap.width, bitmap.height, sizePx)
        return if (w == bitmap.width) bitmap else Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    private fun exifRotation(bytes: ByteArray): Int = try {
        when (ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: Exception) {
        0
    }

    private fun Bitmap.rotated(degrees: Int): Bitmap =
        if (degrees == 0) this else Bitmap.createBitmap(this, 0, 0, width, height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
}
