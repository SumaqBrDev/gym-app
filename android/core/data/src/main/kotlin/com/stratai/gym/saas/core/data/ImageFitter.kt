package com.stratai.gym.saas.core.data

enum class UploadPurpose { PROGRESS_PHOTO, AVATAR }

/** The upload rules of the backend (`MediaRules`): image types and the size limit of each purpose. */
object MediaLimits {
    private const val MIB = 1024L * 1024
    private val TYPES = setOf("image/jpeg", "image/png", "image/webp")

    /** Every picture is re-encoded to this type before it is sent. */
    const val UPLOAD_TYPE = "image/jpeg"

    fun maxBytes(purpose: UploadPurpose): Long = when (purpose) {
        UploadPurpose.PROGRESS_PHOTO -> 8 * MIB
        UploadPurpose.AVATAR -> 5 * MIB
    }

    /** [contentType] when the backend accepts it for photos and avatars, else null. */
    fun allowedType(contentType: String): String? = contentType.takeIf { it in TYPES }
}

/** Writes the picture scaled to [edge] pixels on its longest side at JPEG [quality], and returns the file size, or null when it cannot. */
fun interface JpegEncoder {
    fun encode(edge: Int, quality: Int): Long?
}

sealed interface FitResult {
    /** The last encode produced this file and it fits. */
    data class Fitted(val edge: Int, val quality: Int, val sizeBytes: Long) : FitResult

    data object TooLarge : FitResult

    data object Unreadable : FitResult
}

/** Tries smaller encodings until one fits the limit: quality first, then size. A picture is never enlarged. */
object ImageFitter {
    private val EDGES = listOf(2560, 1920, 1280, 1024)
    private val QUALITIES = listOf(90, 80, 70, 55)

    fun fit(maxBytes: Long, longestEdge: Int, encoder: JpegEncoder): FitResult {
        val edges = EDGES.map { minOf(it, longestEdge) }.distinct()
        for (edge in edges) {
            for (quality in QUALITIES) {
                val size = encoder.encode(edge, quality) ?: return FitResult.Unreadable
                if (size <= maxBytes) return FitResult.Fitted(edge, quality, size)
            }
        }
        return FitResult.TooLarge
    }
}
