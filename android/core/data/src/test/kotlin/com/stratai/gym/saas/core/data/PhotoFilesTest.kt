package com.stratai.gym.saas.core.data

import java.nio.file.Files
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoFilesTest {
    private fun file() = Files.createTempFile("prepare-test", ".jpg").toFile().also { it.writeBytes(ByteArray(8)) }

    @Test
    fun `the sample size brings the decoded long edge to the target or under`() {
        assertEquals(1, ImageSampling.sampleSize(1000, 800))
        assertEquals(1, ImageSampling.sampleSize(2560, 1920))
        assertEquals(2, ImageSampling.sampleSize(2561, 100))
        assertEquals(2, ImageSampling.sampleSize(4000, 3000))
        assertEquals(4, ImageSampling.sampleSize(3000, 9000))
        assertEquals(8, ImageSampling.sampleSize(12000, 9000))
        assertEquals(32, ImageSampling.sampleSize(65000, 1000))
    }

    @Test
    fun `the decoded edge never exceeds the target for any size`() {
        listOf(1, 2559, 2560, 2561, 5119, 5120, 5121, 10_000, 48_000).forEach { edge ->
            val sample = ImageSampling.sampleSize(edge, 10)
            assertTrue("edge $edge sample $sample", (edge + sample - 1) / sample <= ImageSampling.TARGET_EDGE)
        }
    }

    @Test
    fun `a degenerate size decodes whole`() {
        assertEquals(1, ImageSampling.sampleSize(0, 0))
    }

    @Test
    fun `a cancelled prepare removes its temp file`() = runTest {
        val target = file()
        val started = launch(start = CoroutineStart.UNDISPATCHED) {
            withTempFile(target) { awaitCancellation() }
        }
        assertTrue(target.exists())

        started.cancel()
        started.join()

        assertFalse(target.exists())
    }

    @Test
    fun `a file handed over survives`() = runTest {
        val target = file()
        val handed = withTempFile(target) { temp -> temp.handOver() }
        assertTrue(handed.exists())
        handed.delete()
    }

    @Test
    fun `a failure that is not a hand over removes the file`() = runTest {
        val target = file()
        runCatching { withTempFile(target) { error("boom") } }
        assertFalse(target.exists())
    }

    @Test
    fun `cancellation is noticed between encode attempts`() = runTest {
        val target = file()
        var attempts = 0
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            val own = coroutineContext.job
            val encoder = JpegEncoder { _, _ ->
                attempts++
                own.cancel()
                MediaLimits.maxBytes(UploadPurpose.AVATAR) + 1
            }
            withTempFile(target) { ImageFitter.fit(MediaLimits.maxBytes(UploadPurpose.AVATAR), 4000, encoder.cancellableBy(own)) }
        }
        job.join()

        assertEquals(1, attempts)
        assertFalse(target.exists())
    }
}
