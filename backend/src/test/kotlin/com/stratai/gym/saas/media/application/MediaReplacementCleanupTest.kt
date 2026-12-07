package com.stratai.gym.saas.media.application

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

/**
 * Replacing a gym logo or an exercise's media, or deleting a custom exercise, deletes nothing at once: the old media is
 * left unreferenced and the cleanup reaps it after its grace period, while what is still referenced stays.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class MediaReplacementCleanupTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val cleanup: CleanUpMediaUseCase,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun seedMedia(gym: UUID, purpose: String, contentType: String): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status, created_at, upload_expires_at) " +
                    "values (?, ?, ?, ?, 3, 'READY', now(), now()) returning id",
                UUID::class.java, gym, "replacement-test/${UUID.randomUUID()}", purpose, contentType,
            )
        },
    )

    private fun exists(id: UUID) = asSystem { jdbc.queryForObject("select count(*) from media_object where id = ?", Long::class.java, id) } == 1L

    /** Ages every media of the gym past the longest grace, as 25 hours of waiting would. */
    private fun age(gym: UUID) {
        asSystem { jdbc.update("update media_object set created_at = now() - interval '26 hours', upload_expires_at = now() - interval '25 hours' where gym_id = ?", gym) }
    }

    @Test
    fun `a replaced logo and the media of a deleted custom exercise are reaped, what is still used stays`() {
        val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
        val gym = checkNotNull(asSystem {
            jdbc.queryForObject("insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'UTC', current_date + 30) returning id", UUID::class.java, "g$suffix")
        })
        val clerkId = "user_$suffix"
        asSystem { jdbc.update("insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', 'GYM_ADMIN', 'ACTIVE')", gym, clerkId, "u$suffix") }
        val bearer = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = clerkId)}"
        val oldLogo = seedMedia(gym, "GYM_LOGO", "image/png")
        val newLogo = seedMedia(gym, "GYM_LOGO", "image/png")
        val keptVideo = seedMedia(gym, "EXERCISE_MEDIA", "video/mp4")
        val doomedVideo = seedMedia(gym, "EXERCISE_MEDIA", "video/mp4")

        fun send(builder: org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder, body: String? = null) =
            mvc.perform(builder.header(HttpHeaders.AUTHORIZATION, bearer).apply { if (body != null) contentType(MediaType.APPLICATION_JSON).content(body) })

        send(patch("/gym"), """{"logoMediaId":"$oldLogo"}""").andExpect(status().isOk)
        send(patch("/gym"), """{"logoMediaId":"$newLogo"}""").andExpect(status().isOk)
        fun exercise(video: UUID) = JsonMapper().readTree(
            send(post("/exercises"), """{"name":"Zzz $video","description":"d","muscleGroup":"chest","equipment":"band","mediaId":"$video"}""")
                .andExpect(status().isCreated).andReturn().response.contentAsString,
        )["id"].asString()
        exercise(keptVideo)
        val doomed = exercise(doomedVideo)
        send(delete("/exercises/$doomed")).andExpect(status().isNoContent)
        // Nothing is deleted synchronously.
        assertTrue(listOf(oldLogo, newLogo, keptVideo, doomedVideo).all(::exists))

        age(gym)
        cleanup.cleanUp()

        assertFalse(exists(oldLogo), "the replaced logo is reaped")
        assertFalse(exists(doomedVideo), "the media of the deleted exercise is reaped")
        assertEquals(listOf(true, true), listOf(newLogo, keptVideo).map(::exists), "what is still referenced stays")
    }
}
