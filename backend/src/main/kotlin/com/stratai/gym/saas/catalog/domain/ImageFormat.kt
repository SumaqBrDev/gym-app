package com.stratai.gym.saas.catalog.domain

/** Recognizes the image types a gallery accepts from the first bytes of a file, so a renamed file is not taken for an image. */
object ImageFormat {
    /** The largest file an exercise image may be, the same limit every exercise media upload has. */
    const val MAX_BYTES: Long = 5L * 1024 * 1024

    /** How many leading bytes [sniff] needs. */
    const val HEADER_BYTES = 12

    private val PNG = intArrayOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val JPEG = intArrayOf(0xFF, 0xD8, 0xFF)
    private val RIFF = "RIFF".toByteArray(Charsets.ISO_8859_1)
    private val WEBP = "WEBP".toByteArray(Charsets.ISO_8859_1)

    /** The MIME type of the image whose first bytes are [head], or null when it is not a PNG, a JPEG or a WebP. */
    fun sniff(head: ByteArray): String? = when {
        startsWith(head, 0, PNG) -> "image/png"
        startsWith(head, 0, JPEG) -> "image/jpeg"
        head.size >= HEADER_BYTES && startsWith(head, 0, RIFF) && startsWith(head, 8, WEBP) -> "image/webp"
        else -> null
    }

    private fun startsWith(bytes: ByteArray, offset: Int, prefix: IntArray): Boolean =
        bytes.size >= offset + prefix.size && prefix.indices.all { (bytes[offset + it].toInt() and 0xFF) == prefix[it] }

    private fun startsWith(bytes: ByteArray, offset: Int, prefix: ByteArray): Boolean =
        bytes.size >= offset + prefix.size && prefix.indices.all { bytes[offset + it] == prefix[it] }
}
