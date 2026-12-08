package com.stratai.gym.saas.media.adapter.out.s3

import com.stratai.gym.saas.media.S3TestStorage
import com.stratai.gym.saas.media.application.ObjectStorageUnavailableException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.TestInstance

/**
 * The S3 adapter against a real S3 API (SeaweedFS with signature checking): the presigned URLs are what a browser or
 * the Android app would use, so each case replays them with a plain HTTP client.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class S3ObjectStorageTest {

    private val storage = S3ObjectStorage(S3TestStorage.properties())
    private val http = HttpClient.newHttpClient()
    private val payload = ByteArray(2048) { (it % 251).toByte() }

    @AfterAll
    fun close() = storage.close()

    private fun key() = "gym/${UUID.randomUUID()}/gym_logo/${UUID.randomUUID()}"

    private fun put(url: String, headers: Map<String, String>, body: ByteArray): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create(url)).PUT(HttpRequest.BodyPublishers.ofByteArray(body))
        headers.forEach { (name, value) -> request.header(name, value) }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun get(url: String): HttpResponse<ByteArray> =
        http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray())

    @Test
    fun `an object uploaded through the presigned URL is found by head and served through a presigned download URL`() {
        val key = key()
        val upload = storage.presignUpload(key, "image/png", payload.size.toLong())

        val response = put(upload.url, upload.headers, payload)
        assertEquals(200, response.statusCode(), response.body())

        val stored = assertNotNull(storage.head(key))
        assertEquals(payload.size.toLong(), stored.sizeBytes)
        assertEquals("image/png", stored.contentType)

        val download = get(storage.presignDownload(key))
        assertEquals(200, download.statusCode())
        assertTrue(payload.contentEquals(download.body()))
    }

    @Test
    fun `the upload URL expires shortly after it is issued`() {
        val upload = storage.presignUpload(key(), "image/png", payload.size.toLong())

        assertTrue(upload.expiresAt.isAfter(Instant.now().plusSeconds(200)), "about five minutes")
        assertTrue(upload.expiresAt.isBefore(Instant.now().plusSeconds(310)))
    }

    @Test
    fun `an upload of another size or another content type is refused by the storage`() {
        val upload = storage.presignUpload(key(), "image/png", payload.size.toLong())

        assertEquals(403, put(upload.url, upload.headers, payload + 1).statusCode(), "bigger than announced")
        assertEquals(403, put(upload.url, mapOf("Content-Type" to "text/html"), payload).statusCode(), "another type")
    }

    @Test
    fun `an object is not readable without a signature and a signed URL stops working after its time to live`() {
        val short = S3ObjectStorage(S3TestStorage.properties(), uploadTtl = Duration.ofSeconds(4), downloadTtl = Duration.ofSeconds(4))
        short.use {
            val key = key()
            val upload = storage.presignUpload(key, "image/png", payload.size.toLong())
            assertEquals(200, put(upload.url, upload.headers, payload).statusCode())

            val anonymous = "${S3TestStorage.endpoint}/${S3TestStorage.BUCKET}/$key"
            assertEquals(403, get(anonymous).statusCode(), "the bucket is private")

            val signed = it.presignDownload(key)
            assertEquals(200, get(signed).statusCode())
            // The signed URL lives 4 seconds from signing; poll well past that instead of betting on one sleep, so a slow
            // runner or a skewed storage clock only delays the check.
            val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
            var status = 200
            while (status == 200 && System.nanoTime() < deadline) {
                Thread.sleep(500)
                status = get(signed).statusCode()
            }
            assertEquals(403, status, "expired")
        }
    }

    @Test
    fun `head of a missing object is null and delete removes an object`() {
        val key = key()
        assertNull(storage.head(key))

        val upload = storage.presignUpload(key, "image/png", payload.size.toLong())
        assertEquals(200, put(upload.url, upload.headers, payload).statusCode())
        storage.delete(key)

        assertNull(storage.head(key))
        storage.delete(key)
    }

    @Test
    fun `put stores the object with its type and the ETag it returns is the one head reports`() {
        val key = "global/exercise_media/${UUID.randomUUID()}"

        val etag = storage.put(key, "image/png", payload)

        val stored = assertNotNull(storage.head(key))
        assertEquals(payload.size.toLong(), stored.sizeBytes)
        assertEquals("image/png", stored.contentType)
        assertNotNull(etag)
        assertEquals(stored.etag, etag, "the media reader compares the ETag recorded at import with the one head reports")
        assertTrue(payload.contentEquals(get(storage.presignDownload(key)).body()))
    }

    @Test
    fun `put onto an existing key replaces the object and changes the ETag`() {
        val key = "global/exercise_media/${UUID.randomUUID()}"
        val first = storage.put(key, "image/png", payload)

        val second = storage.put(key, "image/png", payload.reversedArray())

        assertEquals(second, assertNotNull(storage.head(key)).etag)
        assertTrue(first != second)
    }

    @Test
    fun `put to a storage that cannot be reached is reported as unavailable`() {
        val unreachable = S3ObjectStorage(S3Properties("http://127.0.0.1:1", "bucket", "a", "b", "us-east-1"))
        unreachable.use {
            assertFailsWith<ObjectStorageUnavailableException> { it.put("global/x/y", "image/png", payload) }
        }
    }

    @Test
    fun `a storage that cannot be reached is reported as unavailable, not as a missing object`() {
        val unreachable = S3ObjectStorage(S3Properties("http://127.0.0.1:1", "bucket", "a", "b", "us-east-1"))
        unreachable.use {
            assertFailsWith<ObjectStorageUnavailableException> { it.head("gym/x/y/z") }
        }
    }

    @Test
    fun `every storage failure carries the safe detail of the S3 error and never its message`() {
        S3ObjectStorage(S3Properties(S3TestStorage.endpoint, S3TestStorage.BUCKET, S3TestStorage.ACCESS_KEY, "a-wrong-secret-key-0123456789", "us-east-1")).use { wrong ->
            val failures = listOf(
                assertFailsWith<ObjectStorageUnavailableException> { wrong.put("global/x/y", "image/png", payload) },
                assertFailsWith<ObjectStorageUnavailableException> { wrong.head("global/x/y") },
                assertFailsWith<ObjectStorageUnavailableException> { wrong.delete("global/x/y") },
            )

            failures.forEach {
                val detail = checkNotNull(it.detail)
                assertTrue(Regex("""[A-Za-z0-9_.-]{1,64}, status 403""").matches(detail), detail)
            }
        }
    }
}
