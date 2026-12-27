package com.horadoremedio.app.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayInputStream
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
            val orientation = runCatching {
                ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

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
            val scaledBitmap = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { if (it !== decoded) decoded.recycle() }
            } else {
                decoded
            }

            val finalBitmap = applyExifOrientation(scaledBitmap, orientation)

            val dest = fileFor(medicationId)
            val tmp = File(photosDir, "$medicationId.tmp")
            FileOutputStream(tmp).use { out ->
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            finalBitmap.recycle()
            dest.absolutePath
        }.getOrNull()
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return runCatching {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        }.getOrDefault(bitmap)
    }

    fun readBytes(medicationId: String): ByteArray? {
        val file = fileFor(medicationId)
        return if (file.exists()) file.readBytes() else null
    }

    fun delete(medicationId: String) {
        runCatching { fileFor(medicationId).delete() }
    }
}
