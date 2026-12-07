package com.stratai.gym.saas.media.application

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.media.api.MediaRef
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import kotlin.test.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

/**
 * A media can be reaped between the moment a PATCH or POST checks it and the moment the row that links it is written.
 * The foreign key then refuses the link: that must answer the same 400 as any media that cannot be used, never a 500.
 * The race is simulated by a media reader that vouches for a media whose row does not exist.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class MediaReapedWhileLinkingTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @MockitoSpyBean
    private lateinit var reader: MediaReader

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)
    private val json = JsonMapper()

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun seedGym(): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject("insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'UTC', current_date + 30) returning id", UUID::class.java, unique("g"))
        },
    )

    private fun seedUser(gym: UUID?, role: String): String {
        val clerkId = unique("user_")
        asSystem { jdbc.update("insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', ?, 'ACTIVE')", gym, clerkId, unique("u"), role) }
        return clerkId
    }

    private fun call(clerkId: String, method: HttpMethod, path: String, body: String): ResultActions = mvc.perform(
        request(method, path).header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = clerkId)}")
            .contentType(MediaType.APPLICATION_JSON).content(body),
    )

    /** A media the reader vouches for although the row is gone, as when the cleanup deleted it just after the check. */
    private fun reapedMedia(gym: UUID?, purpose: MediaPurpose, contentType: String): UUID {
        val ghost = UUID.randomUUID()
        Mockito.doReturn(MediaRef(ghost, gym?.let(::GymId), purpose, true, contentType)).`when`(reader).find(ghost)
        return ghost
    }

    private fun ResultActions.refusedAsUnusable() = andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))

    @Test
    fun `linking a logo that was reaped meanwhile is a 400, for the gym admin and the superadmin`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val superadmin = seedUser(null, "SUPERADMIN")

        call(admin, HttpMethod.PATCH, "/gym", """{"logoMediaId":"${reapedMedia(gym, MediaPurpose.GYM_LOGO, "image/png")}"}""").refusedAsUnusable()
        call(superadmin, HttpMethod.PATCH, "/platform/gyms/$gym", """{"logoMediaId":"${reapedMedia(gym, MediaPurpose.GYM_LOGO, "image/png")}"}""").refusedAsUnusable()
    }

    @Test
    fun `linking an exercise media that was reaped meanwhile is a 400, custom or global, on create and on edit`() {
        val gym = seedGym()
        val admin = seedUser(gym, "GYM_ADMIN")
        val superadmin = seedUser(null, "SUPERADMIN")
        val body = { media: UUID -> """{"name":"Zzz ${unique("n")}","description":"d","muscleGroup":"chest","equipment":"band","mediaId":"$media"}""" }
        call(admin, HttpMethod.POST, "/exercises", body(reapedMedia(gym, MediaPurpose.EXERCISE_MEDIA, "video/mp4"))).refusedAsUnusable()
        val created = json.readTree(
            call(admin, HttpMethod.POST, "/exercises", """{"name":"Zzz ${unique("n")}","description":"d","muscleGroup":"chest","equipment":"band"}""")
                .andExpect(status().isCreated).andReturn().response.contentAsString,
        )["id"].asString()
        call(admin, HttpMethod.PATCH, "/exercises/$created", """{"mediaId":"${reapedMedia(gym, MediaPurpose.EXERCISE_MEDIA, "video/mp4")}"}""").refusedAsUnusable()

        val suffix = unique("n")
        val global = json.readTree(
            call(
                superadmin, HttpMethod.POST, "/platform/exercises",
                """{"muscleGroup":"back","equipment":"cable","translations":{"es":{"name":"Es $suffix","description":"d"},"en":{"name":"En $suffix","description":"d"},"pt-BR":{"name":"Pt $suffix","description":"d"}}}""",
            ).andExpect(status().isCreated).andReturn().response.contentAsString,
        )["id"].asString()
        call(superadmin, HttpMethod.PATCH, "/platform/exercises/$global", """{"mediaId":"${reapedMedia(null, MediaPurpose.EXERCISE_MEDIA, "video/mp4")}"}""").refusedAsUnusable()
    }
}
