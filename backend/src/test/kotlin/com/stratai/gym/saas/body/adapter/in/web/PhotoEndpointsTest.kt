package com.stratai.gym.saas.body.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import com.stratai.gym.saas.media.S3TestStorage
import com.stratai.gym.saas.training.adapter.`in`.web.MutableClock
import com.stratai.gym.saas.training.adapter.`in`.web.MutableClockConfiguration
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import software.amazon.awssdk.services.s3.model.NoSuchKeyException

/** `/members/{id}/photos` through the real security chain, database and storage (body-tracking: Progress photos, Privacy and access). */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class, MutableClockConfiguration::class)
@AutoConfigureMockMvc
@SpringBootTest
class PhotoEndpointsTest @Autowired constructor(mvc: MockMvc, jwks: WireMockServer, private val jdbc: JdbcTemplate, tx: TransactionTemplate, private val clock: MutableClock) {
    private val support = BodyTestSupport(mvc, jwks, jdbc, tx)

    private fun list(caller: BodyAccount, member: BodyAccount) = support.call(caller, HttpMethod.GET, "/members/${member.id}/photos")

    private fun add(caller: BodyAccount, member: BodyAccount, body: String) = support.call(caller, HttpMethod.POST, "/members/${member.id}/photos", body)

    private fun remove(caller: BodyAccount, member: BodyAccount, photoId: String) = support.call(caller, HttpMethod.DELETE, "/members/${member.id}/photos/$photoId")

    private fun upload(gym: BodyGym, weight: String? = null, stored: Boolean = false): Pair<SeededMedia, ResultActions> {
        val media = support.media(gym.id, gym.member.id, stored = stored)
        return media to add(gym.member, gym.member, """{"mediaId":"${media.id}"${weight?.let { ""","weightKg":$it""" } ?: ""}}""")
    }

    private fun rows(member: BodyAccount): Long = support.asSystem { jdbc.queryForObject("select count(*) from progress_photo where member_id = ?", Long::class.java, member.id) } ?: -1

    @Test
    fun `a member adds photos and lists them newest first with the server time, the weight and a signed url`() {
        val gym = support.gym()
        clock.set("2027-03-01T10:00:00Z")
        val (first, created) = upload(gym, weight = "82.5")
        created.andExpect(status().isCreated).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.takenAt").value("2027-03-01T10:00:00Z")).andExpect(jsonPath("$.weightKg").value(82.5))
            .andExpect(jsonPath("$.mediaId").value(first.id.toString())).andExpect(jsonPath("$.url").isNotEmpty)
        clock.set("2027-03-02T09:30:00Z")
        val (second, _) = upload(gym)

        val read = support.body(list(gym.member, gym.member).andExpect(status().isOk).andExpect(header().string("Cache-Control", "no-store")))
        val items = read["items"]
        val ids = (0 until items.size()).map { items[it]["mediaId"].asString() }
        assertEquals(listOf(second.id.toString(), first.id.toString()), ids)
        assertTrue(items[0]["weightKg"].isNull)
        assertEquals(82.5, items[1]["weightKg"].asDouble())
        assertTrue((0 until items.size()).all { items[it]["url"].asString().startsWith("http") && items[it]["id"].asString().isNotBlank() })
    }

    @Test
    fun `a photo that is not the member's own ready progress photo, a client time, a bad weight or a malformed body is refused`() {
        val gym = support.gym()
        val stranger = support.gym()
        val own = support.media(gym.id, gym.member.id)
        val bodies = listOf(
            """{"mediaId":"${UUID.randomUUID()}"}""",
            """{"mediaId":"${support.media(gym.id, gym.trainer.id).id}"}""",
            """{"mediaId":"${support.media(gym.id, gym.member.id, purpose = "AVATAR").id}"}""",
            """{"mediaId":"${support.media(gym.id, gym.member.id, status = "PENDING").id}"}""",
            """{"mediaId":"${support.media(stranger.id, gym.member.id).id}"}""",
            """{"mediaId":"${own.id}","takenAt":"2020-01-01T00:00:00Z"}""",
            """{"mediaId":"${own.id}","weightKg":5}""", """{"mediaId":"${own.id}","weightKg":"80"}""", """{"mediaId":"${own.id}","weightKg":80.123}""",
            """{"mediaId":"not-a-uuid"}""", """{"weightKg":80}""", """{"mediaId":null}""",
        )
        bodies.forEach { add(gym.member, gym.member, it).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED")) }
        assertEquals(0, rows(gym.member))

        add(gym.member, gym.member, """{"mediaId":"${own.id}"}""").andExpect(status().isCreated)
        add(gym.member, gym.member, """{"mediaId":"${own.id}"}""").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        assertEquals(1, rows(gym.member))
    }

    @Test
    fun `deleting a photo removes the row, the media and the stored object, and only the owner's photo`() {
        val gym = support.gym()
        val other = support.gym()
        val (media, created) = upload(gym, stored = true)
        val photoId = support.body(created.andExpect(status().isCreated))["id"].asString()
        val otherPhoto = support.body(upload(other).second)["id"].asString()

        remove(gym.member, gym.member, otherPhoto).andExpect(status().isNotFound)
        remove(gym.member, gym.member, UUID.randomUUID().toString()).andExpect(status().isNotFound)
        remove(gym.member, gym.member, photoId).andExpect(status().isNoContent)
        remove(gym.member, gym.member, photoId).andExpect(status().isNotFound)

        assertEquals(0, rows(gym.member))
        assertEquals(0L, support.asSystem { jdbc.queryForObject("select count(*) from media_object where id = ?", Long::class.java, media.id) })
        S3TestStorage.client().use { s3 -> assertFailsWith<NoSuchKeyException> { s3.headObject { it.bucket(S3TestStorage.BUCKET).key(media.key) } } }
        list(gym.member, gym.member).andExpect(jsonPath("$.items").isEmpty)
    }

    @Test
    fun `replacing the avatar discards the previous one, row and object, and keeps the new one`() {
        val gym = support.gym()
        val first = support.media(gym.id, gym.member.id, purpose = "AVATAR", stored = true)
        val second = support.media(gym.id, gym.member.id, purpose = "AVATAR", stored = true)
        fun setAvatar(id: UUID) = support.call(gym.member, HttpMethod.PATCH, "/members/${gym.member.id}/body", """{"avatarMediaId":"$id"}""").andExpect(status().isOk)

        setAvatar(first.id)
        setAvatar(first.id)
        assertEquals(1L, support.asSystem { jdbc.queryForObject("select count(*) from media_object where id = ?", Long::class.java, first.id) })
        setAvatar(second.id)

        assertEquals(0L, support.asSystem { jdbc.queryForObject("select count(*) from media_object where id = ?", Long::class.java, first.id) })
        assertEquals(1L, support.asSystem { jdbc.queryForObject("select count(*) from media_object where id = ?", Long::class.java, second.id) })
        S3TestStorage.client().use { s3 ->
            assertFailsWith<NoSuchKeyException> { s3.headObject { it.bucket(S3TestStorage.BUCKET).key(first.key) } }
            s3.headObject { it.bucket(S3TestStorage.BUCKET).key(second.key) }
        }
    }

    @Test
    fun `the list holds the newest 200 photos and says when there are more`() {
        val gym = support.gym()
        repeat(201) { support.media(gym.id, gym.member.id).also { media -> add(gym.member, gym.member, """{"mediaId":"${media.id}"}""").andExpect(status().isCreated) } }

        val read = support.body(list(gym.member, gym.member).andExpect(status().isOk))
        assertEquals(200, read["items"].size())
        assertTrue(read["truncated"].asBoolean())

        remove(gym.member, gym.member, read["items"][0]["id"].asString()).andExpect(status().isNoContent)
        val rest = support.body(list(gym.member, gym.member).andExpect(status().isOk))
        assertEquals(200, rest["items"].size())
        assertEquals(false, rest["truncated"].asBoolean())
    }

    @Test
    fun `the member, their trainer and their admin list photos, only the member writes, and nobody else reaches them`() {
        val gym = support.gym()
        val stranger = support.gym()
        val (_, created) = upload(gym, weight = "80")
        val photoId = support.body(created)["id"].asString()

        listOf(gym.member, gym.trainer, gym.admin).forEach { list(it, gym.member).andExpect(status().isOk).andExpect(jsonPath("$.items[0].url").isNotEmpty) }
        listOf(support.trainerOf(gym), stranger.member, stranger.admin, stranger.trainer).forEach { list(it, gym.member).andExpect(status().isNotFound) }
        list(support.superadmin(), gym.member).andExpect(status().isForbidden)

        val spare = support.media(gym.id, gym.member.id)
        val request = """{"mediaId":"${spare.id}"}"""
        listOf(gym.trainer, gym.admin, support.trainerOf(gym), support.superadmin()).forEach {
            add(it, gym.member, request).andExpect(status().isForbidden)
            remove(it, gym.member, photoId).andExpect(status().isForbidden)
        }
        add(stranger.member, gym.member, request).andExpect(status().isNotFound)
        remove(stranger.member, gym.member, photoId).andExpect(status().isNotFound)
        assertEquals(1, rows(gym.member))
    }

    @Test
    fun `an expired member lists photos but cannot add or delete them`() {
        val gym = support.gym(membershipUntil = "2020-01-01")
        val media = support.media(gym.id, gym.member.id)
        val photoId = support.asSystem {
            jdbc.queryForObject(
                "insert into progress_photo (gym_id, member_id, media_id) values (?, ?, ?) returning id", UUID::class.java, gym.id, gym.member.id, media.id,
            )
        }.toString()

        list(gym.member, gym.member).andExpect(status().isOk).andExpect(jsonPath("$.items[0].id").value(photoId))
        add(gym.member, gym.member, """{"mediaId":"${media.id}"}""").andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("MEMBERSHIP_EXPIRED"))
        remove(gym.member, gym.member, photoId).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("MEMBERSHIP_EXPIRED"))
        assertEquals(1, rows(gym.member))
    }
}
