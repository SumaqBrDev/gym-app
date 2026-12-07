package com.stratai.gym.saas.body.application

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.body.adapter.`in`.web.BodyTestSupport
import com.stratai.gym.saas.body.adapter.`in`.web.media
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.media.S3TestStorage
import com.stratai.gym.saas.media.application.CleanUpMediaUseCase
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import software.amazon.awssdk.services.s3.model.NoSuchKeyException

/**
 * Deleting a member deletes their photos and avatar (body-tracking: Deletion with member): the rows go with the member at
 * once, and the media they left unreferenced is reaped, object included, by the cleanup of unused media. Deactivating
 * deletes nothing.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@AutoConfigureMockMvc
@SpringBootTest
class MemberDeletionPhotosTest @Autowired constructor(
    mvc: MockMvc,
    jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    tx: TransactionTemplate,
    private val cleanup: CleanUpMediaUseCase,
) {
    private val support = BodyTestSupport(mvc, jwks, jdbc, tx)

    private fun count(sql: String, id: UUID): Long = support.asSystem { jdbc.queryForObject(sql, Long::class.java, id) } ?: -1

    private fun objectExists(key: String): Boolean = S3TestStorage.client().use { s3 ->
        try {
            s3.headObject { it.bucket(S3TestStorage.BUCKET).key(key) }
            true
        } catch (_: NoSuchKeyException) {
            false
        }
    }

    @Test
    fun `deactivating a member keeps their photos, deleting one removes the rows at once and the cleanup reaps the objects`() {
        val gym = support.gym()
        val photos = List(2) { support.media(gym.id, gym.member.id, stored = true) }
        val avatar = support.media(gym.id, gym.member.id, purpose = "AVATAR", stored = true)
        photos.forEach { support.call(gym.member, HttpMethod.POST, "/members/${gym.member.id}/photos", """{"mediaId":"${it.id}"}""").andExpect(status().isCreated) }
        support.call(gym.member, HttpMethod.PATCH, "/members/${gym.member.id}/body", """{"avatarMediaId":"${avatar.id}"}""").andExpect(status().isOk)
        val all = photos + avatar
        val ageMedia = { support.asSystem { jdbc.update("update media_object set created_at = now() - interval '26 hours', upload_expires_at = now() - interval '25 hours' where gym_id = ?", gym.id) } }

        // While the member exists the photos and the avatar are claimed, however old they are.
        ageMedia()
        cleanup.cleanUp()
        all.forEach { assertEquals(1, count("select count(*) from media_object where id = ?", it.id)) }

        support.call(gym.admin, HttpMethod.POST, "/users/${gym.member.id}:deactivate").andExpect(status().isOk)
        assertEquals(2, count("select count(*) from progress_photo where member_id = ?", gym.member.id))

        support.call(gym.admin, HttpMethod.DELETE, "/users/${gym.member.id}").andExpect(status().isNoContent)
        assertEquals(0, count("select count(*) from progress_photo where member_id = ?", gym.member.id))
        assertEquals(0, count("select count(*) from app_user where id = ?", gym.member.id))
        // Nothing references the media any more, but the objects wait out the grace period.
        all.forEach { assertEquals(1, count("select count(*) from media_object where id = ?", it.id)) }

        // Other tests' stale media may be reaped in the same run, so the report only has to cover these three.
        assertEquals(true, cleanup.cleanUp().deleted >= all.size)
        all.forEach {
            assertEquals(0, count("select count(*) from media_object where id = ?", it.id))
            assertEquals(false, objectExists(it.key), "the object of media ${it.id} is gone")
        }
    }
}
