package com.stratai.gym.saas.body.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** A seeded account: its id, the Clerk subject its test token carries and the gym it belongs to. */
class BodyAccount(val id: UUID, val clerkId: String, val gymId: UUID?)

/** A gym with one admin, one trainer and a member assigned to that trainer. */
class BodyGym(val id: UUID, val admin: BodyAccount, val trainer: BodyAccount, val member: BodyAccount)

/** Seeding and calling helpers shared by the body endpoint tests; seeds as `SYSTEM` and calls through the real security chain. */
class BodyTestSupport(private val mvc: MockMvc, private val jwks: WireMockServer, val jdbc: JdbcTemplate, private val tx: TransactionTemplate) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)
    private val json = JsonMapper()

    fun unique(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun seedUser(gymId: UUID?, role: String, trainer: BodyAccount? = null, membershipUntil: String = "2100-01-01"): BodyAccount {
        val clerkId = unique("user_")
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', ?, 'ACTIVE') returning id",
                    UUID::class.java, gymId, clerkId, unique("u"), role,
                )
            },
        )
        if (role == "MEMBER") {
            asSystem { jdbc.update("insert into member_profile (user_id, gym_id, trainer_id, membership_valid_until) values (?, ?, ?, date '$membershipUntil')", id, gymId, trainer?.id) }
        }
        return BodyAccount(id, clerkId, gymId)
    }

    fun gym(membershipUntil: String = "2100-01-01"): BodyGym {
        val id = checkNotNull(
            asSystem {
                jdbc.queryForObject("insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'UTC', date '2100-01-01') returning id", UUID::class.java, unique("g"))
            },
        )
        val trainer = seedUser(id, "TRAINER")
        return BodyGym(id, seedUser(id, "GYM_ADMIN"), trainer, seedUser(id, "MEMBER", trainer, membershipUntil))
    }

    fun trainerOf(gym: BodyGym): BodyAccount = seedUser(gym.id, "TRAINER")

    fun superadmin(): BodyAccount = seedUser(null, "SUPERADMIN")

    fun call(caller: BodyAccount, method: HttpMethod, path: String, body: String? = null): ResultActions = mvc.perform(
        request(method, path).header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = caller.clerkId)}").apply {
            if (body != null) contentType(MediaType.APPLICATION_JSON).content(body)
        },
    )

    fun body(call: ResultActions): JsonNode = json.readTree(call.andReturn().response.contentAsString)
}

/** A seeded media object and the key its bytes live under. */
class SeededMedia(val id: UUID, val key: String)

/**
 * Seeds a media object of [gymId] that is [status] and, when asked, puts bytes in the test storage under its key. The
 * row is old enough to be past its upload window, so reading it needs no re-check of the stored file.
 */
fun BodyTestSupport.media(gymId: UUID, owner: UUID?, purpose: String = "PROGRESS_PHOTO", status: String = "READY", stored: Boolean = false): SeededMedia {
    val key = "gym/$gymId/body-test/${UUID.randomUUID()}"
    val id = checkNotNull(
        asSystem {
            jdbc.queryForObject(
                "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, status, owner_user_id, created_at, upload_expires_at) " +
                    "values (?, ?, ?, 'image/jpeg', 3, ?, ?, now() - interval '2 hours', now() - interval '2 hours') returning id",
                UUID::class.java, gymId, key, purpose, status, owner,
            )
        },
    )
    if (stored) com.stratai.gym.saas.media.S3TestStorage.client().use { s3 ->
        s3.putObject({ it.bucket(com.stratai.gym.saas.media.S3TestStorage.BUCKET).key(key) }, software.amazon.awssdk.core.sync.RequestBody.fromBytes(byteArrayOf(1, 2, 3)))
    }
    return SeededMedia(id, key)
}
