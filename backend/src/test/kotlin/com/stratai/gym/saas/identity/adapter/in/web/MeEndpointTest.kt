package com.stratai.gym.saas.identity.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/** `GET /me` (identity-access: Local user mapping) through the real security chain and database. */
@Import(TestcontainersConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class MeEndpointTest @Autowired constructor(
    private val mvc: MockMvc,
    private val clerk: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    /** A global media row: a gym logo is a foreign key, so it must exist. */
    private fun seedMedia(status: String = "READY"): UUID = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into media_object (storage_key, purpose, content_type, size_bytes, status) values (?, 'GYM_LOGO', 'image/png', 3, ?) returning id",
                UUID::class.java, "me-test/${UUID.randomUUID()}", status,
            )
        },
    )

    private fun seedGym(language: String = "pt-BR", logo: UUID? = null): UUID {
        val code = unique("g")
        return checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into gym (code, name, logo_media_id, language, timezone, valid_until) " +
                        "values (?, ?, ?, ?, 'America/Sao_Paulo', current_date + 30) returning id",
                    UUID::class.java,
                    code,
                    "Gym $code",
                    logo,
                    language,
                )
            },
        )
    }

    private fun seedUser(gym: UUID?, role: String, clerkUser: String, status: String = "ACTIVE", mustChange: Boolean = false): UUID =
        checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status, must_change_password) " +
                        "values (?, ?, ?, 'Ana Souza', ?, ?, ?) returning id",
                    UUID::class.java,
                    gym,
                    clerkUser,
                    unique("u"),
                    role,
                    status,
                    mustChange,
                )
            },
        )

    private fun me(subject: String, vararg extra: Pair<String, String>) =
        mvc.perform(
            get("/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(clerk.baseUrl(), subject = subject)}")
                .apply { extra.forEach { (name, value) -> header(name, value) } },
        )

    @Test
    fun `a gym member gets their profile, the gym branding, the gym language and their flags`() {
        val logo = seedMedia()
        val gym = seedGym(language = "pt-BR", logo = logo)
        val clerkUser = unique("user_")
        val id = seedUser(gym, "MEMBER", clerkUser, mustChange = true)

        me(clerkUser)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(id.toString()))
            .andExpect(jsonPath("$.role").value("MEMBER"))
            .andExpect(jsonPath("$.gymId").value(gym.toString()))
            .andExpect(jsonPath("$.displayName").value("Ana Souza"))
            .andExpect(jsonPath("$.locale").value("pt-BR"))
            .andExpect(jsonPath("$.gym.name").value(org.hamcrest.Matchers.startsWith("Gym g")))
            .andExpect(jsonPath("$.gym.code").isString)
            .andExpect(jsonPath("$.gym.logoMediaId").value(logo.toString()))
            .andExpect(jsonPath("$.gym.timezone").value("America/Sao_Paulo"))
            .andExpect(jsonPath("$.flags.mustChangePassword").value(true))
    }

    @Test
    fun `the gym logo comes as a short-lived signed URL, and as null when there is none`() {
        val withLogo = seedGym()
        val logo = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status) values (?, ?, 'GYM_LOGO', 'image/png', 1000, 'READY') returning id",
                    UUID::class.java, withLogo, "gym/$withLogo/gym_logo/${UUID.randomUUID()}",
                )
            },
        )
        asSystem { jdbc.update("update gym set logo_media_id = ? where id = ?", logo, withLogo) }
        val member = unique("user_").also { seedUser(withLogo, "MEMBER", it) }
        val withoutLogo = unique("user_").also { seedUser(seedGym(), "MEMBER", it) }

        me(member)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.gym.logoMediaId").value(logo.toString()))
            .andExpect(jsonPath("$.gym.logoUrl").value(org.hamcrest.Matchers.allOf(
                org.hamcrest.Matchers.containsString("/gym/$withLogo/gym_logo/"),
                org.hamcrest.Matchers.containsString("X-Amz-Expires=600"),
                org.hamcrest.Matchers.containsString("X-Amz-Signature="),
            )))
        me(withoutLogo).andExpect(status().isOk).andExpect(jsonPath("$.gym.logoUrl").value(org.hamcrest.Matchers.nullValue()))
    }

    @Test
    fun `a logo whose media is not completed gives no URL`() {
        val gym = seedGym(logo = seedMedia(status = "PENDING"))
        val member = unique("user_").also { seedUser(gym, "MEMBER", it) }

        me(member).andExpect(status().isOk).andExpect(jsonPath("$.gym.logoUrl").value(org.hamcrest.Matchers.nullValue()))
    }

    @Test
    fun `the gym branding carries only the brand, the logo and the timezone, never status, validity or another gym`() {
        val clerkUser = unique("user_")
        seedGym().also { seedUser(it, "TRAINER", clerkUser) }
        seedGym()

        me(clerkUser)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.gym.length()").value(5))
            .andExpect(jsonPath("$.gym.status").doesNotExist())
            .andExpect(jsonPath("$.gym.validUntil").doesNotExist())
            .andExpect(jsonPath("$.gym.id").doesNotExist())
    }

    @Test
    fun `a gym without a logo reports a null logoMediaId`() {
        val gym = seedGym(language = "es")
        val clerkUser = unique("user_")
        seedUser(gym, "TRAINER", clerkUser)

        me(clerkUser)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.locale").value("es"))
            .andExpect(jsonPath("$.gym.logoMediaId").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.flags.mustChangePassword").value(false))
    }

    @Test
    fun `the superadmin has no gym, no branding and the default language en`() {
        val clerkUser = unique("user_")
        val id = seedUser(null, "SUPERADMIN", clerkUser)

        me(clerkUser)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(id.toString()))
            .andExpect(jsonPath("$.role").value("SUPERADMIN"))
            .andExpect(jsonPath("$.gymId").value(org.hamcrest.Matchers.nullValue()))
            .andExpect(jsonPath("$.gym").doesNotExist())
            .andExpect(jsonPath("$.locale").value("en"))
    }

    @Test
    fun `a valid token whose subject has no local user is a 403 FORBIDDEN problem`() {
        me(unique("user_unmapped_"))
            .andExpect(status().isForbidden)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
            .andExpect(jsonPath("$.code").value("FORBIDDEN"))
            .andExpect(jsonPath("$.status").value(403))
    }

    @Test
    fun `a user that is not active is refused with 403`() {
        val gym = seedGym()
        mapOf("PENDING" to "FORBIDDEN", "DISABLED" to "USER_DISABLED", "FAILED" to "FORBIDDEN").forEach { (status, code) ->
            val clerkUser = unique("user_")
            seedUser(gym, "MEMBER", clerkUser, status = status)

            me(clerkUser).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value(code))
        }
    }

    @Test
    fun `a gym id sent by the client is ignored and the gym comes from the local database`() {
        val gymA = seedGym()
        val gymB = seedGym()
        val clerkUser = unique("user_")
        seedUser(gymA, "MEMBER", clerkUser)

        me(clerkUser, "X-Gym-Id" to gymB.toString())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.gymId").value(gymA.toString()))
    }

    @Test
    fun `the tenant context bound for the lookup does not leak to the thread afterwards`() {
        val clerkUser = unique("user_")
        seedUser(null, "SUPERADMIN", clerkUser)

        me(clerkUser).andExpect(status().isOk)

        org.junit.jupiter.api.Assertions.assertNull(TenantContextHolder.get())
    }
}
