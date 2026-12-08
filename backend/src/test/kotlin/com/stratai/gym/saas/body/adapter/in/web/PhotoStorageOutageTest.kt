package com.stratai.gym.saas.body.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.application.ObjectStorage
import com.stratai.gym.saas.media.application.ObjectStorageUnavailableException
import com.stratai.gym.saas.media.application.PresignedUpload
import com.stratai.gym.saas.media.application.StoredObject
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpMethod
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/**
 * A storage that cannot remove objects does not stop a member from deleting a photo (body-tracking: Deletion with
 * member, Storage failure): the record and the media row go; the object that could not be removed stays orphaned in the
 * storage (the reaper works from media rows, so it cannot find it; a log line names the ids).
 */
@Import(TestcontainersConfiguration::class, PhotoStorageOutageTest.RemovalFails::class)
@AutoConfigureMockMvc
@SpringBootTest
class PhotoStorageOutageTest @Autowired constructor(mvc: MockMvc, jwks: WireMockServer, jdbc: JdbcTemplate, tx: TransactionTemplate) {
    /** Signs reads but cannot delete, as when the credentials lose the permission or the storage is down. */
    @TestConfiguration(proxyBeanMethods = false)
    class RemovalFails {
        @Bean
        @Primary
        fun removalFails(): ObjectStorage = object : ObjectStorage {
            override fun presignUpload(key: String, contentType: String, sizeBytes: Long): PresignedUpload = throw UnsupportedOperationException()

            override fun presignDownload(key: String) = "http://storage.test/$key"

            override fun head(key: String): StoredObject? = null

            override fun put(key: String, contentType: String, bytes: ByteArray): String? = throw UnsupportedOperationException()

            override fun delete(key: String) = throw ObjectStorageUnavailableException(RuntimeException("down"))
        }
    }

    private val support = BodyTestSupport(mvc, jwks, jdbc, tx)

    @Test
    fun `deleting a photo while the storage cannot delete removes the record and leaves the media for the cleanup`() {
        val gym = support.gym()
        val media = support.media(gym.id, gym.member.id)
        val photoId = support.body(support.call(gym.member, HttpMethod.POST, "/members/${gym.member.id}/photos", """{"mediaId":"${media.id}"}""").andExpect(status().isCreated))["id"].asString()

        support.call(gym.member, HttpMethod.DELETE, "/members/${gym.member.id}/photos/$photoId").andExpect(status().isNoContent)

        val rows = support.asSystem { jdbc().queryForObject("select count(*) from progress_photo where member_id = ?", Long::class.java, gym.member.id) }
        val mediaRows = support.asSystem { jdbc().queryForObject("select count(*) from media_object where id = ?", Long::class.java, media.id) }
        assertEquals(listOf(0L, 0L), listOf(rows, mediaRows))
    }

    private fun jdbc() = support.jdbc
}
