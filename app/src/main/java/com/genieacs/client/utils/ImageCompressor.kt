package com.genieacs.client.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/**
 * ImageCompressor Utility
 * Optimizes field photos taken from Camera or Gallery:
 * - Downscales resolution (max 1280x1280) preserving aspect ratio
 * - Corrects EXIF camera orientation
 * - Compresses to JPEG 80% quality (reduces 8MB images to ~200-300KB)
 * - Retains high legibility of ONT Serial Numbers, ODP Ports, and OPM meter readings
 */
object ImageCompressor {

    private const val MAX_DIMENSION = 1280
    private const val JPEG_QUALITY = 80

    fun compressUriToBytes(context: Context, imageUri: Uri): ByteArray {
        val cr = context.contentResolver
        var inputStream: InputStream? = null
        try {
            // 1. Decode bounds only
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            inputStream = cr.openInputStream(imageUri)
            BitmapFactory.decodeStream(inputStream, null, options)
            inputStream?.close()

            // 2. Compute sample size
            options.inSampleSize = calculateInSampleSize(options, MAX_DIMENSION, MAX_DIMENSION)
            options.inJustDecodeBounds = false

            // 3. Decode scaled bitmap
            inputStream = cr.openInputStream(imageUri)
            val decodedBitmap = BitmapFactory.decodeStream(inputStream, null, options)
            inputStream?.close()

            if (decodedBitmap == null) {
                return ByteArray(0)
            }

            // 4. Correct EXIF orientation
            val rotatedBitmap = try {
                cr.openInputStream(imageUri)?.use { exifInput ->
                    val exif = ExifInterface(exifInput)
                    val orientation = exif.getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                    rotateBitmap(decodedBitmap, orientation)
                } ?: decodedBitmap
            } catch (_: Exception) {
                decodedBitmap
            }

            // 5. Compress to JPEG 80%
            val outputStream = ByteArrayOutputStream()
            rotatedBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, outputStream)
            val bytes = outputStream.toByteArray()

            if (rotatedBitmap != decodedBitmap) {
                decodedBitmap.recycle()
            }
            rotatedBitmap.recycle()

            return bytes
        } catch (e: Exception) {
            e.printStackTrace()
            // Fallback: return raw bytes if available
            return try {
                cr.openInputStream(imageUri)?.use { it.readBytes() } ?: ByteArray(0)
            } catch (_: Exception) {
                ByteArray(0)
            }
        } finally {
            try {
                inputStream?.close()
            } catch (_: Exception) {}
        }
    }

    fun compressFileToBytes(file: File): ByteArray {
        return try {
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(file.absolutePath, options)

            options.inSampleSize = calculateInSampleSize(options, MAX_DIMENSION, MAX_DIMENSION)
            options.inJustDecodeBounds = false

            val decodedBitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: return ByteArray(0)

            val exif = ExifInterface(file.absolutePath)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            val rotated = rotateBitmap(decodedBitmap, orientation)

            val outputStream = ByteArrayOutputStream()
            rotated.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, outputStream)
            val bytes = outputStream.toByteArray()

            if (rotated != decodedBitmap) {
                decodedBitmap.recycle()
            }
            rotated.recycle()

            bytes
        } catch (e: Exception) {
            e.printStackTrace()
            try { file.readBytes() } catch (_: Exception) { ByteArray(0) }
        }
    }

    private fun calculateInSampleSize(
        options: BitmapFactory.Options,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1

        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2

            while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun rotateBitmap(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return try {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            rotated
        } catch (e: OutOfMemoryError) {
            bitmap
        }
    }
}
