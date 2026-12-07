package com.stratai.gym.saas.media.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.media.S3TestStorage
import com.stratai.gym.saas.media.api.MediaImportException
import com.stratai.gym.saas.media.api.MediaImporter
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import software.amazon.awssdk.core.sync.ResponseTransformer

/** The server-side import of a global media: stored, verified and READY, with the limits every upload has and nothing left half-written. */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@SpringBootTest
class MediaImporterTest @Autowired constructor(
    private val importer: MediaImporter,
    private val reader: MediaReader,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val superadmin = TenantContext(gymId = null, userId = null, role = Role.SUPERADMIN)
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)
    private val bytes = ByteArray(4096) { (it % 253).toByte() }

    private fun <T> asSuperadmin(block: () -> T): T = TenantContextHolder.with(superadmin, block)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun mediaCount(): Long = checkNotNull(asSystem { jdbc.queryForObject("select count(*) from media_object", Long::class.java) })

    private fun row(id: UUID): Map<String, Any?> = checkNotNull(asSystem { jdbc.queryForMap("select * from media_object where id = ?", id) })

    @Test
    fun `a superadmin import stores the file and leaves a READY global media with the ETag the storage reports`() {
        val id = asSuperadmin { importer.importGlobal(MediaPurpose.EXERCISE_MEDIA, "image/png", bytes) }

        val row = row(id)
        assertNull(row["gym_id"])
        assertEquals("READY", row["status"])
        assertEquals("image/png", row["content_type"])
        assertEquals(bytes.size.toLong(), (row["size_bytes"] as Number).toLong())
        val key = row["storage_key"] as String
        assertEquals("global/exercise_media/$id", key)
        S3TestStorage.client().use { s3 ->
            val stored = s3.getObject({ it.bucket(S3TestStorage.BUCKET).key(key) }, ResponseTransformer.toBytes())
            assertTrue(bytes.contentEquals(stored.asByteArray()))
            assertEquals(stored.response().eTag(), row["etag"])
        }
    }

    @Test
    fun `an imported media is served through a signed URL`() {
        val id = asSuperadmin { importer.importGlobal(MediaPurpose.EXERCISE_MEDIA, "image/jpeg", bytes) }

        assertNotNull(asSuperadmin { reader.signedGetUrl(id) })
    }

    @Test
    fun `anyone but a superadmin is refused and nothing is written`() {
        val before = mediaCount()

        listOf(Role.GYM_ADMIN, Role.TRAINER, Role.MEMBER).forEach { role ->
            val caller = TenantContext(GymId(UUID.randomUUID()), UserId(UUID.randomUUID()), role)
            assertFailsWith<MediaImportException> {
                TenantContextHolder.with(caller) { importer.importGlobal(MediaPurpose.EXERCISE_MEDIA, "image/png", bytes) }
            }
        }
        assertEquals(before, mediaCount())
    }

    @Test
    fun `a type, an empty file and an oversize file are refused before anything is written`() {
        val before = mediaCount()

        assertFailsWith<MediaImportException> { asSuperadmin { importer.importGlobal(MediaPurpose.EXERCISE_MEDIA, "application/pdf", bytes) } }
        assertFailsWith<MediaImportException> { asSuperadmin { importer.importGlobal(MediaPurpose.EXERCISE_MEDIA, "image/png", ByteArray(0)) } }
        assertFailsWith<MediaImportException> {
            asSuperadmin { importer.importGlobal(MediaPurpose.EXERCISE_MEDIA, "image/png", ByteArray(5 * 1024 * 1024 + 1)) }
        }
        assertFailsWith<MediaImportException> { asSuperadmin { importer.importGlobal(MediaPurpose.AVATAR, "image/png", bytes) } }
        assertEquals(before, mediaCount())
    }

}
