package com.stratai.gym.saas.core.data

import com.stratai.gym.saas.core.network.di.NetworkModule
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.TokenProvider
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Runs the repository through the real generated client against a fake server. */
class TrainingRepositoryTest {
    private val server = MockWebServer()
    private val membership = MembershipStatus()
    private val member = "3f2b8c1e-0000-4000-8000-000000000001"
    private val exercise = "3f2b8c1e-0000-4000-8000-0000000000e1"
    private val date = LocalDate.of(2026, 12, 4)

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    private fun repository(): TrainingRepository {
        val client = NetworkModule.okHttpClient(TokenProvider { "tok" }, SessionEvents())
        val api = NetworkModule.apiClient(server.url("/").toString(), client)
        return RetrofitTrainingRepository(NetworkModule.trainingApi(api), NetworkModule.programsApi(api), membership)
    }

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun problem(code: Int, problemCode: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/problem+json")
            .body("""{"type":"about:blank","title":"x","status":$code,"code":"$problemCode"}""").build()

    @Test
    fun `today maps the server payload without touching the device clock`() = runTest {
        server.enqueue(
            json(
                200,
                """{"date":"2026-12-05","state":"SCHEDULED","programId":"3f2b8c1e-0000-4000-8000-0000000000a1",
                "today":{"scheduledDate":"2026-12-05","programDayId":"3f2b8c1e-0000-4000-8000-0000000000d1","label":"Legs","attended":false,
                  "exercises":[{"programExerciseId":"$exercise","exerciseId":"3f2b8c1e-0000-4000-8000-0000000000f1","name":"Squat","sets":4,"reps":8,"completed":true}]},
                "makeUp":{"scheduledDate":"2026-12-04","programDayId":"3f2b8c1e-0000-4000-8000-0000000000d2","label":"Push","attended":false,
                  "exercises":[{"programExerciseId":"3f2b8c1e-0000-4000-8000-0000000000e2","exerciseId":"3f2b8c1e-0000-4000-8000-0000000000f2","name":null,"sets":3,"reps":10,"completed":false}]}}""",
            ),
        )

        val today = (repository().today(member) as DataResult.Success).value

        assertEquals("/members/$member/today", server.takeRequest().url.encodedPath)
        assertEquals(LocalDate.of(2026, 12, 5), today.date)
        assertEquals(DayState.SCHEDULED, today.state)
        assertEquals(exercise, today.today!!.exercises.single().id)
        assertEquals(LocalDate.of(2026, 12, 4), today.makeUp!!.scheduledDate)
        assertEquals(null, today.makeUp!!.exercises.single().name)
    }

    @Test
    fun `checking an exercise puts it for the given scheduled date and unchecking deletes it`() = runTest {
        server.enqueue(json(200, """{"scheduledDate":"2026-12-04","performedOn":"2026-12-05","programExerciseId":"$exercise","completed":true}"""))
        server.enqueue(MockResponse.Builder().code(204).build())

        assertTrue(repository().setExercise(member, date, exercise, true) is DataResult.Success)
        assertTrue(repository().setExercise(member, date, exercise, false) is DataResult.Success)

        val put = server.takeRequest()
        val delete = server.takeRequest()
        assertEquals("PUT /members/$member/workouts/2026-12-04/exercises/$exercise", "${put.method} ${put.url.encodedPath}")
        assertEquals("DELETE /members/$member/workouts/2026-12-04/exercises/$exercise", "${delete.method} ${delete.url.encodedPath}")
    }

    @Test
    fun `a refused log date is reported and does not mark the membership expired`() = runTest {
        server.enqueue(problem(422, "LOG_DATE_NOT_ALLOWED"))

        val result = repository().setExercise(member, date, exercise, true)

        assertEquals(DataResult.Failure(FailureReason.LOG_DATE_NOT_ALLOWED), result)
        assertFalse(membership.isExpired(member).first())
    }

    @Test
    fun `an expired membership is remembered for that member and cleared by the next successful write`() = runTest {
        server.enqueue(problem(403, "MEMBERSHIP_EXPIRED"))
        server.enqueue(json(200, """{"scheduledDate":"2026-12-04","attended":true}"""))

        assertEquals(DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED), repository().setAttendance(member, date, true))
        assertTrue(membership.isExpired(member).first())
        assertFalse(membership.isExpired("someone-else").first())

        assertEquals(DataResult.Success(true), repository().setAttendance(member, date, true))
        assertFalse(membership.isExpired(member).first())
        assertEquals("""{"attended":true}""", server.takeRequest().also { server.takeRequest() }.body?.utf8())
    }

    @Test
    fun `a successful today read keeps the expired flag because the server also answers reads for expired members`() = runTest {
        membership.markExpired(member)
        server.enqueue(json(200, """{"date":"2026-12-05","state":"REST_DAY","programId":null,"today":null,"makeUp":null}"""))

        assertTrue(repository().today(member) is DataResult.Success)
        assertTrue(membership.isExpired(member).first())
    }

    @Test
    fun `a renewed member is let back in by the next successful write`() = runTest {
        membership.markExpired(member)
        server.enqueue(json(200, """{"scheduledDate":"2026-12-04","attended":true}"""))

        assertEquals(DataResult.Success(true), repository().setAttendance(member, date, true))
        assertFalse(membership.isExpired(member).first())
    }

    @Test
    fun `a failed today does not clear the expired flag`() = runTest {
        membership.markExpired(member)
        server.enqueue(json(500, "{}"))

        assertTrue(repository().today(member) is DataResult.Failure)
        assertTrue(membership.isExpired(member).first())
    }

    @Test
    fun `a still expired member is refused again and stays read-only`() = runTest {
        membership.markExpired(member)
        server.enqueue(json(200, """{"date":"2026-12-05","state":"REST_DAY","programId":null,"today":null,"makeUp":null}"""))
        server.enqueue(problem(403, "MEMBERSHIP_EXPIRED"))

        repository().today(member)
        assertEquals(DataResult.Failure(FailureReason.MEMBERSHIP_EXPIRED), repository().setAttendance(member, date, true))
        assertTrue(membership.isExpired(member).first())
    }

    @Test
    fun `a dropped connection is a network failure`() = runTest {
        val repository = repository()
        server.close()

        assertEquals(DataResult.Failure(FailureReason.NETWORK), repository.today(member))
    }

    @Test
    fun `program maps days in weekday order with retired exercises flagged`() = runTest {
        server.enqueue(
            json(
                200,
                """{"id":"3f2b8c1e-0000-4000-8000-0000000000a1","memberId":"$member","createdBy":null,"source":"TRAINER","name":"Strength","daysPerWeek":2,"active":true,
                "days":[{"id":"3f2b8c1e-0000-4000-8000-0000000000d1","weekday":1,"label":"Push","exercises":[
                  {"id":"$exercise","exerciseId":"3f2b8c1e-0000-4000-8000-0000000000f1","name":"Bench","removed":true,"sets":3,"reps":10}]}]}""",
            ),
        )

        val program = (repository().program(member, "3f2b8c1e-0000-4000-8000-0000000000a1") as DataResult.Success).value

        assertEquals("Strength", program.name)
        assertEquals(1, program.days.single().weekday)
        assertTrue(program.days.single().exercises.single().removed)
    }

    @Test
    fun `progress asks for the period and maps the counts, including attended days`() = runTest {
        server.enqueue(
            json(
                200,
                """{"period":{"kind":"MONTH","from":"2026-12-01","to":"2026-12-31"},"programId":"3f2b8c1e-0000-4000-8000-0000000000a1","state":"OK",
                "planned":12,"executed":9,"percent":75,"plannedDays":4,"attendedDays":3}""",
            ),
        )

        val progress = (repository().progress(member, ProgressPeriod.MONTH) as DataResult.Success).value

        val request = server.takeRequest()
        assertEquals("/members/$member/progress", request.url.encodedPath)
        assertEquals("MONTH", request.url.queryParameter("period"))
        assertEquals(ProgressPeriod.MONTH, progress.period)
        assertEquals(LocalDate.of(2026, 12, 31), progress.to)
        assertEquals(ProgressState.OK, progress.state)
        assertEquals(75, progress.percent)
        assertEquals(9, progress.executed)
        assertEquals(12, progress.planned)
        assertEquals(3, progress.attendedDays)
        assertEquals(4, progress.plannedDays)
    }

    @Test
    fun `a member without a program or plan has no percent`() = runTest {
        server.enqueue(
            json(200, """{"period":{"kind":"WEEK","from":"2026-11-30","to":"2026-12-06"},"programId":null,"state":"NO_PROGRAM","planned":0,"executed":0,"percent":null,"plannedDays":0,"attendedDays":0}"""),
        )

        val progress = (repository().progress(member, ProgressPeriod.WEEK) as DataResult.Success).value

        assertEquals("WEEK", server.takeRequest().url.queryParameter("period"))
        assertEquals(ProgressState.NO_PROGRAM, progress.state)
        assertEquals(null, progress.percent)
    }

    @Test
    fun `progress failures are classified and a read never changes the membership flag`() = runTest {
        membership.markExpired(member)
        server.enqueue(json(500, "{}"))

        assertEquals(DataResult.Failure(FailureReason.SERVER), repository().progress(member, ProgressPeriod.WEEK))
        assertTrue(membership.isExpired(member).first())
    }
}
