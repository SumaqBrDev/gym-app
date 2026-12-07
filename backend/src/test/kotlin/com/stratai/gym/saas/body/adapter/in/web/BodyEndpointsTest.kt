package com.stratai.gym.saas.body.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/** `GET/PATCH /members/{id}/body` through the real security chain and database (body-tracking: Body data, Privacy and access). */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class BodyEndpointsTest @Autowired constructor(mvc: MockMvc, jwks: WireMockServer, private val jdbc: JdbcTemplate, tx: TransactionTemplate) {
    private val support = BodyTestSupport(mvc, jwks, jdbc, tx)

    private fun get(caller: BodyAccount, member: BodyAccount) = support.call(caller, HttpMethod.GET, "/members/${member.id}/body")

    private fun patch(caller: BodyAccount, member: BodyAccount, body: String) = support.call(caller, HttpMethod.PATCH, "/members/${member.id}/body", body)

    private fun stored(member: BodyAccount): List<String?> = support.asSystem {
        jdbc.query("select height_cm, start_weight_kg, current_weight_kg, target_weight_kg from member_profile where user_id = ?", { rs, _ -> List(4) { rs.getString(it + 1) } }, member.id).single()
    }.orEmpty()

    @Test
    fun `a member records their body data and reads it back, and a patch changes only what it names`() {
        val gym = support.gym()

        get(gym.member, gym.member).andExpect(status().isOk).andExpect(jsonPath("$.heightCm").doesNotExist()).andExpect(jsonPath("$.currentWeightKg").doesNotExist())
        patch(gym.member, gym.member, """{"heightCm":178,"startWeightKg":90,"currentWeightKg":82.5,"targetWeightKg":78}""").andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.heightCm").value(178)).andExpect(jsonPath("$.currentWeightKg").value(82.5))

        patch(gym.member, gym.member, """{"currentWeightKg":81.25,"targetWeightKg":null}""").andExpect(status().isOk)
        val read = support.body(get(gym.member, gym.member).andExpect(status().isOk))
        assertEquals(listOf(178.0, 90.0, 81.25, 78.0), listOf("heightCm", "startWeightKg", "currentWeightKg", "targetWeightKg").map { read[it].asDouble() })
    }

    @Test
    fun `values outside the plausible ranges, with too many decimals, of the wrong type or unknown are refused and change nothing`() {
        val gym = support.gym()
        patch(gym.member, gym.member, """{"heightCm":170,"currentWeightKg":70}""").andExpect(status().isOk)
        val before = stored(gym.member)

        listOf(
            """{"currentWeightKg":5}""", """{"currentWeightKg":900}""", """{"currentWeightKg":19.99}""", """{"currentWeightKg":400.01}""",
            """{"targetWeightKg":0}""", """{"startWeightKg":-3}""", """{"heightCm":79.9}""", """{"heightCm":251}""",
            """{"currentWeightKg":70.123}""", """{"currentWeightKg":"heavy"}""", """{"currentWeightKg":[70]}""",
            """{"currentWeightKg":"70"}""", """{"heightCm":"180"}""", """{"targetWeightKg":""}""",
            """{"heightCm":180,"shoeSize":43}""", """{"weight":70}""",
        ).forEach { body ->
            patch(gym.member, gym.member, body).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        }
        assertEquals(before, stored(gym.member))
        patch(gym.member, gym.member, """{"heightCm":80,"currentWeightKg":400,"targetWeightKg":20}""").andExpect(status().isOk)
    }

    @Test
    fun `a body patch leaves the trainer, the membership and the active program of the profile alone`() {
        val gym = support.gym()
        fun others() = support.asSystem {
            jdbc.query(
                "select trainer_id, membership_valid_until, active_program_id, active_program_since from member_profile where user_id = ?",
                { rs, _ -> List(4) { rs.getString(it + 1) } }, gym.member.id,
            ).single()
        }
        val before = others()

        patch(gym.member, gym.member, """{"heightCm":175,"currentWeightKg":71}""").andExpect(status().isOk)

        assertEquals(before, others())
        assertEquals(gym.trainer.id.toString(), before?.first())
    }

    @Test
    fun `a member sets an avatar of their own and whoever reads their body gets a signed url for it`() {
        val gym = support.gym()
        val avatar = support.media(gym.id, gym.member.id, purpose = "AVATAR")

        get(gym.member, gym.member).andExpect(jsonPath("$.avatarUrl").doesNotExist())
        patch(gym.member, gym.member, """{"avatarMediaId":"${avatar.id}"}""").andExpect(status().isOk)
            .andExpect(jsonPath("$.avatarMediaId").value(avatar.id.toString())).andExpect(jsonPath("$.avatarUrl").isNotEmpty)
        patch(gym.member, gym.member, """{"avatarMediaId":null,"currentWeightKg":70}""").andExpect(status().isOk).andExpect(jsonPath("$.avatarMediaId").value(avatar.id.toString()))
        listOf(gym.member, gym.trainer, gym.admin).forEach { get(it, gym.member).andExpect(status().isOk).andExpect(jsonPath("$.avatarUrl").isNotEmpty) }
        get(support.trainerOf(gym), gym.member).andExpect(status().isNotFound)
    }

    @Test
    fun `an avatar that is not the member's own ready avatar upload is refused and changes nothing`() {
        val gym = support.gym()
        val stranger = support.gym()
        listOf(
            UUID.randomUUID(),
            support.media(gym.id, gym.trainer.id, purpose = "AVATAR").id,
            support.media(gym.id, gym.member.id, purpose = "PROGRESS_PHOTO").id,
            support.media(gym.id, gym.member.id, purpose = "AVATAR", status = "PENDING").id,
            support.media(stranger.id, gym.member.id, purpose = "AVATAR").id,
        ).forEach { patch(gym.member, gym.member, """{"avatarMediaId":"$it"}""").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED")) }
        patch(gym.member, gym.member, """{"avatarMediaId":"nope"}""").andExpect(status().isBadRequest)
        get(gym.member, gym.member).andExpect(jsonPath("$.avatarMediaId").doesNotExist())
    }

    @Test
    fun `an expired member reads but cannot write`() {
        val gym = support.gym(membershipUntil = "2020-01-01")

        get(gym.member, gym.member).andExpect(status().isOk)
        patch(gym.member, gym.member, """{"currentWeightKg":80}""").andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("MEMBERSHIP_EXPIRED"))
    }

    @Test
    fun `the member, their trainer and their admin read, and nobody else does`() {
        val gym = support.gym()
        patch(gym.member, gym.member, """{"currentWeightKg":80}""").andExpect(status().isOk)
        val stranger = support.gym()

        listOf(gym.member, gym.trainer, gym.admin).forEach { get(it, gym.member).andExpect(status().isOk).andExpect(jsonPath("$.currentWeightKg").value(80)) }
        listOf(support.trainerOf(gym), stranger.member, stranger.admin, stranger.trainer).forEach {
            get(it, gym.member).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
        }
        get(support.superadmin(), gym.member).andExpect(status().isForbidden)
    }

    @Test
    fun `trainers and admins read but never write`() {
        val gym = support.gym()
        val stranger = support.gym()

        listOf(gym.trainer, gym.admin, support.trainerOf(gym), stranger.admin).forEach {
            patch(it, gym.member, """{"currentWeightKg":80}""").andExpect(status().isForbidden)
        }
        patch(stranger.member, gym.member, """{"currentWeightKg":80}""").andExpect(status().isNotFound)
        patch(support.superadmin(), gym.member, """{"currentWeightKg":80}""").andExpect(status().isForbidden)
        assertEquals(listOf(null, null, null, null), stored(gym.member))
    }
}
