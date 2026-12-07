package com.stratai.gym.saas.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.media.ExifInterface
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

sealed interface PrepareResult {
    data class Ready(val image: PreparedImage) : PrepareResult

    /** Even the smallest encoding is over the limit. */
    data object TooLarge : PrepareResult

    /** The picker's content could not be read as a picture. */
    data object Unreadable : PrepareResult

    /** The device ran out of memory decoding or encoding it: a picture this big cannot be processed here. */
    data object TooLargeToProcess : PrepareResult
}

/** Turns a picked picture into a JPEG that fits the limit of [UploadPurpose]. */
interface PhotoPreparer {
    /** [source] is the picker's content URI as text. The result file is the caller's to upload and delete. */
    suspend fun prepare(source: String, purpose: UploadPurpose): PrepareResult
}

/**
 * Always re-encodes, so the metadata of the original (location, device) never leaves the phone, and the EXIF rotation
 * is applied to the pixels first. Transparent pictures are flattened on white. Files live in the cache directory only,
 * and files older than an hour left by a killed process are removed. Nothing here logs a URI or a path.
 */
class AndroidPhotoPreparer @Inject constructor(@ApplicationContext private val context: Context) : PhotoPreparer {
    override suspend fun prepare(source: String, purpose: UploadPurpose): PrepareResult = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "uploads").apply { mkdirs() }
        directory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > STALE_MILLIS }?.forEach { it.delete() }
        val job = coroutineContext.job
        // The temp file goes away on every exit, cancellation included, unless the result hands it to the caller.
        withTempFile(File.createTempFile("photo", ".jpg", directory)) { temp ->
            try {
                val oriented = decode(Uri.parse(source)) ?: return@withTempFile PrepareResult.Unreadable
                try {
                    val target = temp.file
                    val encoder = JpegEncoder { edge, quality -> encode(oriented, edge, quality, target) }
                    when (val result = ImageFitter.fit(MediaLimits.maxBytes(purpose), maxOf(oriented.width, oriented.height), encoder.cancellableBy(job))) {
                        is FitResult.Fitted -> PrepareResult.Ready(PreparedImage(temp.handOver(), result.sizeBytes))
                        FitResult.TooLarge -> PrepareResult.TooLarge
                        FitResult.Unreadable -> PrepareResult.Unreadable
                    }
                } finally {
                    oriented.recycle()
                }
            } catch (e: IOException) {
                PrepareResult.Unreadable
            } catch (e: SecurityException) {
                PrepareResult.Unreadable
            } catch (e: OutOfMemoryError) {
                PrepareResult.TooLargeToProcess
            }
        }
    }

    /**
     * Decodes upright with the long edge at [ImageSampling.TARGET_EDGE] or under, whatever the picture's size. Pictures
     * that cannot have transparency (JPEG) decode as RGB_565, half the memory. Null when the content is not a picture.
     */
    private fun decode(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = ImageSampling.sampleSize(bounds.outWidth, bounds.outHeight)
            if (bounds.outMimeType == "image/jpeg") inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val oriented = try {
            val orientation = context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
            matrixFor(orientation)?.let { Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, it, true) } ?: decoded
        } catch (t: Throwable) {
            decoded.recycle()
            throw t
        }
        if (oriented !== decoded) decoded.recycle()
        return oriented
    }

    private fun matrixFor(orientation: Int): Matrix? = Matrix().takeIf {
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> it.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> it.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> it.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> it.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> it.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { it.postRotate(90f); it.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { it.postRotate(270f); it.postScale(-1f, 1f) }
            else -> return null
        }
        true
    }

    /** Writes [source] scaled to [edge] on a white background as JPEG, and returns the file size. No intermediate bitmap is made. */
    private fun encode(source: Bitmap, edge: Int, quality: Int, target: File): Long? {
        val scale = minOf(1f, edge.toFloat() / maxOf(source.width, source.height))
        val width = maxOf(1, (source.width * scale).toInt())
        val height = maxOf(1, (source.height * scale).toInt())
        val flat = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            Canvas(flat).apply {
                drawColor(Color.WHITE)
                drawBitmap(source, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            val written = target.outputStream().use { flat.compress(Bitmap.CompressFormat.JPEG, quality, it) }
            return target.length().takeIf { written }
        } finally {
            flat.recycle()
        }
    }

    private companion object {
        const val STALE_MILLIS = 60L * 60 * 1000
    }
}
