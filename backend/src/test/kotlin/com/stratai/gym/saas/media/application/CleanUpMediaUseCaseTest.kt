package com.stratai.gym.saas.media.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.tenancy.adapter.out.persistence.JdbcGymLogoReferences
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.media.S3TestStorage
import com.stratai.gym.saas.media.domain.MediaStatus
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.Instant
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.mockito.ArgumentMatchers
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.transaction.support.TransactionTemplate
import software.amazon.awssdk.core.sync.RequestBody

/**
 * The cleanup of media nobody will ever use (exercise-catalog: Media upload and access; design D12): uploads that never
 * completed and completed media no owner claims, each only after a grace period. Rows are aged with SQL; the job runs as
 * `SYSTEM` and is invoked directly, so no scheduler is involved.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@SpringBootTest
class CleanUpMediaUseCaseTest @Autowired constructor(
    private val cleanup: CleanUpMediaUseCase,
    private val media: MediaRepository,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @MockitoSpyBean
    private lateinit var storage: ObjectStorage

    @MockitoSpyBean
    private lateinit var gymLogos: JdbcGymLogoReferences

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun seedGym(): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject("insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'UTC', current_date + 30) returning id", UUID::class.java, unique("g"))
        },
    )

    /** A media row [hoursOld] hours past its upload window, with its object in the bucket unless [stored] is false. */
    private fun seedMedia(gym: UUID?, status: String, hoursOld: Long, stored: Boolean = true): Pair<UUID, String> {
        val id = UUID.randomUUID()
        val key = "cleanup-test/$id"
        asSystem {
            jdbc.update(
                "insert into media_object (id, gym_id, storage_key, purpose, content_type, size_bytes, status, created_at, upload_expires_at) " +
                    "values (?, ?, ?, 'EXERCISE_MEDIA', 'image/png', 3, ?, now() - ?::int * interval '1 hour', now() - ?::int * interval '1 hour')",
                id, gym, key, status, hoursOld + 1, hoursOld,
            )
        }
        if (stored) S3TestStorage.client().use { it.putObject({ r -> r.bucket(S3TestStorage.BUCKET).key(key).contentType("image/png") }, RequestBody.fromBytes(byteArrayOf(1, 2, 3))) }
        return id to key
    }

    private fun rowExists(id: UUID) = asSystem { jdbc.queryForObject("select count(*) from media_object where id = ?", Long::class.java, id) } == 1L

    private fun objectExists(key: String) = S3TestStorage.client().use { c -> runCatching { c.headObject { r -> r.bucket(S3TestStorage.BUCKET).key(key) } }.isSuccess }

    @Test
    fun `an upload that never completed is deleted with its object once its window and the grace are over`() {
        val gym = seedGym()
        val (id, key) = seedMedia(gym, "PENDING", hoursOld = 2)

        val report = cleanup.cleanUp()

        assertFalse(rowExists(id))
        assertFalse(objectExists(key))
        assertTrue(report.deleted >= 1)
    }

    @Test
    fun `an upload still inside the grace period stays`() {
        val gym = seedGym()
        val (id, key) = seedMedia(gym, "PENDING", hoursOld = 0)

        cleanup.cleanUp()

        assertTrue(rowExists(id))
        assertTrue(objectExists(key))
    }

    @Test
    fun `an expired upload whose object was never put is deleted without error`() {
        val (id, _) = seedMedia(seedGym(), "PENDING", hoursOld = 3, stored = false)

        val report = cleanup.cleanUp()

        assertFalse(rowExists(id))
        assertEquals(0, report.failed)
    }

    @Test
    fun `a completed media nobody claims is deleted after the grace period`() {
        val (id, key) = seedMedia(seedGym(), "READY", hoursOld = 25)

        cleanup.cleanUp()

        assertFalse(rowExists(id))
        assertFalse(objectExists(key))
    }

    @Test
    fun `a completed media younger than the grace period stays even when nobody claims it`() {
        val (id, key) = seedMedia(seedGym(), "READY", hoursOld = 2)

        cleanup.cleanUp()

        assertTrue(rowExists(id))
        assertTrue(objectExists(key))
    }

    @Test
    fun `a completed media that a gym logo or an exercise claims stays, however old`() {
        val gym = seedGym()
        val (logo, logoKey) = seedMedia(gym, "READY", hoursOld = 100)
        val (video, videoKey) = seedMedia(gym, "READY", hoursOld = 100)
        val (retired, retiredKey) = seedMedia(gym, "READY", hoursOld = 100)
        asSystem {
            jdbc.update("update gym set logo_media_id = ? where id = ?", logo, gym)
            jdbc.update("insert into exercise (gym_id, muscle_group, equipment, media_id, media_type) values (?, 'chest', 'band', ?, 'IMAGE')", gym, video)
            jdbc.update("insert into exercise (gym_id, muscle_group, equipment, media_id, media_type, archived_at) values (?, 'chest', 'band', ?, 'IMAGE', now())", gym, retired)
        }

        cleanup.cleanUp()

        listOf(logo to logoKey, video to videoKey, retired to retiredKey).forEach { (id, key) ->
            assertTrue(rowExists(id), "row $id stays")
            assertTrue(objectExists(key), "object of $id stays")
        }
    }

    @Test
    fun `a media that becomes claimed after the claims were read is not deleted`() {
        val gym = seedGym()
        val (id, key) = seedMedia(gym, "READY", hoursOld = 30)
        // The claims were read as "nobody"; the gym adopts the media before the delete runs.
        asSystem {
            Mockito.doAnswer {
                asSystem { jdbc.update("update gym set logo_media_id = ? where id = ?", id, gym) }
                emptySet<UUID>()
            }.`when`(gymLogos).referenced(ArgumentMatchers.anySet())
        }

        val report = cleanup.cleanUp()

        assertTrue(rowExists(id))
        assertTrue(objectExists(key))
        assertTrue(report.skipped >= 1)
    }

    @Test
    fun `an upload completed after it was listed is not deleted`() {
        val (id, _) = seedMedia(seedGym(), "PENDING", hoursOld = 5)
        val cutoff = Instant.now().minusSeconds(3600)
        val listed = asSystem { media.findStale(MediaStatus.PENDING, cutoff, null, 1000) }.orEmpty()
        assertTrue(listed.any { it.id == id })
        // The completion lands between the listing and the delete.
        asSystem { jdbc.update("update media_object set status = 'READY' where id = ?", id) }

        val deleted = asSystem { media.deleteIfStale(id, MediaStatus.PENDING, cutoff) }

        assertEquals(false, deleted)
        assertTrue(rowExists(id))
    }

    @Test
    fun `a storage outage stops the run and keeps the row of the media it could not delete`() {
        val (id, key) = seedMedia(seedGym(), "PENDING", hoursOld = 4)
        Mockito.doThrow(ObjectStorageUnavailableException(RuntimeException("down"))).`when`(storage).delete(anyString())

        val report = cleanup.cleanUp()

        assertTrue(report.stoppedEarly)
        assertTrue(rowExists(id), "the row stays so the next run retries")
        assertTrue(objectExists(key))
    }
}
