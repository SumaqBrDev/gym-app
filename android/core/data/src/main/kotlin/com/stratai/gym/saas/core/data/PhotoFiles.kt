package com.stratai.gym.saas.core.data

import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

/** Picks how much to shrink a picture while decoding it, so a huge picture is never fully decoded. */
object ImageSampling {
    /** The longest side, in pixels, the decoded bitmap may have. */
    const val TARGET_EDGE = 2560

    /** The power-of-two `inSampleSize` that brings the decoded long edge to [target] pixels or under. */
    fun sampleSize(width: Int, height: Int, target: Int = TARGET_EDGE): Int {
        val longest = maxOf(width, height)
        var sample = 1
        while ((longest + sample - 1) / sample > target && sample < MAX_SAMPLE) sample *= 2
        return sample
    }

    private const val MAX_SAMPLE = 1 shl 10
}

/** A temp file owned by [withTempFile] until [handOver] is called. */
class TempFile internal constructor(val file: File) {
    private var handedOver = false

    internal val isHandedOver: Boolean get() = handedOver

    /** The caller takes the file: it is no longer deleted when the block ends. */
    fun handOver(): File {
        handedOver = true
        return file
    }
}

/** Runs [block]; the file is deleted however it ends (failure, cancellation, early return) unless it was handed over. */
internal suspend fun <R> withTempFile(file: File, block: suspend (TempFile) -> R): R {
    val owned = TempFile(file)
    try {
        return block(owned)
    } finally {
        if (!owned.isHandedOver) file.delete()
    }
}

/** Checks [job] before every encode attempt, so a cancelled prepare stops instead of encoding the rest of the ladder. */
internal fun JpegEncoder.cancellableBy(job: Job): JpegEncoder = JpegEncoder { edge, quality ->
    job.ensureActive()
    encode(edge, quality)
}
