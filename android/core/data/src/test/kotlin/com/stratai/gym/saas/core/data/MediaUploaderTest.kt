package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.di.NetworkModule
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.TokenProvider
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MediaUploaderTest {
    private val server = MockWebServer()
    private val membership = MembershipStatus()
    private val member = "3f2b8c1e-0000-4000-8000-000000000001"
    private val id = "3f2b8c1e-0000-4000-8000-0000000000a1"
    private val bytes = ByteArray(300_000) { (it % 251).toByte() }
    private lateinit var file: File

    @Before
    fun start() {
        server.start()
        file = Files.createTempFile("upload", ".jpg").toFile().also { it.writeBytes(bytes) }
    }

    @After
    fun stop() {
        server.close()
        file.delete()
    }

    private fun uploader(): MediaUploader {
        val client = NetworkModule.okHttpClient(TokenProvider { "tok" }, SessionEvents())
        val api = NetworkModule.mediaApi(NetworkModule.apiClient(server.url("/").toString(), client))
        return HttpMediaUploader(api, NetworkModule.uploadClient(), membership)
    }

    private fun json(code: Int, body: String) = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun created() = json(201, """{"id":"$id","uploadUrl":"${server.url("/bucket/object?X-Sig=abc")}","expiresAt":"2026-12-05T10:10:00Z","headers":{"Content-Type":"image/jpeg","x-amz-meta-a":"b"}}""")

    private fun completed() = json(200, """{"id":"$id","purpose":"PROGRESS_PHOTO","status":"READY","contentType":"image/jpeg","sizeBytes":300000}""")

    @Test
    fun `announces then puts the bytes with exactly the returned headers and no authorization then completes`() = runTest {
        server.enqueue(created())
        server.enqueue(MockResponse.Builder().code(200).build())
        server.enqueue(completed())
        val progress = mutableListOf<Float>()

        val result = uploader().upload(member, UploadPurpose.PROGRESS_PHOTO, PreparedImage(file, bytes.size.toLong())) { progress += it }

        assertEquals(DataResult.Success(id), result)
        val create = server.takeRequest()
        assertEquals("/media/uploads", create.url.encodedPath)
        assertEquals("Bearer tok", create.headers["Authorization"])
        assertEquals("""{"purpose":"PROGRESS_PHOTO","contentType":"image/jpeg","sizeBytes":300000}""", create.body!!.utf8())
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/bucket/object", put.url.encodedPath)
        assertEquals("abc", put.url.queryParameter("X-Sig"))
        assertNull(put.headers["Authorization"])
        assertEquals("image/jpeg", put.headers["Content-Type"])
        assertEquals("b", put.headers["x-amz-meta-a"])
        assertEquals(bytes.toList(), put.body!!.toByteArray().toList())
        assertEquals("/media/uploads/$id:complete", server.takeRequest().url.encodedPath)
        assertEquals(1f, progress.last(), 0f)
        assertEquals(progress.sorted(), progress)
        assertTrue(progress.size > 1)
    }

    @Test
    fun `the temporary file is deleted whatever happens`() = runTest {
        server.enqueue(problem(429, "TOO_MANY_PENDING_UPLOADS"))
        uploader().upload(member, UploadPurpose.AVATAR, PreparedImage(file, bytes.size.toLong())) {}
        assertFalse(file.exists())
    }

    @Test
    fun `too many pending uploads is told apart`() = runTest {
        server.enqueue(problem(429, "TOO_MANY_PENDING_UPLOADS"))
        val result = uploader().upload(member, UploadPurpose.AVATAR, PreparedImage(file, 10))
        assertEquals(DataResult.Failure(FailureReason.TOO_MANY_PENDING_UPLOADS), result)
    }

    @Test
    fun `a refused announcement because of the membership marks it expired`() = runTest {
        server.enqueue(problem(403, "MEMBERSHIP_EXPIRED"))
        uploader().upload(member, UploadPurpose.PROGRESS_PHOTO, PreparedImage(file, 10))
        assertTrue(membership.isExpired(member).first())
    }

    @Test
    fun `a rejected put fails and never asks to complete`() = runTest {
        server.enqueue(created())
        server.enqueue(MockResponse.Builder().code(403).build())

        val result = uploader().upload(member, UploadPurpose.PROGRESS_PHOTO, PreparedImage(file, bytes.size.toLong()))

        assertEquals(DataResult.Failure(FailureReason.UPLOAD_LINK_EXPIRED), result)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `complete answering 409 means the storage has no object`() = runTest {
        server.enqueue(created())
        server.enqueue(MockResponse.Builder().code(200).build())
        server.enqueue(problem(409, "CONFLICT"))
        assertEquals(DataResult.Failure(FailureReason.CONFLICT), uploader().upload(member, UploadPurpose.PROGRESS_PHOTO, PreparedImage(file, bytes.size.toLong())))
    }

    @Test
    fun `an announcement over the size limit is told apart`() = runTest {
        server.enqueue(problem(413, "PAYLOAD_TOO_LARGE"))
        assertEquals(DataResult.Failure(FailureReason.PAYLOAD_TOO_LARGE), uploader().upload(member, UploadPurpose.PROGRESS_PHOTO, PreparedImage(file, 10)))
    }

    @Test
    fun `an announcement the server finds invalid is a rejected file`() = runTest {
        server.enqueue(problem(400, "VALIDATION_FAILED"))
        assertEquals(DataResult.Failure(FailureReason.BAD_REQUEST), uploader().upload(member, UploadPurpose.PROGRESS_PHOTO, PreparedImage(file, 10)))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `storage refusing the size or the file on put is told apart`() = runTest {
        server.enqueue(created())
        server.enqueue(MockResponse.Builder().code(413).build())
        assertEquals(DataResult.Failure(FailureReason.PAYLOAD_TOO_LARGE), uploader().upload(member, UploadPurpose.PROGRESS_PHOTO, PreparedImage(file, bytes.size.toLong())))
    }

    @Test
    fun `storage unavailable is a server failure`() = runTest {
        server.enqueue(problem(503, "STORAGE_UNAVAILABLE"))
        assertEquals(DataResult.Failure(FailureReason.SERVER), uploader().upload(member, UploadPurpose.PROGRESS_PHOTO, PreparedImage(file, 10)))
    }

    @Test
    fun `a lost connection while putting is a network failure`() = runTest {
        server.enqueue(json(201, """{"id":"$id","uploadUrl":"http://127.0.0.1:1/x","expiresAt":"2026-12-05T10:10:00Z","headers":{}}"""))
        assertEquals(DataResult.Failure(FailureReason.NETWORK), uploader().upload(member, UploadPurpose.PROGRESS_PHOTO, PreparedImage(file, 10)))
    }

    private fun problem(code: Int, problemCode: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/problem+json")
            .body("""{"type":"about:blank","title":"x","status":$code,"code":"$problemCode"}""").build()
}
