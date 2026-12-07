package com.stratai.gym.saas.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageFitterTest {
    /** Pretends a photo whose encoded size grows with the longest edge and the quality. */
    private fun encoder(log: MutableList<Pair<Int, Int>> = mutableListOf()) = JpegEncoder { edge, quality ->
        log += edge to quality
        edge.toLong() * quality
    }

    @Test
    fun `the first attempt that fits is used and nothing smaller is tried`() {
        val log = mutableListOf<Pair<Int, Int>>()
        val fit = ImageFitter.fit(maxBytes = 1_000_000, longestEdge = 4000, encoder = encoder(log))
        assertEquals(1, log.size)
        assertEquals(FitResult.Fitted(edge = 2560, quality = 90, sizeBytes = 2560L * 90), fit)
    }

    @Test
    fun `it steps down in quality then in size until the file fits`() {
        val log = mutableListOf<Pair<Int, Int>>()
        val fit = ImageFitter.fit(maxBytes = 100_000, longestEdge = 4000, encoder = encoder(log)) as FitResult.Fitted
        assertEquals(true, fit.sizeBytes <= 100_000)
        assertEquals(log.last(), fit.edge to fit.quality)
        assertEquals(log.size, log.toSet().size)
    }

    @Test
    fun `a small picture is never enlarged`() {
        val log = mutableListOf<Pair<Int, Int>>()
        ImageFitter.fit(maxBytes = 1_000_000, longestEdge = 800, encoder = encoder(log))
        assertEquals(800, log.first().first)
    }

    @Test
    fun `nothing fits is reported instead of sending a file the server refuses`() {
        assertEquals(FitResult.TooLarge, ImageFitter.fit(maxBytes = 10, longestEdge = 4000, encoder = encoder()))
    }

    @Test
    fun `an encoder that fails is reported as unreadable`() {
        assertEquals(FitResult.Unreadable, ImageFitter.fit(maxBytes = 1_000_000, longestEdge = 4000, encoder = JpegEncoder { _, _ -> null }))
    }

    @Test
    fun `limits mirror the backend`() {
        assertEquals(8L * 1024 * 1024, MediaLimits.maxBytes(UploadPurpose.PROGRESS_PHOTO))
        assertEquals(5L * 1024 * 1024, MediaLimits.maxBytes(UploadPurpose.AVATAR))
        assertEquals("image/jpeg", MediaLimits.UPLOAD_TYPE)
        assertNull(MediaLimits.allowedType("image/gif"))
        assertEquals("image/webp", MediaLimits.allowedType("image/webp"))
    }
}
