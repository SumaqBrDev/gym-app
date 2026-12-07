package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.di.NetworkModule
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.TokenProvider
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BodyRepositoryTest {
    private val server = MockWebServer()
    private val membership = MembershipStatus()
    private val member = "3f2b8c1e-0000-4000-8000-000000000001"
    private val media = "3f2b8c1e-0000-4000-8000-0000000000a1"
    private val photo = "3f2b8c1e-0000-4000-8000-0000000000b1"

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun repository(): BodyRepository {
        val client = NetworkModule.okHttpClient(TokenProvider { "tok" }, SessionEvents())
        return RetrofitBodyRepository(NetworkModule.bodyApi(NetworkModule.apiClient(server.url("/").toString(), client)), membership)
    }

    private fun json(code: Int, body: String) = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun problem(code: Int, problemCode: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/problem+json")
            .body("""{"type":"about:blank","title":"x","status":$code,"code":"$problemCode"}""").build()

    @Test
    fun `body maps the numbers and the avatar`() = runTest {
        server.enqueue(json(200, """{"heightCm":175.5,"startWeightKg":82,"currentWeightKg":null,"targetWeightKg":75.25,"avatarMediaId":"$media","avatarUrl":"https://cdn.test/a?sig=1"}"""))

        val body = (repository().body(member) as DataResult.Success).value

        assertEquals("/members/$member/body", server.takeRequest().url.encodedPath)
        assertEquals(BigDecimal("175.5"), body.heightCm)
        assertEquals(null, body.currentWeightKg)
        assertEquals(media, body.avatarMediaId)
        assertEquals("https://cdn.test/a?sig=1", body.avatarUrl)
    }

    @Test
    fun `update sends only the changed fields and the answer replaces the form`() = runTest {
        server.enqueue(json(200, """{"heightCm":170,"startWeightKg":null,"currentWeightKg":79.5,"targetWeightKg":null}"""))

        val result = repository().update(member, BodyChanges(currentWeightKg = BigDecimal("79.5")))

        val request = server.takeRequest()
        assertEquals("PATCH", request.method)
        assertEquals("""{"heightCm":null,"startWeightKg":null,"currentWeightKg":79.5,"targetWeightKg":null,"avatarMediaId":null}""", request.body!!.utf8())
        assertEquals(BigDecimal("79.5"), (result as DataResult.Success).value.currentWeightKg)
    }

    @Test
    fun `setting the avatar sends only its media id`() = runTest {
        server.enqueue(json(200, """{"heightCm":null,"startWeightKg":null,"currentWeightKg":null,"targetWeightKg":null,"avatarMediaId":"$media"}"""))

        repository().setAvatar(member, media)

        assertEquals("""{"heightCm":null,"startWeightKg":null,"currentWeightKg":null,"targetWeightKg":null,"avatarMediaId":"$media"}""", server.takeRequest().body!!.utf8())
    }

    @Test
    fun `a refused write because of the membership marks it expired and a good write clears it`() = runTest {
        server.enqueue(problem(403, "MEMBERSHIP_EXPIRED"))
        assertEquals(DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED), repository().update(member, BodyChanges(heightCm = BigDecimal(170))))
        assertTrue(membership.isExpired(member).first())

        server.enqueue(json(200, """{"heightCm":170,"startWeightKg":null,"currentWeightKg":null,"targetWeightKg":null}"""))
        repository().update(member, BodyChanges(heightCm = BigDecimal(170)))
        assertEquals(false, membership.isExpired(member).first())
    }

    @Test
    fun `photos come newest first as the server sent them with the truncation flag`() = runTest {
        server.enqueue(
            json(
                200,
                """{"items":[{"id":"$photo","mediaId":"$media","takenAt":"2026-12-05T10:00:00Z","weightKg":80.5,"url":"https://cdn.test/p?sig=1"},
                {"id":"3f2b8c1e-0000-4000-8000-0000000000b2","mediaId":"3f2b8c1e-0000-4000-8000-0000000000a2","takenAt":"2026-12-01T10:00:00Z","weightKg":null,"url":null}],"truncated":true}""",
            ),
        )

        val list = (repository().photos(member) as DataResult.Success).value

        assertEquals(listOf(photo, "3f2b8c1e-0000-4000-8000-0000000000b2"), list.items.map { it.id })
        assertEquals(media, list.items[0].mediaId)
        assertEquals(BigDecimal("80.5"), list.items[0].weightKg)
        assertEquals(null, list.items[1].url)
        assertTrue(list.truncated)
    }

    @Test
    fun `adding a photo sends the media id and the optional weight and never a date`() = runTest {
        server.enqueue(json(201, """{"id":"$photo","mediaId":"$media","takenAt":"2026-12-05T10:00:00Z","weightKg":71.2}"""))

        val added = (repository().addPhoto(member, media, BigDecimal("71.2")) as DataResult.Success).value

        val request = server.takeRequest()
        assertEquals("/members/$member/photos", request.url.encodedPath)
        assertEquals("""{"mediaId":"$media","weightKg":71.2}""", request.body!!.utf8())
        assertEquals(photo, added.id)
    }

    @Test
    fun `deleting a photo succeeds on 204 and fails on a missing photo`() = runTest {
        server.enqueue(MockResponse.Builder().code(204).build())
        server.enqueue(problem(404, "NOT_FOUND"))

        assertEquals(DataResult.Success(Unit), repository().deletePhoto(member, photo))
        assertEquals("DELETE", server.takeRequest().method)
        assertEquals(DataResult.Failure(FailureReason.OTHER), repository().deletePhoto(member, photo))
    }
}
