package com.stratai.gym.saas.media.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.application.ObjectStorage
import com.stratai.gym.saas.media.application.ObjectStorageUnavailableException
import com.stratai.gym.saas.media.application.PresignedUpload
import com.stratai.gym.saas.media.application.StoredObject
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/** A storage that cannot answer is a 503 to retry, not a missing upload, and it leaves the media as it was. */
@Import(TestcontainersConfiguration::class, MediaStorageOutageTest.DownStorage::class)
@AutoConfigureMockMvc
@SpringBootTest
class MediaStorageOutageTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    /** Every call that reaches the storage fails, as if the network or the credentials were gone. */
    @TestConfiguration(proxyBeanMethods = false)
    class DownStorage {
        @Bean
        @Primary
        fun downStorage(): ObjectStorage = object : ObjectStorage {
            private fun down(): Nothing = throw ObjectStorageUnavailableException(RuntimeException("down"))

            override fun presignUpload(key: String, contentType: String, sizeBytes: Long): PresignedUpload = down()

            override fun presignDownload(key: String): String = down()

            override fun head(key: String): StoredObject? = down()

            override fun put(key: String, contentType: String, bytes: ByteArray): String? = down()

            override fun delete(key: String) = down()
        }
    }

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    @Test
    fun `completing while the storage is down answers 503 and the media stays pending`() {
        val clerkId = "user_" + UUID.randomUUID().toString().take(8)
        val code = "g" + UUID.randomUUID().toString().replace("-", "").take(8)
        val gym = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into gym (code, name, language, timezone, valid_until) values (?, 'Seed', 'en', 'UTC', current_date + 30) returning id",
                    UUID::class.java, code,
                )
            },
        )
        val admin = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', 'GYM_ADMIN', 'ACTIVE') returning id",
                    UUID::class.java, gym, clerkId, "u" + code,
                )
            },
        )
        val media = checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into media_object (gym_id, storage_key, purpose, content_type, size_bytes, owner_user_id) " +
                        "values (?, ?, 'GYM_LOGO', 'image/png', 1000, ?) returning id",
                    UUID::class.java, gym, "gym/$gym/gym_logo/${UUID.randomUUID()}", admin,
                )
            },
        )
        mvc.perform(
            post("/media/uploads/$media:complete").header(HttpHeaders.AUTHORIZATION, "Bearer ${TestJwts.token(jwks.baseUrl(), subject = clerkId)}")
                .contentType(MediaType.APPLICATION_JSON),
        ).andExpect(status().isServiceUnavailable)
            .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
            .andExpect(header().exists(HttpHeaders.RETRY_AFTER))

        assertEquals("PENDING", asSystem { jdbc.queryForObject("select status from media_object where id = ?", String::class.java, media) })
    }
}
