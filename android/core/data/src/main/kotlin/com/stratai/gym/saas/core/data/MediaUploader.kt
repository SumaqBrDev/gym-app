package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.api.MediaApi
import com.stratai.gym.saas.core.network.api.model.CreateMediaUploadRequest
import com.stratai.gym.saas.core.network.api.model.MediaPurpose
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Named
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source

/** A JPEG ready to upload. The uploader deletes [file] when it is done, whatever the outcome. */
class PreparedImage(val file: File, val sizeBytes: Long)

interface MediaUploader {
    /** Announces, uploads and completes. Success carries the media id. [onProgress] goes from 0 to 1 and counts the bytes written to the request sink (buffered by OkHttp), so it can run slightly ahead of the network. */
    suspend fun upload(memberId: String, purpose: UploadPurpose, image: PreparedImage, onProgress: (Float) -> Unit = {}): DataResult<String>
}

/**
 * The bytes go straight to storage with a signed URL: sent through [client], which carries no session interceptor, so
 * no `Authorization` header can leak to the storage host. Cancelling the coroutine cancels the transfer. Nothing here logs.
 */
class HttpMediaUploader @Inject constructor(
    private val api: MediaApi,
    @Named("upload") private val client: OkHttpClient,
    private val membership: MembershipStatus,
) : MediaUploader {
    override suspend fun upload(memberId: String, purpose: UploadPurpose, image: PreparedImage, onProgress: (Float) -> Unit): DataResult<String> =
        try {
            withContext(Dispatchers.IO) { run(memberId, purpose, image, onProgress) }
        } finally {
            image.file.delete()
        }

    private suspend fun run(memberId: String, purpose: UploadPurpose, image: PreparedImage, onProgress: (Float) -> Unit): DataResult<String> {
        val request = CreateMediaUploadRequest(purpose.toApi(), MediaLimits.UPLOAD_TYPE, image.sizeBytes)
        val announced = membership.send(memberId, write = true) { api.createMediaUpload(request) }.require { it }
        val upload = when (announced) {
            is DataResult.Failure -> return announced
            is DataResult.Success -> announced.value
        }
        put(upload.uploadUrl.toString(), upload.headers, image, onProgress)?.let { return DataResult.Failure(it) }
        return when (val done = membership.send(memberId, write = true) { api.completeMediaUpload(upload.id) }.require { it.id }) {
            is DataResult.Failure -> done
            is DataResult.Success -> DataResult.Success(done.value.toString())
        }
    }

    /** Sends exactly the signed [headers] and nothing else of ours. Null means the object is stored. */
    private suspend fun put(url: String, headers: Map<String, String>, image: PreparedImage, onProgress: (Float) -> Unit): FailureReason? {
        val request = Request.Builder().url(url).put(FileBody(image, onProgress)).apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                // A transport failure arrives here, never as a throw from the call, so no try/catch is needed around it.
                override fun onFailure(call: Call, e: IOException) = continuation.resume(FailureReason.NETWORK)

                override fun onResponse(call: Call, response: Response) {
                    val status = response.use { it.code }
                    continuation.resume(
                        when {
                            status in 200..299 -> null
                            status == 403 -> FailureReason.UPLOAD_LINK_EXPIRED
                            status == 413 -> FailureReason.PAYLOAD_TOO_LARGE
                            status == 400 -> FailureReason.BAD_REQUEST
                            status >= 500 -> FailureReason.SERVER
                            else -> FailureReason.OTHER
                        },
                    )
                }
            })
        }
    }
}

/** The file as a request body without a content type: the signed `Content-Type` header is the only one sent. */
private class FileBody(private val image: PreparedImage, private val onProgress: (Float) -> Unit) : RequestBody() {
    override fun contentType(): MediaType? = null

    override fun contentLength(): Long = image.sizeBytes

    override fun writeTo(sink: BufferedSink) {
        image.file.source().use { source ->
            var written = 0L
            while (written < image.sizeBytes) {
                val step = minOf(CHUNK, image.sizeBytes - written)
                sink.write(source, step) // an EOFException (an IOException) when the file is shorter than announced
                written += step
                onProgress(written.toFloat() / image.sizeBytes)
            }
        }
    }

    private companion object {
        const val CHUNK = 64L * 1024
    }
}

private fun UploadPurpose.toApi() = when (this) {
    UploadPurpose.PROGRESS_PHOTO -> MediaPurpose.PROGRESS_PHOTO
    UploadPurpose.AVATAR -> MediaPurpose.AVATAR
}
