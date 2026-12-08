package com.stratai.gym.saas.catalog.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImageFormatTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private val png = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0)
    private val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0, 0, 0, 0, 0, 0, 0)
    private val webp = "RIFF....WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)

    @Test
    fun `png, jpeg and webp are recognized by their first bytes`() {
        assertEquals("image/png", ImageFormat.sniff(png))
        assertEquals("image/jpeg", ImageFormat.sniff(jpeg))
        assertEquals("image/webp", ImageFormat.sniff(webp))
    }

    @Test
    fun `anything else is not an image the gallery accepts`() {
        assertNull(ImageFormat.sniff("GIF89a......".toByteArray()), "gif")
        assertNull(ImageFormat.sniff("<html><body>".toByteArray()), "text renamed to .png")
        assertNull(ImageFormat.sniff("RIFF....WAVEfmt ".toByteArray(Charsets.ISO_8859_1)), "a RIFF that is not WebP")
        assertNull(ImageFormat.sniff(ByteArray(0)))
        assertNull(ImageFormat.sniff(bytes(0x89, 0x50)), "a truncated header")
    }
}
