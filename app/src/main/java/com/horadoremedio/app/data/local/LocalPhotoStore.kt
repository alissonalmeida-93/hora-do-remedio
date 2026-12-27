package com.horadoremedio.app.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

/**
 * Stores compressed medication photos in internal app storage so offline
 * AlarmActivity always renders them without relying on volatile HTTP caches.
 */
class LocalPhotoStore(private val context: Context) {

    private val photosDir: File
        get() = File(context.filesDir, "med_photos").apply { if (!exists()) mkdirs() }

    fun fileFor(medicationId: String): File = File(photosDir, "$medicationId.jpg")

    fun saveFromUri(medicationId: String, uri: Uri, maxDimPx: Int = 800, quality: Int = 80): String? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            saveFromBytes(medicationId, bytes, maxDimPx, quality)
        }.getOrNull()
    }

    fun saveFromBytes(medicationId: String, bytes: ByteArray, maxDimPx: Int = 800, quality: Int = 80): String? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            while (max(bounds.outWidth, bounds.outHeight) / sampleSize > maxDimPx * 2) {
                sampleSize *= 2
            }
            val decoded = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sampleSize }
            ) ?: return null

            val scale = maxDimPx.toFloat() / max(decoded.width, decoded.height).toFloat()
            val finalBitmap = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { if (it !== decoded) decoded.recycle() }
            } else {
                decoded
            }

            val dest = fileFor(medicationId)
            FileOutputStream(dest).use { out ->
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            }
            finalBitmap.recycle()
            dest.absolutePath
        }.getOrNull()
    }

    fun readBytes(medicationId: String): ByteArray? {
        val file = fileFor(medicationId)
        return if (file.exists()) file.readBytes() else null
    }

    fun delete(medicationId: String) {
        runCatching { fileFor(medicationId).delete() }
    }
}
