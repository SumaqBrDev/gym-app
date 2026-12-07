package com.stratai.gym.saas.media.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.media.S3TestStorage
import com.stratai.gym.saas.media.application.ObjectStorage
import com.stratai.gym.saas.media.application.StoredObject
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

/**
 * A completion that saw a stale, mismatched file must not delete the object once another completion has made the media
 * READY: the delete is conditional on the row still being PENDING (exercise-catalog: Media upload and access).
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class MediaCompleteRaceTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @MockitoSpyBean
    private lateinit var storage: ObjectStorage

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    @Test
    fun `a media reaped while its completion was verified is not found, never answered READY`() {
        val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
        val gym = checkNotNull(asSystem {
            jdbc.queryForObject("insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'UTC', current_date + 30) returning id", UUID::class.java, "g$suffix")
        })
        val clerkId = "user_$suffix"
        asSystem {
            jdbc.update("insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', 'GYM_ADMIN', 'ACTIVE')", gym, clerkId, "u$suffix")
        }
        val bearer = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = clerkId)}"
        val created = JsonMapper().readTree(
            mvc.perform(post("/media/uploads").header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON)
                .content("""{"purpose":"GYM_LOGO","contentType":"image/png","sizeBytes":1500}"""))
                .andExpect(status().isCreated).andReturn().response.contentAsString,
        )
        val id = created["id"].asString()
        // The file verifies fine, but the cleanup deletes the row before the completion marks it READY.
        Mockito.doAnswer {
            asSystem { jdbc.update("delete from media_object where id = ?::uuid", id) }
            StoredObject(1500, "image/png", "etag")
        }.`when`(storage).head(anyString())

        mvc.perform(post("/media/uploads/$id:complete").header(HttpHeaders.AUTHORIZATION, bearer))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("NOT_FOUND"))
    }

    @Test
    fun `a mismatch seen before another completion won does not delete the object it made READY`() {
        val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
        val gym = checkNotNull(asSystem {
            jdbc.queryForObject("insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'UTC', current_date + 30) returning id", UUID::class.java, "g$suffix")
        })
        val clerkId = "user_$suffix"
        asSystem {
            jdbc.update("insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', 'GYM_ADMIN', 'ACTIVE')", gym, clerkId, "u$suffix")
        }
        val bearer = "Bearer ${TestJwts.token(jwks.baseUrl(), subject = clerkId)}"
        val png = ByteArray(1500) { (it % 200).toByte() }
        val created = JsonMapper().readTree(
            mvc.perform(post("/media/uploads").header(HttpHeaders.AUTHORIZATION, bearer).contentType(MediaType.APPLICATION_JSON)
                .content("""{"purpose":"GYM_LOGO","contentType":"image/png","sizeBytes":${png.size}}"""))
                .andExpect(status().isCreated).andReturn().response.contentAsString,
        )
        val id = created["id"].asString()
        val put = HttpRequest.newBuilder(URI.create(created["uploadUrl"].asString())).PUT(HttpRequest.BodyPublishers.ofByteArray(png))
        created["headers"].properties().forEach { put.header(it.key, it.value.asString()) }
        assertEquals(200, HttpClient.newHttpClient().send(put.build(), HttpResponse.BodyHandlers.discarding()).statusCode())
        val key = checkNotNull(asSystem { jdbc.queryForObject("select storage_key from media_object where id = ?::uuid", String::class.java, id) })
        // The first HEAD answers with a stale mismatch while a concurrent completion makes the media READY.
        Mockito.doAnswer {
            asSystem { jdbc.update("update media_object set status = 'READY' where id = ?::uuid", id) }
            StoredObject(10, "text/html", "stale")
        }.doCallRealMethod().`when`(storage).head(anyString())

        mvc.perform(post("/media/uploads/$id:complete").header(HttpHeaders.AUTHORIZATION, bearer))
            .andExpect(status().isOk).andExpect(jsonPath("$.status").value("READY"))

        assertNotNull(
            runCatching { S3TestStorage.client().use { it.headObject { r -> r.bucket(S3TestStorage.BUCKET).key(key) } } }.getOrNull(),
            "the object of a READY media stays",
        )
    }
}
