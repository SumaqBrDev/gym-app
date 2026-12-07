package com.stratai.gym.saas.media.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.media.S3TestStorage
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import software.amazon.awssdk.core.sync.RequestBody
import tools.jackson.databind.json.JsonMapper

/**
 * `POST /media/uploads` and `POST /media/uploads/{id}:complete` through the real security chain, database and an S3
 * API (exercise-catalog: Media upload and access). The signed URLs are used as a client would use them.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class MediaEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val reader: MediaReader,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)
    private val http = HttpClient.newHttpClient()
    private val json = JsonMapper()
    private val png = ByteArray(1500) { (it % 200).toByte() }

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private class Account(val id: UUID, val clerkId: String, val gymId: UUID?)

    private fun seedGym(): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'UTC', current_date + 30) returning id",
                UUID::class.java, unique("g"),
            )
        },
    )

    private fun seedUser(gymId: UUID?, role: String): Account {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', ?, 'ACTIVE') returning id",
                    UUID::class.java, gymId, clerkId, unique("u"), role,
                )
            },
        )
        return Account(id, clerkId, gymId)
    }

    private fun bearer(caller: Account) = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = caller.clerkId)}"

    private fun requestUpload(caller: Account, body: String): ResultActions = mvc.perform(
        post("/media/uploads").header(HttpHeaders.AUTHORIZATION, bearer(caller)).contentType(MediaType.APPLICATION_JSON).content(body),
    )

    private fun uploadBody(purpose: String = "GYM_LOGO", contentType: String = "image/png", size: Long = png.size.toLong()) =
        """{"purpose":"$purpose","contentType":"$contentType","sizeBytes":$size}"""

    private fun complete(caller: Account, id: Any): ResultActions =
        mvc.perform(post("/media/uploads/$id:complete").header(HttpHeaders.AUTHORIZATION, bearer(caller)))

    private fun row(id: String): Map<String, Any?>? = asSystem {
        jdbc.queryForList("select gym_id, storage_key, purpose, content_type, size_bytes, status, owner_user_id, etag, upload_expires_at from media_object where id = ?::uuid", id).firstOrNull()
    }

    private fun mediaCount() = checkNotNull(asSystem { jdbc.queryForObject("select count(*) from media_object", Long::class.java) })

    private class Upload(val id: String, val url: String, val headers: Map<String, String>)

    private fun created(caller: Account, body: String): Upload {
        val response = requestUpload(caller, body).andExpect(status().isCreated).andReturn().response.contentAsString
        val tree = json.readTree(response)
        return Upload(
            tree["id"].asString(),
            tree["uploadUrl"].asString(),
            tree["headers"].properties().associate { it.key to it.value.asString() },
        )
    }

    private fun put(upload: Upload, body: ByteArray = png): Int {
        val request = HttpRequest.newBuilder(URI.create(upload.url)).PUT(HttpRequest.BodyPublishers.ofByteArray(body))
        upload.headers.forEach { (name, value) -> request.header(name, value) }
        return http.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode()
    }

    private fun storageObject(key: String) = runCatching {
        S3TestStorage.client().use { it.headObject { r -> r.bucket(S3TestStorage.BUCKET).key(key) } }
    }.getOrNull()

    @Test
    fun `a gym admin uploads a logo for their own gym and completes it`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")

        requestUpload(admin, uploadBody())
            .andExpect(status().isCreated)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.id").exists())
            .andExpect(jsonPath("$.uploadUrl").exists())
            .andExpect(jsonPath("$.expiresAt").exists())
        val upload = created(admin, uploadBody())
        assertEquals(mapOf("content-type" to "image/png"), upload.headers.mapKeys { it.key.lowercase() }, "only what the client must send")

        val pending = assertNotNull(row(upload.id))
        assertEquals(gym, pending["gym_id"])
        assertTrue((pending["storage_key"] as String).startsWith("gym/$gym/gym_logo/"), "key under the gym prefix")
        assertEquals("PENDING", pending["status"])
        assertEquals(admin.id, pending["owner_user_id"])

        assertEquals(200, put(upload))
        complete(admin, upload.id)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(upload.id))
            .andExpect(jsonPath("$.purpose").value("GYM_LOGO"))
            .andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.contentType").value("image/png"))
            .andExpect(jsonPath("$.sizeBytes").value(png.size))
        assertEquals("READY", row(upload.id)!!["status"])
    }

    @Test
    fun `completing twice answers the same and changes nothing`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val upload = created(admin, uploadBody())
        assertEquals(200, put(upload))

        complete(admin, upload.id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("READY"))
        complete(admin, upload.id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("READY"))
    }

    @Test
    fun `the superadmin uploads global exercise media under the global prefix`() {
        val superadmin = seedUser(null, "SUPERADMIN")

        val upload = created(superadmin, uploadBody("EXERCISE_MEDIA", "video/mp4", 4000))

        val stored = assertNotNull(row(upload.id))
        assertNull(stored["gym_id"])
        assertTrue((stored["storage_key"] as String).startsWith("global/exercise_media/"))
        assertEquals(200, put(upload, ByteArray(4000)))
        complete(superadmin, upload.id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("READY"))
    }

    @Test
    fun `a gym admin's exercise media and a member's photo go under their own gym`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val member = seedUser(gym, "MEMBER")

        assertEquals(gym, row(created(admin, uploadBody("EXERCISE_MEDIA", "image/gif", 100)).id)!!["gym_id"])
        val photo = assertNotNull(row(created(member, uploadBody("PROGRESS_PHOTO", "image/jpeg", 100)).id))
        assertEquals(gym, photo["gym_id"])
        assertTrue((photo["storage_key"] as String).startsWith("gym/$gym/progress_photo/"))
    }

    @Test
    fun `a role that may not upload the purpose is refused with 403 and nothing is stored`() {
        val gym = seedGym()
        val before = mediaCount()
        val refused = listOf(
            seedUser(gym, "MEMBER") to "GYM_LOGO",
            seedUser(gym, "MEMBER") to "EXERCISE_MEDIA",
            seedUser(gym, "TRAINER") to "GYM_LOGO",
            seedUser(gym, "TRAINER") to "PROGRESS_PHOTO",
            seedUser(gym, "GYM_ADMIN") to "PROGRESS_PHOTO",
            seedUser(gym, "GYM_ADMIN") to "AVATAR",
            seedUser(null, "SUPERADMIN") to "GYM_LOGO",
            seedUser(null, "SUPERADMIN") to "PROGRESS_PHOTO",
        )

        refused.forEach { (caller, purpose) ->
            requestUpload(caller, uploadBody(purpose)).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("FORBIDDEN"))
        }

        assertEquals(before, mediaCount())
    }

    @Test
    fun `an unsupported type, an oversize file or a size that is not positive is refused with 400 and nothing is stored`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val before = mediaCount()

        listOf(
            uploadBody("GYM_LOGO", "image/gif"),
            uploadBody("GYM_LOGO", "text/html"),
            uploadBody("GYM_LOGO", "image/png", 2 * 1024 * 1024 + 1),
            uploadBody("EXERCISE_MEDIA", "video/mp4", 50L * 1024 * 1024 + 1),
            uploadBody("EXERCISE_MEDIA", "image/png", 5L * 1024 * 1024 + 1),
            uploadBody("GYM_LOGO", "image/png", 0),
            uploadBody("GYM_LOGO", "image/png", -5),
            """{"purpose":"GYM_LOGO","contentType":"image/png"}""",
            """{"purpose":"SELFIE","contentType":"image/png","sizeBytes":10}""",
            """{"purpose":"GYM_LOGO","contentType":"image/png","sizeBytes":10,"gymId":"${UUID.randomUUID()}"}""",
            "not json",
        ).forEach { body ->
            requestUpload(admin, body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }

        assertEquals(before, mediaCount())
    }

    @Test
    fun `the largest allowed file is accepted`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")

        requestUpload(admin, uploadBody("GYM_LOGO", "image/png", 2L * 1024 * 1024)).andExpect(status().isCreated)
    }

    @Test
    fun `completing before the file was uploaded is a 409 and the media stays pending`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val upload = created(admin, uploadBody())

        complete(admin, upload.id).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CONFLICT"))

        assertEquals("PENDING", row(upload.id)!!["status"])
    }

    @Test
    fun `an object that differs from what was announced is refused, removed, and the media stays pending`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val upload = created(admin, uploadBody())
        val key = row(upload.id)!!["storage_key"] as String
        // A storage that does not enforce the signed headers: the object arrives with another size and type.
        S3TestStorage.client().use {
            it.putObject({ r -> r.bucket(S3TestStorage.BUCKET).key(key).contentType("text/html") }, RequestBody.fromBytes(ByteArray(10)))
        }

        complete(admin, upload.id).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))

        assertEquals("PENDING", row(upload.id)!!["status"])
        assertNull(storageObject(key), "the unexpected object is deleted")
    }

    @Test
    fun `only the user that requested the upload completes it, and another gym learns nothing about it`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val otherAdminSameGym = seedUser(gym, "GYM_ADMIN")
        val foreignAdmin = seedUser(seedGym(), "GYM_ADMIN")
        val upload = created(admin, uploadBody())
        assertEquals(200, put(upload))

        listOf(otherAdminSameGym, foreignAdmin).forEach {
            complete(it, upload.id).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        }
        complete(admin, UUID.randomUUID()).andExpect(status().isNotFound)
        complete(admin, "not-a-uuid").andExpect(status().isBadRequest)

        assertEquals("PENDING", row(upload.id)!!["status"])
    }

    @Test
    fun `a gym user cannot complete the superadmin's global upload`() {
        val superadmin = seedUser(null, "SUPERADMIN")
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val upload = created(superadmin, uploadBody("EXERCISE_MEDIA", "image/png", png.size.toLong()))
        assertEquals(200, put(upload))

        complete(admin, upload.id).andExpect(status().isNotFound)
    }

    @Test
    fun `completing records the etag of the stored object and the window the upload URL stays valid`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val upload = created(admin, uploadBody())
        val announced = row(upload.id)!!
        assertNull(announced["etag"], "nothing is verified before the file arrives")
        assertNotNull(announced["upload_expires_at"], "the window is noted when the URL is issued")
        assertEquals(200, put(upload))

        complete(admin, upload.id).andExpect(status().isOk)

        val stored = S3TestStorage.client().use { it.headObject { r -> r.bucket(S3TestStorage.BUCKET).key(row(upload.id)!!["storage_key"] as String) } }
        assertEquals(stored.eTag(), row(upload.id)!!["etag"])
    }

    @Test
    fun `a file replaced through the still valid upload URL after READY is not served while the window is open`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val upload = created(admin, uploadBody())
        assertEquals(200, put(upload))
        complete(admin, upload.id).andExpect(status().isOk)
        assertNotNull(signedUrl(upload.id), "the verified file is served")

        assertEquals(200, put(upload, ByteArray(png.size) { 7 }))

        assertNull(signedUrl(upload.id), "same size and type but other bytes: the recorded ETag no longer matches")
    }

    private fun signedUrl(id: String): String? = asSystem { reader.signedGetUrl(UUID.fromString(id)) }

    @Test
    fun `at most 20 live uploads can be pending per user, and a completed or expired one does not count`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val other = seedUser(gym, "GYM_ADMIN")
        repeat(20) { seedPending(gym, admin, "now() + interval '5 minutes'") }
        repeat(3) { seedPending(gym, admin, "now() - interval '1 minute'") }

        requestUpload(admin, uploadBody()).andExpect(status().isTooManyRequests).andExpect(jsonPath("$.code").value("TOO_MANY_PENDING_UPLOADS"))
        requestUpload(other, uploadBody()).andExpect(status().isCreated)

        val oneLive = checkNotNull(asSystem { jdbc.queryForObject("select id from media_object where owner_user_id = ? and upload_expires_at > now() limit 1", UUID::class.java, admin.id) })
        asSystem { jdbc.update("update media_object set status = 'READY' where id = ?", oneLive) }
        requestUpload(admin, uploadBody()).andExpect(status().isCreated)
    }

    private fun seedPending(gym: UUID, owner: Account, expires: String) {
        asSystem {
            jdbc.update(
                "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status, owner_user_id, upload_expires_at) " +
                    "values (?, ?, 'GYM_LOGO', 'image/png', 1000, 'PENDING', ?, $expires)",
                gym, "gym/$gym/gym_logo/${UUID.randomUUID()}", owner.id,
            )
        }
    }

    private fun completeConcurrently(caller: Account, id: String): List<Int> {
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val calls = List(2) { pool.submit<Int> { start.await(); complete(caller, id).andReturn().response.status } }
            start.countDown()
            return calls.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `two concurrent completes of a good upload both answer 200 and leave the file in place`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val upload = created(admin, uploadBody())
        assertEquals(200, put(upload))

        assertEquals(listOf(200, 200), completeConcurrently(admin, upload.id))

        assertEquals("READY", row(upload.id)!!["status"])
        assertNotNull(storageObject(row(upload.id)!!["storage_key"] as String))
    }

    @Test
    fun `two concurrent completes of a mismatched upload both refuse it, delete it once and leave the media pending`() {
        val admin = seedUser(seedGym(), "GYM_ADMIN")
        val upload = created(admin, uploadBody())
        val key = row(upload.id)!!["storage_key"] as String
        S3TestStorage.client().use {
            it.putObject({ r -> r.bucket(S3TestStorage.BUCKET).key(key).contentType("text/html") }, RequestBody.fromBytes(ByteArray(10)))
        }

        val statuses = completeConcurrently(admin, upload.id)

        assertTrue(statuses.all { it == 400 || it == 409 } && 400 in statuses, "refused, never READY: $statuses")
        assertEquals("PENDING", row(upload.id)!!["status"])
        assertNull(storageObject(key))
    }

    @Test
    fun `requests without a token are refused`() {
        mvc.perform(post("/media/uploads").contentType(MediaType.APPLICATION_JSON).content(uploadBody())).andExpect(status().isUnauthorized)
        mvc.perform(post("/media/uploads/${UUID.randomUUID()}:complete")).andExpect(status().isUnauthorized)
    }
}
