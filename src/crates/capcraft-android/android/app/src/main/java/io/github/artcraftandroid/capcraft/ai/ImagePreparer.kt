package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Pure format/size gate shared between Android image encoding and unit tests.
 */
object ImageUploadPolicy {
    val SUPPORTED_MIMES = setOf("image/jpeg", "image/jpg", "image/png", "image/webp")
    const val MAX_SOURCE_BYTES = 20L * 1024 * 1024 // 20 MB input safety cap
    const val MAX_ENCODED_BYTES = 450 * 1024 // ~450 KB JPEG payload keeps RAM & bandwidth low
    const val MAX_EDGE_PX = 1024

    fun validateMimeAndSize(mimeType: String?, sizeBytes: Long) {
        val clean = mimeType?.lowercase()?.trim().orEmpty()
        if (clean !in SUPPORTED_MIMES) {
            throw AiException(
                AiErrorKind.BAD_IMAGE,
                "Unsupported image format '${clean.ifBlank { "unknown" }}'. Please select a JPEG, PNG, or WebP photo.",
            )
        }
        if (sizeBytes <= 0L) {
            throw AiException(AiErrorKind.BAD_IMAGE, "Selected image appears to be empty.")
        }
        if (sizeBytes > MAX_SOURCE_BYTES) {
            throw AiException(AiErrorKind.BAD_IMAGE, "Selected image is larger than 20 MB. Please choose a smaller photo.")
        }
    }

    fun computeSampleSize(width: Int, height: Int, maxEdge: Int = MAX_EDGE_PX): Int {
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / (sample * 2) >= maxEdge) {
            sample *= 2
        }
        return sample
    }
}

/**
 * Safely loads, downscales, strips metadata/EXIF orientation, compresses to JPEG, base64-encodes,
 * and deletes temporary staging files immediately after encoding.
 */
object ImagePreparer {
    fun prepareFromUri(context: Context, uri: Uri): AiImageAttachment {
        val mime = context.contentResolver.getType(uri)
        val tempFile = File(context.cacheDir, "ai-ref-${System.currentTimeMillis()}.tmp")
        try {
            var copied = 0L
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        copied += n
                        if (copied > ImageUploadPolicy.MAX_SOURCE_BYTES) {
                            throw AiException(AiErrorKind.BAD_IMAGE, "Image exceeds 20 MB safety limit.")
                        }
                        output.write(buf, 0, n)
                    }
                }
            } ?: throw AiException(AiErrorKind.BAD_IMAGE, "Could not open the selected image.")

            ImageUploadPolicy.validateMimeAndSize(mime, copied)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tempFile.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                throw AiException(AiErrorKind.BAD_IMAGE, "Selected file is not a readable image.")
            }

            val sample = ImageUploadPolicy.computeSampleSize(bounds.outWidth, bounds.outHeight)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565 // 2x lower RAM footprint on 6 GB devices
            }
            var bitmap = BitmapFactory.decodeFile(tempFile.absolutePath, decodeOpts)
                ?: throw AiException(AiErrorKind.BAD_IMAGE, "Failed to decode image into memory.")

            try {
                bitmap = applyExifRotation(tempFile, bitmap)
                bitmap = scaleToMaxEdge(bitmap, ImageUploadPolicy.MAX_EDGE_PX)
                val out = ByteArrayOutputStream()
                var quality = 82
                while (true) {
                    out.reset()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    if (out.size() <= ImageUploadPolicy.MAX_ENCODED_BYTES || quality <= 50) break
                    quality -= 10
                }
                val bytes = out.toByteArray()
                val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                return AiImageAttachment(
                    mimeType = "image/jpeg",
                    base64Data = encoded,
                    width = bitmap.width,
                    height = bitmap.height,
                    sizeBytes = bytes.size.toLong(),
                )
            } finally {
                bitmap.recycle()
            }
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private fun applyExifRotation(file: File, src: Bitmap): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return src
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (rotated !== src) src.recycle()
        return rotated
    }

    private fun scaleToMaxEdge(src: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (longest <= maxEdge) return src
        val factor = maxEdge.toFloat() / longest.toFloat()
        val w = (src.width * factor).toInt().coerceAtLeast(1)
        val h = (src.height * factor).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        if (scaled !== src) src.recycle()
        return scaled
    }
}
