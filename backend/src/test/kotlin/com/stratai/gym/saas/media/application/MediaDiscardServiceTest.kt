package com.stratai.gym.saas.media.application

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.body.adapter.`in`.web.BodyTestSupport
import com.stratai.gym.saas.body.adapter.`in`.web.media
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.media.S3TestStorage
import com.stratai.gym.saas.media.api.MediaDiscarder
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.transaction.support.TransactionTemplate
import software.amazon.awssdk.services.s3.model.NoSuchKeyException

/**
 * [MediaDiscarder] deletes the row inside the caller's transaction and the object only after that transaction commits, and
 * only for the purpose and owner the caller names.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class MediaDiscardServiceTest @Autowired constructor(
    mvc: MockMvc,
    jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val discarder: MediaDiscarder,
) {
    private val support = BodyTestSupport(mvc, jwks, jdbc, tx)

    private fun rows(id: UUID): Long = support.asSystem { jdbc.queryForObject("select count(*) from media_object where id = ?", Long::class.java, id) } ?: -1

    private fun objectExists(key: String): Boolean = S3TestStorage.client().use { s3 ->
        try {
            s3.headObject { it.bucket(S3TestStorage.BUCKET).key(key) }
            true
        } catch (_: NoSuchKeyException) {
            false
        }
    }

    @Test
    fun `the row goes with the caller's transaction and the object only after it commits`() {
        val gym = support.gym()
        val media = support.media(gym.id, gym.member.id, stored = true)

        support.asSystem {
            discarder.discard(media.id, MediaPurpose.PROGRESS_PHOTO, UserId(gym.member.id))
            assertEquals(true, objectExists(media.key))
        }

        assertEquals(0L, rows(media.id))
        assertEquals(false, objectExists(media.key))
    }

    @Test
    fun `a transaction that rolls back keeps the row and the object`() {
        val gym = support.gym()
        val media = support.media(gym.id, gym.member.id, stored = true)

        assertFailsWith<IllegalStateException> {
            support.asSystem {
                discarder.discard(media.id, MediaPurpose.PROGRESS_PHOTO, UserId(gym.member.id))
                error("the caller fails after discarding")
            }
        }

        assertEquals(1L, rows(media.id))
        assertEquals(true, objectExists(media.key))
    }

    @Test
    fun `a media of another purpose or another owner is refused and nothing is deleted`() {
        val gym = support.gym()
        val other = support.gym()
        val logo = support.media(gym.id, null, purpose = "GYM_LOGO", stored = true)
        val exercise = support.media(gym.id, null, purpose = "EXERCISE_MEDIA", stored = true)
        val strangers = support.media(other.id, other.member.id, stored = true)
        val avatar = support.media(gym.id, gym.member.id, purpose = "AVATAR", stored = true)

        listOf(
            Triple(logo, MediaPurpose.PROGRESS_PHOTO, gym.member.id),
            Triple(logo, MediaPurpose.GYM_LOGO, gym.member.id),
            Triple(exercise, MediaPurpose.EXERCISE_MEDIA, gym.member.id),
            Triple(strangers, MediaPurpose.PROGRESS_PHOTO, gym.member.id),
            Triple(avatar, MediaPurpose.PROGRESS_PHOTO, gym.member.id),
        ).forEach { (media, purpose, owner) ->
            assertFailsWith<IllegalArgumentException> { support.asSystem { discarder.discard(media.id, purpose, UserId(owner)) } }
            assertEquals(1L, rows(media.id))
            assertEquals(true, objectExists(media.key))
        }
    }

    @Test
    fun `discarding without a transaction fails instead of deleting at once`() {
        val gym = support.gym()
        val media = support.media(gym.id, gym.member.id, stored = true)

        assertFailsWith<RuntimeException> { discarder.discard(media.id, MediaPurpose.PROGRESS_PHOTO, UserId(gym.member.id)) }

        assertEquals(1L, rows(media.id))
        assertEquals(true, objectExists(media.key))
    }
}
