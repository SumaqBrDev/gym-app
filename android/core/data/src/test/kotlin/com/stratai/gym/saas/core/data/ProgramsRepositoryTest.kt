package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.di.NetworkModule
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.TokenProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Runs the repository through the real generated client against a fake server. */
class ProgramsRepositoryTest {
    private val server = MockWebServer()
    private val membership = MembershipStatus()
    private val member = "3f2b8c1e-0000-4000-8000-000000000001"
    private val program = "3f2b8c1e-0000-4000-8000-0000000000a1"
    private val dayId = "3f2b8c1e-0000-4000-8000-0000000000d1"
    private val exerciseId = "3f2b8c1e-0000-4000-8000-0000000000e1"
    private val catalogId = "3f2b8c1e-0000-4000-8000-0000000000f1"

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun repository(): ProgramsRepository {
        val client = NetworkModule.okHttpClient(TokenProvider { "tok" }, SessionEvents())
        val api = NetworkModule.apiClient(server.url("/").toString(), client)
        return RetrofitProgramsRepository(NetworkModule.programsApi(api), NetworkModule.catalogApi(api), membership)
    }

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun problem(code: Int, problemCode: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/problem+json")
            .body("""{"type":"about:blank","title":"x","status":$code,"code":"$problemCode"}""").build()

    private fun programJson(source: String = "SELF", active: Boolean = true) =
        """{"id":"$program","memberId":"$member","createdBy":"$member","source":"$source","name":"Plan","daysPerWeek":1,"active":$active,
        "days":[{"id":"$dayId","weekday":2,"label":"Pull","exercises":[{"id":"$exerciseId","exerciseId":"$catalogId","name":"Row","removed":false,"sets":3,"reps":10}]}]}"""

    private val draft = ProgramDraft(
        "Plan",
        listOf(DraftDay(2, "Pull", listOf(DraftExercise("k", exerciseId, catalogId, "Row", 3, 10)))),
    )

    @Test
    fun `the list maps source, active flag and catalog ids`() = runTest {
        server.enqueue(json(200, """{"items":[${programJson("SELF", true)},${programJson("TRAINER", false)}]}"""))

        val items = (repository().list(member) as DataResult.Success).value

        assertEquals("/members/$member/programs", server.takeRequest().url.encodedPath)
        assertEquals(listOf(ProgramSource.SELF, ProgramSource.TRAINER), items.map { it.source })
        assertEquals(listOf(true, false), items.map { it.active })
        assertEquals(catalogId, items[0].days.single().exercises.single().exerciseId)
    }

    @Test
    fun `create posts the draft, keeps no id for new exercises and marks the membership active`() = runTest {
        server.enqueue(json(201, programJson()))
        membership.markExpired(member)
        val fresh = draft.copy(days = listOf(draft.days.single().copy(exercises = listOf(draft.days.single().exercises.single().copy(id = null)))))

        val created = (repository().create(member, fresh) as DataResult.Success).value

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        val body = request.body?.utf8().orEmpty()
        assertTrue(body, """"daysPerWeek":1""" in body)
        assertFalse(body, """"id":"""" in body)
        assertEquals(program, created.id)
        assertFalse(membership.isExpired(member).first())
    }

    @Test
    fun `the cap on programs is its own failure`() = runTest {
        server.enqueue(problem(409, "TOO_MANY_PROGRAMS"))

        val result = repository().create(member, draft)

        assertEquals(DataResult.Failure(FailureReason.TOO_MANY_PROGRAMS), result)
    }

    @Test
    fun `replace puts the whole program with the ids of the exercises it keeps`() = runTest {
        server.enqueue(json(200, programJson()))

        repository().replace(member, program, draft)

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/members/$member/programs/$program", request.url.encodedPath)
        assertTrue(""""id":"$exerciseId"""" in request.body?.utf8().orEmpty())
    }

    @Test
    fun `an expired member is refused and marked`() = runTest {
        server.enqueue(problem(403, "MEMBERSHIP_EXPIRED"))

        val result = repository().replace(member, program, draft)

        assertEquals(DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED), result)
        assertTrue(membership.isExpired(member).first())
    }

    @Test
    fun `a trainer write refused for expiry never marks the member`() = runTest {
        server.enqueue(problem(403, "MEMBERSHIP_EXPIRED"))
        server.enqueue(problem(403, "MEMBERSHIP_EXPIRED"))
        server.enqueue(problem(403, "MEMBERSHIP_EXPIRED"))

        val created = repository().create(member, draft, trackMembership = false)
        val replaced = repository().replace(member, program, draft, trackMembership = false)
        val deleted = repository().delete(member, program, trackMembership = false)

        assertEquals(DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED), created)
        assertEquals(DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED), replaced)
        assertEquals(DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED), deleted)
        assertFalse(membership.isExpired(member).first())
    }

    @Test
    fun `a trainer write that succeeds never marks the member active`() = runTest {
        membership.markExpired(member)
        server.enqueue(json(201, programJson("TRAINER", false)))
        server.enqueue(json(200, programJson("TRAINER", false)))
        server.enqueue(MockResponse.Builder().code(204).build())

        repository().create(member, draft, trackMembership = false)
        repository().replace(member, program, draft, trackMembership = false)
        repository().delete(member, program, trackMembership = false)

        assertTrue(membership.isExpired(member).first())
    }

    @Test
    fun `a member own create refused for expiry still marks the flag`() = runTest {
        server.enqueue(problem(403, "MEMBERSHIP_EXPIRED"))

        repository().create(member, draft)

        assertTrue(membership.isExpired(member).first())
    }

    @Test
    fun `delete accepts an empty answer`() = runTest {
        server.enqueue(MockResponse.Builder().code(204).build())

        val result = repository().delete(member, program)

        assertEquals(DataResult.Success(Unit), result)
        assertEquals("DELETE", server.takeRequest().method)
    }

    @Test
    fun `choosing a program sends its id and clearing sends none`() = runTest {
        server.enqueue(json(200, """{"programId":"$program","since":"2026-12-07"}"""))
        server.enqueue(json(200, """{"programId":null,"since":null}"""))

        val chosen = (repository().setActive(member, program) as DataResult.Success).value
        val cleared = (repository().setActive(member, null) as DataResult.Success).value

        val first = server.takeRequest()
        assertEquals("PUT", first.method)
        assertEquals("/members/$member/active-program", first.url.encodedPath)
        assertTrue(""""programId":"$program"""" in first.body?.utf8().orEmpty())
        assertEquals(program, chosen)
        assertNull(cleared)
        assertFalse(""""programId":"$program"""" in server.takeRequest().body?.utf8().orEmpty())
    }

    @Test
    fun `the catalog search sends the text and maps the exercises`() = runTest {
        server.enqueue(
            json(
                200,
                """{"items":[{"id":"$catalogId","scope":"GLOBAL","name":"Row","muscleGroup":"back","equipment":"barbell","images":[]}],"total":1,"limit":50,"offset":0}""",
            ),
        )

        val found = (repository().exercises(member, "ro w") as DataResult.Success).value

        val url = server.takeRequest().url
        assertEquals("/exercises", url.encodedPath)
        assertEquals("ro w", url.queryParameter("q"))
        assertEquals(listOf(CatalogExercise(catalogId, "Row", "back", "barbell")), found)
    }

    @Test
    fun `the catalog search keeps the first step image as the thumbnail`() = runTest {
        server.enqueue(
            json(
                200,
                """{"items":[
                {"id":"$catalogId","scope":"GLOBAL","name":"Row","muscleGroup":"back","equipment":"barbell","images":[
                  {"position":2,"mediaId":"$exerciseId","url":"https://cdn.example/2?sig=b"},
                  {"position":1,"mediaId":"$dayId","url":"https://cdn.example/1?sig=a"}]},
                {"id":"$exerciseId","scope":"GYM","name":"Curl","muscleGroup":"biceps","equipment":"dumbbell","images":[]}],"total":2,"limit":50,"offset":0}""",
            ),
        )

        val found = (repository().exercises(member, "") as DataResult.Success).value

        assertEquals(ExerciseImage(1, dayId, "https://cdn.example/1?sig=a"), found[0].thumbnail)
        assertNull(found[1].thumbnail)
    }

    @Test
    fun `a blank search sends no text`() = runTest {
        server.enqueue(json(200, """{"items":[],"total":0,"limit":50,"offset":0}"""))

        repository().exercises(member, "   ")

        assertNull(server.takeRequest().url.queryParameter("q"))
    }
}
